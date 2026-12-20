package io.legado.app.ai

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.ContentProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 章节摘要的正文入口。
 *
 * 阅读器的 TextChapter 只在页面布局完成后才有内容；EPUB 的封面页和卷名页也可能没有正文。
 * 摘要流程因此直接按章节读取正文，并在空页时向后查找最近的可读章节。
 */
object AiChapterTextLoader {

    private const val MAX_LOOKAHEAD = 20

    suspend fun loadForSummary(bookUrl: String, chapterIndex: Int): String? =
        withContext(Dispatchers.IO) {
            val book = appDb.bookDao.getBook(bookUrl) ?: return@withContext null
            val chapter = appDb.bookChapterDao.getChapter(bookUrl, chapterIndex)
                ?: return@withContext null
            loadProcessed(book, chapter)
        }

    suspend fun findReadableChapter(bookUrl: String, startIndex: Int): BookChapter? =
        withContext(Dispatchers.IO) {
            val book = appDb.bookDao.getBook(bookUrl) ?: return@withContext null
            val chapters = appDb.bookChapterDao.getChapterList(bookUrl)
            if (chapters.isEmpty()) return@withContext null
            val start = startIndex.coerceAtLeast(0)
            val end = (start + MAX_LOOKAHEAD).coerceAtMost(chapters.lastIndex)
            for (index in start..end) {
                val chapter = chapters[index]
                if (chapter.isVolume) continue
                if (loadProcessed(book, chapter) != null) return@withContext chapter
            }
            null
        }

    suspend fun findPreviousReadableChapter(bookUrl: String, startIndex: Int): BookChapter? =
        withContext(Dispatchers.IO) {
            val book = appDb.bookDao.getBook(bookUrl) ?: return@withContext null
            val chapters = appDb.bookChapterDao.getChapterList(bookUrl)
            if (chapters.isEmpty()) return@withContext null
            val start = startIndex.coerceIn(0, chapters.lastIndex)
            val end = (start - MAX_LOOKAHEAD).coerceAtLeast(0)
            for (index in start downTo end) {
                val chapter = chapters[index]
                if (chapter.isVolume) continue
                if (loadProcessed(book, chapter) != null) return@withContext chapter
            }
            null
        }

    private suspend fun loadProcessed(book: Book, chapter: BookChapter): String? {
        val raw = AiMemoryRepository.loadChapterText(book, chapter) ?: return null
        val processed = runCatching {
            ContentProcessor.get(book.name, book.origin)
                .getContent(book, chapter, raw, includeTitle = false)
                .toString()
        }.getOrNull()
        val text = (processed ?: AiTextSanitizer.toPlainText(raw)).trim()
        return text.takeIf { it.isNotEmpty() }
    }
}
