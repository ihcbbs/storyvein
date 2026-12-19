package io.legado.app.ai

import io.legado.app.data.appDb
import io.legado.app.data.entities.AiCatchupState

object AiCatchupRunner {

    suspend fun run(bookUrl: String, runId: Long) {
        val initialState = appDb.aiCatchupStateDao.get(bookUrl) ?: return
        if (initialState.runId != runId || initialState.status != AiCatchupState.RUNNING) return
        val book = appDb.bookDao.getBook(bookUrl)
            ?: throw AiRequestException("找不到这本书，可能已从书架移除。")
        val chapters = appDb.bookChapterDao.getChapterList(bookUrl)
        if (chapters.isEmpty()) {
            throw AiRequestException("这本书没有可用的章节目录。")
        }
        val targetIndex = initialState.targetChapterIndex.coerceAtMost(chapters.lastIndex)
        var index = initialState.nextChapterIndex
        var skipped = initialState.skippedChapters

        while (index <= targetIndex) {
            val current = appDb.aiCatchupStateDao.get(bookUrl) ?: return
            if (current.runId != runId || current.status != AiCatchupState.RUNNING) return
            val chapter = chapters.getOrNull(index) ?: break

            if (chapter.isVolume) {
                AiMemoryRepository.markChapterProcessed(book, chapter)
                skipped++
                val completed = completedCount(initialState, chapter.index)
                val changed = appDb.aiCatchupStateDao.updateProgress(
                    bookUrl = bookUrl,
                    runId = runId,
                    nextChapterIndex = chapter.index + 1,
                    completedChapters = completed,
                    skippedChapters = skipped,
                    lastError = "已跳过卷名或空白章节。",
                    updatedAt = System.currentTimeMillis()
                )
                if (changed == 0) return
                index = chapter.index + 1
                continue
            }

            val content = AiMemoryRepository.loadChapterText(book, chapter)
            if (content.isNullOrBlank()) {
                AiMemoryRepository.markChapterProcessed(book, chapter)
                skipped++
                val completed = completedCount(initialState, chapter.index)
                val changed = appDb.aiCatchupStateDao.updateProgress(
                    bookUrl = bookUrl,
                    runId = runId,
                    nextChapterIndex = chapter.index + 1,
                    completedChapters = completed,
                    skippedChapters = skipped,
                    lastError = "第 ${chapter.index + 1} 章正文不可用，已跳过。",
                    updatedAt = System.currentTimeMillis()
                )
                if (changed == 0) return
                index = chapter.index + 1
                continue
            }

            val config = AiConfigStore.load()
            AiMemoryRepository.updateMemoryForChapter(config, book, chapter, content)
            val completed = completedCount(initialState, chapter.index)
            val changed = appDb.aiCatchupStateDao.updateProgress(
                bookUrl = bookUrl,
                runId = runId,
                nextChapterIndex = chapter.index + 1,
                completedChapters = completed,
                skippedChapters = skipped,
                lastError = null,
                updatedAt = System.currentTimeMillis()
            )
            if (changed == 0) return
            index = chapter.index + 1
        }

        val note = if (skipped > 0) {
            "有 $skipped 章正文不可用或为空，已跳过。"
        } else {
            null
        }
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
