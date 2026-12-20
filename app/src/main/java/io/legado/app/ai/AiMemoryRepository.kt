package io.legado.app.ai

import io.legado.app.data.appDb
import io.legado.app.data.entities.AiBookMemory
import io.legado.app.data.entities.AiMemoryCheckpoint
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.model.webBook.WebBook
import androidx.room.withTransaction

object AiMemoryRepository {

    private const val MAX_MEMORY_CHAPTER_CHARS = 18_000
    private val NON_STORY_TITLES = setOf(
        "cover", "contents", "table of contents", "目录", "封面", "扉页",
        "版权", "版权信息"
    )

    internal val MEMORY_SYSTEM_PROMPT = """
        你是严谨的中文小说阅读记忆整理助手。只依据下面提供的“已有阅读记忆”和“新增章节正文”整理信息，不得推测未提供的后续剧情，不引入外部知识，也不要把推测写成事实。已有记忆只覆盖当前检查点分段内此前的已读章节；你只能把新增章节的信息并入当前分段，不要把它扩写成整本书的概述。请使用简体中文，严格只输出一个 JSON 对象，不要输出 Markdown 代码围栏、解释或任何额外文字。

        整理目标：让整本书的结构化记忆保持清晰、克制、可读。请遵守以下规则：
        1. summary 写更新后的当前分段已读剧情概述：用 80～200 字、最多 3 句的连贯段落，按时间顺序交代起因、关键行动和结果；保留旧概述中仍然有效的主线，不逐句复述正文，不评价文笔，不写“本章”“这一章”等元话语。
        2. characters 只列本章直接出场且对剧情有作用的人物，或身份、状态、阵营、位置发生明确变化的人物。仅在对话或回忆里被提到、但没有新信息的名字不要单列。description 用一句话写清此人的作用或变化，不要重复身份、状态和别名；没有变化的字段留空字符串，不要重复输出旧资料。
        3. relationships 只列本章明确发生、确认或改变的关系。type 使用 2～6 个字的稳定关系称谓，例如“师徒”“邻居”“敌对”“合作”“亲属”。同一对人物、同一种关系不要重复；description 只写本章新增的变化，不写“两人认识”这类没有信息量的话。
        4. locations 只列本章直接出现且对情节有作用的地点。parent 只在上级地点明确时填写；description 用一句话写地点在情节中的作用，不重复类型或上级地点。
        5. keyFacts 只写尚未被 summary 充分表达、且今后值得记住的短事实，每条一句话，通常 0～4 条；不要重复 summary、人物简介或关系说明中已有的内容。
        6. 人名、地名和关系称谓保持前后一致。人物有常用别名时，把别名放进 aliases；关系端点和人物字段使用最常用的正式姓名。firstChapter 和 lastChapter 不需要输出。
        7. characters、relationships、locations、keyFacts 只输出本章新增或发生变化的内容；没有内容的数组返回空数组，不要为了凑数输出。summary 必须返回更新后的当前分段已读概述。

        JSON 结构：{"summary":"更新后的已读剧情概述（当前分段，80～200字）","characters":[{"name":"姓名","aliases":["别名"],"role":"身份","status":"当前状态","faction":"所属势力","location":"当前位置","description":"此人的作用或变化"}],"relationships":[{"from":"人物甲","to":"人物乙","type":"关系类型","description":"本章关系变化","status":"当前状态"}],"locations":[{"name":"地点名","kind":"地点类型","parent":"上级地点","description":"地点在情节中的作用"}],"keyFacts":["一条尚未被概述覆盖的关键事实"]}
    """.trimIndent()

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
            append("\n\n请只输出本章增量 JSON，并且必须包含更新后的 summary。")
        }
        val raw = client.chat(
            normalized,
            listOf(
                AiChatMessage("system", MEMORY_SYSTEM_PROMPT),
                AiChatMessage("user", userMessage)
            ),
            reasoningEffort = AiReasoningEffort.LOW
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
        if (isUsableChapterText(cached, chapter.title)) return cached
        if (book.isLocal) return null
        val source = appDb.bookSourceDao.getBookSource(book.origin) ?: return null
        val fetched = runCatching {
            WebBook.getContentAwait(source, book, chapter, needSave = true)
        }.getOrNull()
        return fetched?.takeIf { isUsableChapterText(it, chapter.title) }
    }

    private fun isUsableChapterText(raw: String?, chapterTitle: String): Boolean {
        if (raw.isNullOrBlank()) return false
        val normalizedTitle = chapterTitle.trim().lowercase()
        if (normalizedTitle in NON_STORY_TITLES) {
            return false
        }
        val plain = AiTextSanitizer.toPlainText(raw)
        if (plain.isBlank()) return false
        val compactText = plain.filterNot { it.isWhitespace() }
        val compactTitle = chapterTitle.filterNot { it.isWhitespace() }
        return compactText.isNotEmpty() &&
            (compactTitle.isEmpty() || compactText != compactTitle)
    }

    suspend fun createCheckpoint(
        book: Book,
        active: AiBookMemory,
        chapter: BookChapter
    ): AiMemoryCheckpoint {
        if (active.processedChapterIndex < active.startChapterIndex) {
            throw AiRequestException("当前段还没有已整理的内容。")
        }
        if (active.processedChapterIndex != chapter.index) {
            throw AiRequestException("检查点必须位于当前段已整理的最后一章。")
        }
        val now = System.currentTimeMillis()
        val checkpoint = AiMemoryCheckpoint(
            bookUrl = book.bookUrl,
            startChapterIndex = active.startChapterIndex,
            endChapterIndex = chapter.index,
            endChapterTitle = chapter.title,
            memoryJson = active.memoryJson,
            createdAt = now,
            model = active.model
        )
        val nextMemory = active.copy(
            bookName = book.name,
            memoryJson = AiMemoryCodec.toJson(AiMemoryDocument()),
            startChapterIndex = chapter.index + 1,
            processedChapterIndex = chapter.index,
            processedChapterTitle = null,
            updatedAt = now
        )
        val id = appDb.withTransaction {
            val checkpointId = appDb.aiMemoryCheckpointDao.insert(checkpoint)
            appDb.aiBookMemoryDao.upsert(nextMemory)
            appDb.aiCatchupStateDao.delete(book.bookUrl)
            checkpointId
        }
        return checkpoint.copy(id = id)
    }

    suspend fun resetMemoryAndChat(bookUrl: String) {
        appDb.aiBookMemoryDao.delete(bookUrl)
        appDb.aiMemoryCheckpointDao.deleteByBook(bookUrl)
        appDb.aiCatchupStateDao.delete(bookUrl)
        appDb.aiChatMessageDao.clear(bookUrl)
    }
}
