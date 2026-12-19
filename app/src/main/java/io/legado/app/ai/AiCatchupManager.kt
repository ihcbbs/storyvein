package io.legado.app.ai

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiCatchupState

object AiCatchupManager {

    private const val WORK_NAME_PREFIX = "legado-ai-catchup-"
    const val WORK_TAG = "legado-ai-catchup"

    private fun uniqueWorkName(bookUrl: String): String =
        WORK_NAME_PREFIX + bookUrl.hashCode().toUInt().toString(16)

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

        val request = OneTimeWorkRequestBuilder<AiCatchupWorker>()
            .setInputData(
                workDataOf(
                    AiCatchupWorker.KEY_BOOK_URL to bookUrl,
                    AiCatchupWorker.KEY_RUN_ID to now
                )
            )
            .addTag(WORK_TAG)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(uniqueWorkName(bookUrl), ExistingWorkPolicy.REPLACE, request)
        return state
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
