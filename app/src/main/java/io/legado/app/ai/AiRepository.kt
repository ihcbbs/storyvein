package io.legado.app.ai

import io.legado.app.data.appDb
import io.legado.app.data.entities.AiCache

object AiRepository {

    private const val MAX_CHAPTER_CHARS = 12_000
    private const val MAX_CHUNK_COUNT = 6
    private const val MAX_TOTAL_CHAPTER_CHARS = MAX_CHAPTER_CHARS * MAX_CHUNK_COUNT
    private const val MAX_SELECTION_CHARS = 12_000

    private const val CHAPTER_SUMMARY_SYSTEM_PROMPT =
        "你是中文小说阅读助手。只依据用户提供的当前章节正文作答，不推测未提供的后续剧情，不引入外部资料。" +
            "请使用简体中文，严格只输出一个 JSON 对象，不要输出 Markdown 代码围栏或任何额外文字。" +
            "JSON 格式为：{\"summary\":\"本章梗概\",\"keyPoints\":[\"读者后续需要记住的关键信息\"]}。" +
            "summary 用 80～200 字概括本章主线；keyPoints 给出 3～6 条，只写本章已经明确出现的人物、关系、目标、地点、物品或重要设定。"

    private const val CHAPTER_MERGE_SYSTEM_PROMPT =
        "你是中文小说阅读助手。下面提供的是同一章按顺序分段生成的摘要，并不是章节原文。" +
            "请只根据这些分段摘要整合整章内容，不得补写摘要没有提供的信息，也不要推测未读情节。" +
            "请使用简体中文，严格只输出一个 JSON 对象，不要输出 Markdown 代码围栏或任何额外文字。" +
            "JSON 格式为：{\"summary\":\"本章梗概\",\"keyPoints\":[\"读者后续需要记住的关键信息\"]}。" +
            "summary 用 80～220 字概括本章主线；keyPoints 给出 3～8 条。"

    private const val CHUNK_SYSTEM_PROMPT =
        "你是中文小说阅读助手。只依据用户提供的章节片段概括，不推测未提供的情节，不引用外部资料。" +
            "请使用简体中文输出一段 120～200 字的摘要，只写情节推进、人物状态和重要设定；不要分点，不要标题，不要 Markdown。"

    private const val EXPLAIN_SYSTEM_PROMPT =
        "你是耐心、准确的中文阅读助手。请解释用户选中的文字：先说明字面意思，再在有必要时解释词语、典故、指代或言外之意。" +
            "只依据选中文字以及给出的书名、章节名作答；若信息不足，请直接说明需要更多上下文，不编造书中情节。" +
            "若选中的是人物名或专名，请说明它在当前文字中的作用。用简洁的简体中文输出纯文本，不使用 Markdown，不超过 250 字。"

    private const val SUMMARIZE_SYSTEM_PROMPT =
        "你是中文阅读助手。请用简体中文概括用户选中的文字，保留关键人物、事件、结论或信息。" +
            "只依据选中文字和给出的书名、章节名作答，不补写未提供的情节。输出纯文本，不使用 Markdown，不超过 200 字。"

    private val client = AiClient()

    suspend fun testConnection(config: AiConfig) {
        val normalized = requireConfigured(config)
        client.testConnection(normalized)
    }

    suspend fun clearCache() {
        appDb.aiCacheDao.clear()
    }

    suspend fun cacheCount(): Int = appDb.aiCacheDao.count()

    suspend fun summarizeChapter(
        config: AiConfig,
        bookUrl: String,
        bookName: String,
        chapterIndex: Int,
        chapterTitle: String,
        rawText: String,
        force: Boolean = false
    ): AiResult {
        val normalizedConfig = requireConfigured(config)
        val text = rawText.trim()
        if (text.isEmpty()) {
            throw AiRequestException("本章正文为空，无法生成摘要。")
        }
        val clipped = if (text.length > MAX_TOTAL_CHAPTER_CHARS) {
            text.take(MAX_TOTAL_CHAPTER_CHARS)
        } else {
            text
        }
        val truncated = clipped.length < text.length
        val cacheKey = AiCacheKeys.chapterSummary(
            bookUrl = bookUrl,
            chapterIndex = chapterIndex,
            model = normalizedConfig.model,
            content = clipped
        )
        if (!force) {
            appDb.aiCacheDao.getByKey(cacheKey)?.let { cached ->
                return AiResult(
                    text = cached.content,
                    fromCache = true,
                    model = cached.model
                )
            }
        }
        val summaryText = if (clipped.length <= MAX_CHAPTER_CHARS) {
            val raw = client.chat(
                normalizedConfig,
                listOf(
                    AiChatMessage("system", CHAPTER_SUMMARY_SYSTEM_PROMPT),
                    AiChatMessage(
                        "user",
                        buildChapterUserMessage(bookName, chapterTitle, clipped, truncated)
                    )
                ),
                reasoningEffort = AiReasoningEffort.NONE
            )
            AiProtocol.parseChapterSummary(raw).toDisplayText()
        } else {
            val chunks = AiTextChunker.split(clipped, MAX_CHAPTER_CHARS, MAX_CHUNK_COUNT)
            val partialSummaries = chunks.mapIndexed { index, chunk ->
                client.chat(
                    normalizedConfig,
                    listOf(
                        AiChatMessage("system", CHUNK_SYSTEM_PROMPT),
                        AiChatMessage(
                            "user",
                            buildString {
                                append("书名：").append(bookName).append('\n')
                                append("章节：").append(chapterTitle).append('\n')
                                append("本章第 ").append(index + 1).append(" 段，共 ")
                                    .append(chunks.size).append(" 段。\n\n")
                                append(chunk)
                            }
                        )
                    ),
                    reasoningEffort = AiReasoningEffort.NONE
                ).trim()
            }
            val merged = partialSummaries.mapIndexed { index, summary ->
                "第 ${index + 1} 段：$summary"
            }.joinToString("\n")
            val raw = client.chat(
                normalizedConfig,
                listOf(
                    AiChatMessage("system", CHAPTER_MERGE_SYSTEM_PROMPT),
                    AiChatMessage(
                        "user",
                        "书名：$bookName\n章节：$chapterTitle\n\n$merged"
                    )
                ),
                reasoningEffort = AiReasoningEffort.NONE
            )
            AiProtocol.parseChapterSummary(raw).toDisplayText()
        }
        val displayText = buildString {
            append(summaryText)
            if (truncated) {
                append("\n\n说明：本章超过 ")
                    .append(MAX_TOTAL_CHAPTER_CHARS)
                    .append(" 字，本次只分析了开头 ")
                    .append(MAX_TOTAL_CHAPTER_CHARS)
                    .append(" 字。")
            }
        }
        appDb.aiCacheDao.upsert(
            AiCache(
                cacheKey = cacheKey,
                bookUrl = bookUrl,
                chapterIndex = chapterIndex,
                kind = "chapter_summary",
                content = displayText,
                model = normalizedConfig.model,
                createdAt = System.currentTimeMillis()
            )
        )
        return AiResult(text = displayText, fromCache = false, model = normalizedConfig.model)
    }

    suspend fun processSelection(
        config: AiConfig,
        mode: AiSelectionMode,
        selectedText: String,
        bookUrl: String,
        bookName: String,
        chapterIndex: Int,
        chapterTitle: String,
        force: Boolean = false
    ): AiResult {
        val normalizedConfig = requireConfigured(config)
        val text = selectedText.trim()
        if (text.isEmpty()) {
            throw AiRequestException("没有可用的选中文字。")
        }
        if (text.length > MAX_SELECTION_CHARS) {
            throw AiRequestException("选中文字过长（共 ${text.length} 字）。请缩减到 12000 字以内后再试。")
        }
        val cacheKey = AiCacheKeys.selection(
            mode = mode,
            bookUrl = bookUrl,
            chapterIndex = chapterIndex,
            model = normalizedConfig.model,
            selectedText = text
        )
        if (!force) {
            appDb.aiCacheDao.getByKey(cacheKey)?.let { cached ->
                return AiResult(
                    text = cached.content,
                    fromCache = true,
                    model = cached.model
                )
            }
        }
        val systemPrompt = when (mode) {
            AiSelectionMode.EXPLAIN -> EXPLAIN_SYSTEM_PROMPT
            AiSelectionMode.SUMMARIZE -> SUMMARIZE_SYSTEM_PROMPT
        }
        val raw = client.chat(
            normalizedConfig,
            listOf(
                AiChatMessage("system", systemPrompt),
                AiChatMessage(
                    "user",
                    "书名：$bookName\n章节：$chapterTitle\n\n选中文字：\n$text"
                )
            ),
            reasoningEffort = if (mode == AiSelectionMode.SUMMARIZE) {
                AiReasoningEffort.NONE
            } else {
                AiReasoningEffort.DEFAULT
            }
        ).trim()
        if (raw.isBlank()) {
            throw AiRequestException("模型没有返回内容，请重新生成。")
        }
        appDb.aiCacheDao.upsert(
            AiCache(
                cacheKey = cacheKey,
                bookUrl = bookUrl,
                chapterIndex = chapterIndex,
                kind = mode.cacheKind,
                content = raw,
                model = normalizedConfig.model,
                createdAt = System.currentTimeMillis()
            )
        )
        return AiResult(text = raw, fromCache = false, model = normalizedConfig.model)
    }

    private fun requireConfigured(config: AiConfig): AiConfig {
        val normalized = config.normalized()
        if (!normalized.isConfigured) {
            throw AiConfigException("请先填写接口地址和模型名称。")
        }
        return normalized
    }

    private fun buildChapterUserMessage(
        bookName: String,
        chapterTitle: String,
        content: String,
        truncated: Boolean
    ): String = buildString {
        append("书名：").append(bookName).append('\n')
        append("章节：").append(chapterTitle).append('\n')
        if (truncated) {
            append("说明：本章过长，以下只提供了开头部分；请不要推测未提供的后半部分。\n")
        }
        append("\n章节正文：\n").append(content)
    }
}
