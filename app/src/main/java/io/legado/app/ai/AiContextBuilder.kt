package io.legado.app.ai

object AiContextBuilder {

    const val MAX_CURRENT_CHAPTER_CHARS = 6000
    const val MAX_HISTORY_MESSAGES = 12
    private const val MAX_HISTORY_MESSAGE_CHARS = 6000

    fun buildChatSystemPrompt(
        bookName: String,
        author: String,
        readChapterIndex: Int,
        readChapterTitle: String,
        memoryProcessedChapterIndex: Int,
        memory: AiMemoryDocument,
        currentChapterText: String
    ): String {
        val memoryJson = AiMemoryCodec.toJson(memory)
        val readPosition = if (readChapterIndex >= 0) {
            "第 ${readChapterIndex + 1} 章" + if (readChapterTitle.isNotBlank()) "《$readChapterTitle》" else ""
        } else {
            "未知"
        }
        val memoryPosition = if (memoryProcessedChapterIndex >= 0) {
            "第 ${memoryProcessedChapterIndex + 1} 章"
        } else {
            "尚未开始"
        }
        val excerpt = currentChapterText.trim().let { text ->
            if (text.length > MAX_CURRENT_CHAPTER_CHARS) {
                text.take(MAX_CURRENT_CHAPTER_CHARS) + "\n（正文节选到此结束）"
            } else {
                text
            }
        }
        return buildString {
            append("你是“阅读 AI”的中文小说阅读对话助手。只使用下面提供的已读材料回答用户问题。")
            append("“当前阅读进度”只表示用户读到的位置，不代表你拥有后面章节的内容。")
            append("如果已读材料不足以回答，请明确说明“根据已读内容无法确定”，不要猜测或编造未读剧情，也不要引入外部知识。")
            append("回答请使用简体中文，直接、简洁，不要复述这段说明，不要输出 Markdown 代码围栏。\n\n")
            append("【书名】").append(bookName).append('\n')
            append("【作者】").append(author.ifBlank { "未知" }).append('\n')
            append("【当前阅读进度】").append(readPosition).append('\n')
            append("【结构化阅读记忆已整理到】").append(memoryPosition).append('\n')
            append("【结构化阅读记忆（只覆盖已整理章节）】\n")
            append(memoryJson).append('\n')
            append("【当前章节正文节选（已读内容）】\n")
            append(excerpt.ifBlank { "（未获取到当前章节正文）" })
        }
    }

    fun buildChatRequestMessages(
        systemPrompt: String,
        history: List<AiChatMessage>,
        userText: String,
        maxHistory: Int = MAX_HISTORY_MESSAGES
    ): List<AiChatMessage> {
        val normalized = ArrayList<AiChatMessage>()
        history.asSequence()
            .filter { it.role == "user" || it.role == "assistant" }
            .filter { it.content.isNotBlank() }
            .toList()
            .takeLast(maxHistory.coerceAtLeast(0))
            .forEach { message ->
                val content = message.content.trim().take(MAX_HISTORY_MESSAGE_CHARS)
                if (normalized.lastOrNull()?.role == message.role) {
                    val previous = normalized.removeAt(normalized.lastIndex)
                    normalized.add(
                        AiChatMessage(previous.role, previous.content + "\n\n" + content)
                    )
                } else {
                    normalized.add(AiChatMessage(message.role, content))
                }
            }
        val message = userText.trim()
        if (normalized.lastOrNull()?.role == "user") {
            val previous = normalized.removeAt(normalized.lastIndex)
            normalized.add(
                AiChatMessage("user", previous.content + "\n\n" + message)
            )
        } else {
            normalized.add(AiChatMessage("user", message))
        }
        return listOf(AiChatMessage("system", systemPrompt)) + normalized
    }
}
