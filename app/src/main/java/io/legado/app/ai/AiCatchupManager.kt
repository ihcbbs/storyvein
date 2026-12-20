package io.legado.app.ai

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiBookMemory
import io.legado.app.data.entities.AiCatchupState

object AiCatchupManager {

    private const val WORK_NAME_PREFIX = "legado-ai-catchup-"
    const val WORK_TAG = "legado-ai-catchup"

    private fun uniqueWorkName(bookUrl: String): String =
        WORK_NAME_PREFIX + bookUrl.hashCode().toUInt().toString(16)

    /**
     * 正常情况下，当前段起点之前必须有一个 endChapterIndex 等于 start - 1 的检查点。
     * 如果找不到，说明起点是孤立边界（旧数据或删除检查点留下的）；从头补齐记忆。
     */
    suspend fun effectiveSegmentStart(bookUrl: String, memory: AiBookMemory): Int {
        val checkpointEnds = appDb.aiMemoryCheckpointDao.getByBook(bookUrl)
            .map { it.endChapterIndex }
        return resolveEffectiveStart(memory.startChapterIndex, checkpointEnds)
    }

    internal fun resolveEffectiveStart(startChapterIndex: Int, checkpointEnds: List<Int>): Int {
        val start = startChapterIndex.coerceAtLeast(0)
        if (start == 0) return 0
        val previousEnd = checkpointEnds.filter { it < start }.maxOrNull()
        val expected = if (previousEnd == null) 0 else previousEnd + 1
        return if (expected == start) start else expected
    }

    suspend fun start(context: Context, bookUrl: String): AiCatchupState {
        val config = AiConfigStore.load()
        if (!config.isConfigured) {
            throw AiConfigException("请先在 AI 设置中填写接口地址和模型名称。")
        }
        val book = appDb.bookDao.getBook(bookUrl)
            ?: throw AiRequestException("找不到这本书，可能已从书架移除。")
        val chapters = appDb.bookChapterDao.getChapterList(bookUrl)
        if (chapters.isEmpty()) {
            throw AiRequestException("这本书没有可用的章节目录。")
        }
        val memory = appDb.aiBookMemoryDao.get(bookUrl)
        if (memory != null &&
            memory.processedChapterIndex >= memory.startChapterIndex &&
            effectiveSegmentStart(bookUrl, memory) != memory.startChapterIndex
        ) {
            throw AiRequestException("检测到当前段的起点缺少衔接的检查点，请先在记忆页点击“重新生成”补齐记忆，再继续追赶。")
        }
        val startIndex = (memory?.processedChapterIndex ?: -1) + 1
        val targetIndex = book.durChapterIndex.coerceIn(0, chapters.lastIndex)
        val now = System.currentTimeMillis()
        val totalChapters = (targetIndex - startIndex + 1).coerceAtLeast(0)
        val state = AiCatchupState(
            bookUrl = bookUrl,
            runId = now,
            status = if (totalChapters == 0) AiCatchupState.COMPLETED else AiCatchupState.RUNNING,
            startChapterIndex = startIndex,
            targetChapterIndex = targetIndex,
            nextChapterIndex = if (totalChapters == 0) targetIndex + 1 else startIndex,
            completedChapters = 0,
            totalChapters = totalChapters,
            skippedChapters = 0,
            lastError = null,
            updatedAt = now
        )
        appDb.aiCatchupStateDao.upsert(state)
        if (totalChapters == 0) return state

        enqueue(bookUrl, now, context)
        return state
    }

    /**
     * 重新生成当前活动分段：清空这段已有的结构化分析，
     * 再按原来的起止章节重新读取正文、逐章整理并重建剧情阶段。
     * 历史检查点保持不动。
     */
    suspend fun regenerate(context: Context, bookUrl: String): AiCatchupState {
        val config = AiConfigStore.load()
        if (!config.isConfigured) {
            throw AiConfigException("请先在 AI 设置中填写接口地址和模型名称。")
        }
        val book = appDb.bookDao.getBook(bookUrl)
            ?: throw AiRequestException("找不到这本书，可能已从书架移除。")
        val chapters = appDb.bookChapterDao.getChapterList(bookUrl)
        if (chapters.isEmpty()) {
            throw AiRequestException("这本书没有可用的章节目录。")
        }
        val existingState = appDb.aiCatchupStateDao.get(bookUrl)
        if (existingState?.status == AiCatchupState.RUNNING) {
            throw AiRequestException("AI 追赶正在进行，请先暂停或等待完成。")
        }
        val memory = appDb.aiBookMemoryDao.get(bookUrl)
            ?: throw AiRequestException("当前段还没有可重新生成的结构化分析。")
        val startIndex = effectiveSegmentStart(bookUrl, memory)
        val targetIndex = memory.processedChapterIndex.coerceAtMost(chapters.lastIndex)
        if (targetIndex < startIndex) {
            throw AiRequestException("当前段还没有已整理的章节，无法重新生成。")
        }
        val now = System.currentTimeMillis()

        // 只清空当前段；旧的检查点行不删除，也不改写。
        appDb.aiBookMemoryDao.upsert(
            memory.copy(
                startChapterIndex = startIndex,
                memoryJson = AiMemoryCodec.toJson(AiMemoryDocument()),
                processedChapterIndex = startIndex - 1,
                processedChapterTitle = null,
                updatedAt = now
            )
        )
        val state = AiCatchupState(
            bookUrl = bookUrl,
            runId = now,
            status = AiCatchupState.RUNNING,
            startChapterIndex = startIndex,
            targetChapterIndex = targetIndex,
            nextChapterIndex = startIndex,
            completedChapters = 0,
            totalChapters = targetIndex - startIndex + 1,
            skippedChapters = 0,
            lastError = null,
            updatedAt = now
        )
        appDb.aiCatchupStateDao.upsert(state)
        enqueue(bookUrl, now, context)
        return state
    }

    private fun enqueue(bookUrl: String, runId: Long, context: Context) {
        val request = OneTimeWorkRequestBuilder<AiCatchupWorker>()
            .setInputData(
                workDataOf(
                    AiCatchupWorker.KEY_BOOK_URL to bookUrl,
                    AiCatchupWorker.KEY_RUN_ID to runId
                )
            )
            .addTag(WORK_TAG)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(uniqueWorkName(bookUrl), ExistingWorkPolicy.REPLACE, request)
    }

    suspend fun pause(context: Context, bookUrl: String) {
        appDb.aiCatchupStateDao.pauseRunning(bookUrl, System.currentTimeMillis())
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(uniqueWorkName(bookUrl))
    }

    suspend fun reset(context: Context, bookUrl: String) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(uniqueWorkName(bookUrl))
        AiMemoryRepository.resetMemoryAndChat(bookUrl)
    }
}
