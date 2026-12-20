package io.legado.app.ai

import io.legado.app.data.appDb
import io.legado.app.data.entities.AiCatchupState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

object AiCatchupRunner {

    internal const val BATCH_SIZE = 4

    private sealed interface BatchItem {
        data class Generated(val patch: AiMemoryDocument) : BatchItem
        data class Skipped(val note: String) : BatchItem
        data class Failed(val error: Exception) : BatchItem
    }

    suspend fun run(bookUrl: String, runId: Long) {
        val initialState = appDb.aiCatchupStateDao.get(bookUrl) ?: return
        if (initialState.runId != runId || initialState.status != AiCatchupState.RUNNING) return
        val book = appDb.bookDao.getBook(bookUrl)
            ?: throw AiRequestException("找不到这本书，可能已从书架移除。")
        val chapters = appDb.bookChapterDao.getChapterList(bookUrl)
        if (chapters.isEmpty()) {
            throw AiRequestException("这本书没有可用的章节目录。")
        }
        val config = AiConfigStore.load()
        val targetIndex = initialState.targetChapterIndex.coerceAtMost(chapters.lastIndex)
        var index = initialState.nextChapterIndex
        var skipped = initialState.skippedChapters
        var processedAny = false

        while (index <= targetIndex) {
            val current = appDb.aiCatchupStateDao.get(bookUrl) ?: return
            if (current.runId != runId || current.status != AiCatchupState.RUNNING) return
            val batchEnd = (index + BATCH_SIZE - 1).coerceAtMost(targetIndex)
            val batch = (index..batchEnd).mapNotNull { chapters.getOrNull(it) }
            if (batch.isEmpty()) break

            // 并行只负责生成各章的独立增量；合并与写入始终按章节顺序串行执行。
            val snapshot = AiMemoryCodec.parseDocument(
                appDb.aiBookMemoryDao.get(bookUrl)?.memoryJson
            )
            val results = coroutineScope {
                batch.map { chapter ->
                    async(Dispatchers.IO) {
                        if (chapter.isVolume) {
                            return@async BatchItem.Skipped("已跳过卷名或空白章节。")
                        }
                        try {
                            val content = AiMemoryRepository.loadChapterText(book, chapter)
                            if (content.isNullOrBlank()) {
                                return@async BatchItem.Skipped(
                                    "第 ${chapter.index + 1} 章正文不可用，已跳过。"
                                )
                            }
                            BatchItem.Generated(
                                AiMemoryRepository.generateChapterPatch(
                                    config = config,
                                    book = book,
                                    chapter = chapter,
                                    rawText = content,
                                    memorySnapshot = snapshot
                                )
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            BatchItem.Failed(e)
                        }
                    }
                }.awaitAll()
            }

            val beforeApply = appDb.aiCatchupStateDao.get(bookUrl) ?: return
            if (beforeApply.runId != runId || beforeApply.status != AiCatchupState.RUNNING) return

            for ((offset, chapter) in batch.withIndex()) {
                when (val item = results[offset]) {
                    is BatchItem.Skipped -> {
                        AiMemoryRepository.markChapterProcessed(book, chapter)
                        skipped++
                        val changed = appDb.aiCatchupStateDao.updateProgress(
                            bookUrl = bookUrl,
                            runId = runId,
                            nextChapterIndex = chapter.index + 1,
                            completedChapters = completedCount(initialState, chapter.index),
                            skippedChapters = skipped,
                            lastError = item.note,
                            updatedAt = System.currentTimeMillis()
                        )
                        if (changed == 0) return
                    }

                    is BatchItem.Failed -> throw item.error
                    is BatchItem.Generated -> {
                        AiMemoryRepository.applyChapterPatch(
                            book = book,
                            chapter = chapter,
                            patch = item.patch,
                            model = config.model
                        )
                        processedAny = true
                        val changed = appDb.aiCatchupStateDao.updateProgress(
                            bookUrl = bookUrl,
                            runId = runId,
                            nextChapterIndex = chapter.index + 1,
                            completedChapters = completedCount(initialState, chapter.index),
                            skippedChapters = skipped,
                            lastError = null,
                            updatedAt = System.currentTimeMillis()
                        )
                        if (changed == 0) return
                    }
                }
                index = chapter.index + 1
            }
        }

        val current = appDb.aiCatchupStateDao.get(bookUrl) ?: return
        if (current.runId != runId || current.status != AiCatchupState.RUNNING) return

        // 本段概述是一次投影：整段整理结束后才刷新一次，不再让每章重写全局 summary。
        var summaryNote: String? = null
        if (processedAny) {
            appDb.aiBookMemoryDao.get(bookUrl)?.let { memory ->
                try {
                    AiMemoryRepository.refreshSegmentSummary(config, book.name, memory)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    summaryNote = "本段概述暂未刷新：${e.message ?: "请稍后重试"}"
                }
            }
        }
        val note = listOfNotNull(
            if (skipped > 0) "有 $skipped 章正文不可用或为空，已跳过。" else null,
            summaryNote
        ).joinToString(" ").ifBlank { null }
        appDb.aiCatchupStateDao.markCompleted(
            bookUrl = bookUrl,
            runId = runId,
            nextChapterIndex = targetIndex + 1,
            totalChapters = initialState.totalChapters,
            note = note,
            updatedAt = System.currentTimeMillis()
        )
    }

    private fun completedCount(initialState: AiCatchupState, chapterIndex: Int): Int =
        (chapterIndex - initialState.startChapterIndex + 1)
            .coerceAtLeast(0)
            .coerceAtMost(initialState.totalChapters)
}
