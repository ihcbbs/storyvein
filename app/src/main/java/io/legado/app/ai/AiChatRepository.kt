package io.legado.app.ai

import io.legado.app.data.appDb
import io.legado.app.data.entities.AiChatEntity

object AiChatRepository {

    private val client = AiClient()

    suspend fun buildSystemPrompt(bookUrl: String): String {
        val book = appDb.bookDao.getBook(bookUrl)
            ?: throw AiRequestException("找不到这本书，可能已从书架移除。")
        val memoryEntity = appDb.aiBookMemoryDao.get(bookUrl)
        val memory = AiMemoryCodec.parseDocument(memoryEntity?.memoryJson)
        val chapter = appDb.bookChapterDao.getChapter(bookUrl, book.durChapterIndex)
        val chapterText = if (chapter != null) {
            runCatching { AiMemoryRepository.loadChapterText(book, chapter) }.getOrNull()
        } else {
            null
        }.orEmpty()
        return AiContextBuilder.buildChatSystemPrompt(
            bookName = book.name,
            author = book.author,
            readChapterIndex = book.durChapterIndex,
            readChapterTitle = chapter?.title.orEmpty(),
            memoryProcessedChapterIndex = memoryEntity?.processedChapterIndex ?: -1,
            memory = memory,
            currentChapterText = AiTextSanitizer.toPlainText(chapterText)
        )
    }

    suspend fun sendMessage(
        config: AiConfig,
        systemPrompt: String,
        history: List<AiChatEntity>,
        userText: String
    ): String {
        val normalized = config.normalized()
        if (!normalized.isConfigured) {
            throw AiConfigException("请先在 AI 设置中填写接口地址和模型名称。")
        }
        val text = userText.trim()
        if (text.isEmpty()) {
            throw AiRequestException("请输入要询问的内容。")
        }
        val historyMessages = history.mapNotNull { message ->
            if (message.role == "user" || message.role == "assistant") {
                AiChatMessage(message.role, message.content)
            } else {
                null
            }
        }
        val messages = AiContextBuilder.buildChatRequestMessages(
            systemPrompt = systemPrompt,
            history = historyMessages,
            userText = text
        )
        val reply = client.chat(normalized, messages).trim()
        if (reply.isEmpty()) {
            throw AiRequestException("模型没有返回内容，请重试。")
        }
        return reply
    }
}
