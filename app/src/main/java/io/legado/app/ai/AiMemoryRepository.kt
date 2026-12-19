package io.legado.app.ai

import io.legado.app.data.appDb
import io.legado.app.data.entities.AiBookMemory
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.model.webBook.WebBook

object AiMemoryRepository {

    private const val MAX_MEMORY_CHAPTER_CHARS = 18_000

    private const val MEMORY_SYSTEM_PROMPT =
        "你是严谨的中文小说阅读记忆整理助手。只依据下面提供的“已有阅读记忆”和“新增章节正文”整理信息，" +
            "不得推测未提供的后续剧情，不引入外部知识，也不要把推测写成事实。" +
            "已有记忆只覆盖此前的已读章节；你只能把新增章节的信息并入。" +
            "请使用简体中文，严格只输出一个 JSON 对象，不要输出 Markdown 代码围栏或任何额外文字。" +
            "JSON 格式：{\"summary\":\"更新后的已读剧情概述\",\"characters\":[{\"name\":\"姓名\",\"aliases\":[\"别名\"],\"role\":\"身份\",\"status\":\"当前状态\",\"faction\":\"所属势力\",\"location\":\"当前位置\",\"description\":\"简要说明\"}],\"relationships\":[{\"from\":\"人物名\",\"to\":\"人物名\",\"type\":\"关系类型\",\"description\":\"关系说明\",\"status\":\"当前状态\"}],\"locations\":[{\"name\":\"地点名\",\"kind\":\"地点类型\",\"parent\":\"上级地点\",\"description\":\"简要说明\"}],\"keyFacts\":[\"本章新出现的关键事实\"]}。" +
            "要求：summary 要结合已有 summary 与新增章节，写成 120～300 字的整书已读剧情概述；" +
            "characters、relationships、locations 只输出本章新增或发生变化的条目，没变化的旧条目不要重复输出；" +
            "relationships 的 from 和 to 必须是人物名，type 使用简短中文，例如“师徒”“亲属”“敌对”“合作”“爱情”；" +
            "keyFacts 只输出本章新增的关键信息，每条一句话。没有内容的数组返回空数组。"

    private val client = AiClient()

    suspend fun updateMemoryForChapter(
        config: AiConfig,
        book: Book,
        chapter: BookChapter,
        rawText: String
    ): AiBookMemory {
        val normalized = config.normalized()
        if (!normalized.isConfigured) {
            throw AiConfigException("请先填写接口地址和模型名称。")
        }
        val plainText = AiTextSanitizer.toPlainText(rawText)
        if (plainText.isEmpty()) {
            throw AiRequestException("章节正文为空，无法整理阅读记忆。")
        }
        val clipped = plainText.take(MAX_MEMORY_CHAPTER_CHARS)
        val truncated = clipped.length < plainText.length
        val existing = appDb.aiBookMemoryDao.get(book.bookUrl)
        val currentDocument = AiMemoryCodec.parseDocument(existing?.memoryJson)
        val currentDocumentJson = AiMemoryCodec.toJson(currentDocument)
        val userMessage = buildString {
            append("书名：").append(book.name).append('\n')
            append("作者：").append(book.author).append('\n')
            append("新增章节：第 ").append(chapter.index + 1).append(" 章 ")
                .append(chapter.title).append('\n')
            if (truncated) {
                append("说明：本章超过 ").append(MAX_MEMORY_CHAPTER_CHARS)
                    .append(" 字，以下只提供开头部分，请不要推测未提供的后半部分。\n")
            }
            append("\n已有阅读记忆：\n").append(currentDocumentJson).append('\n')
            append("\n新增章节正文：\n").append(clipped)
        }
        val raw = client.chat(
            normalized,
            listOf(
                AiChatMessage("system", MEMORY_SYSTEM_PROMPT),
                AiChatMessage("user", userMessage)
            )
        )
        val patch = AiMemoryCodec.parseModelPatch(raw)
        val merged = AiMemoryMerger.merge(currentDocument, patch, chapter.index)
        val previousProcessed = existing?.processedChapterIndex ?: -1
        val shouldAdvance = chapter.index > previousProcessed
        val updated = (existing ?: AiBookMemory(bookUrl = book.bookUrl)).copy(
            bookName = book.name,
            memoryJson = AiMemoryCodec.toJson(merged),
            processedChapterIndex = if (shouldAdvance) chapter.index else previousProcessed,
            processedChapterTitle = if (shouldAdvance) chapter.title else existing?.processedChapterTitle,
            updatedAt = System.currentTimeMillis(),
            model = normalized.model
        )
        appDb.aiBookMemoryDao.upsert(updated)
        return updated
    }

    suspend fun markChapterProcessed(book: Book, chapter: BookChapter): AiBookMemory {
        val existing = appDb.aiBookMemoryDao.get(book.bookUrl)
        val document = AiMemoryCodec.parseDocument(existing?.memoryJson)
        val shouldAdvance = chapter.index > (existing?.processedChapterIndex ?: -1)
        val updated = (existing ?: AiBookMemory(bookUrl = book.bookUrl)).copy(
            bookName = book.name,
            memoryJson = AiMemoryCodec.toJson(document),
            processedChapterIndex = if (shouldAdvance) chapter.index else existing?.processedChapterIndex ?: -1,
            processedChapterTitle = if (shouldAdvance) chapter.title else existing?.processedChapterTitle,
            updatedAt = System.currentTimeMillis()
        )
        appDb.aiBookMemoryDao.upsert(updated)
        return updated
    }

    suspend fun loadChapterText(book: Book, chapter: BookChapter): String? {
        val cached = BookHelp.getContent(book, chapter)
        if (!cached.isNullOrBlank()) return cached
        if (book.isLocal) return null
        val source = appDb.bookSourceDao.getBookSource(book.origin) ?: return null
        return runCatching {
            WebBook.getContentAwait(source, book, chapter, needSave = true)
        }.getOrNull()
    }

    suspend fun resetMemoryAndChat(bookUrl: String) {
        appDb.aiBookMemoryDao.delete(bookUrl)
        appDb.aiCatchupStateDao.delete(bookUrl)
        appDb.aiChatMessageDao.clear(bookUrl)
    }
}
