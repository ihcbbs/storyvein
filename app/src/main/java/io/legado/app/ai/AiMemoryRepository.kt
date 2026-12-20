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
        你是严谨的中文小说阅读记忆整理助手。每次只处理一章，根据“阅读记忆快照”和“新增章节正文”输出这一章的增量，供应用按章节顺序合并。不得推测未提供的后续剧情，不引入外部知识，也不能把推测写成事实。请只输出一个 JSON 对象，不要输出 Markdown 代码围栏、解释或额外文字。

        目标：让长篇小说的记忆有先后顺序、有明确主体、有因果关系，而不是散乱事实的堆砌。请严格遵守：
        1. events 是本章的故事脉络：按正文发生的先后输出 0～4 条真正推动剧情的事件。title 是 6～20 个字的事件名；description 用 30～90 字写清“谁做了什么，结果怎样”，必须有明确主语和动作，不写“本章”“这一章”或评价。cause 只写正文明确给出的起因，result 只写直接结果，没有依据时留空字符串。characters 写事件直接涉及的人物，优先使用记忆快照中最常用的姓名；location 写明确地点，否则留空。importance 取 1～3：1 是一般推进，2 是关键冲突或转折，3 是核心揭示、高潮或重大改变。不要重复已有事件，也不要把同一件事拆成多条。
        2. characters 只列本章身份、状态、阵营、位置或处境发生明确变化的人物，或首次直接出场且重要的人物。description 写“本章做了什么或发生了什么变化”，不要写静态简历；没有变化的字段留空字符串。人物的 firstChapter 和 lastChapter 不用输出，应用会记录。
        3. relationships 只列本章明确新建、确认、改变或结束的关系。type 用 2～6 个字的稳定称谓；description 写本章的关系变化，status 写当前状态。同一对人物、同一种关系不要重复；关系端点使用规范姓名。
        4. locations 只列本章直接出现且对情节有作用的地点。parent 只在上级地点明确时填写；description 写地点在本章的作用，不重复类型。
        5. questions 记录本章明确留下的疑问、目标或伏笔，或对已有问题的进展与回收。已有未解问题会在记忆快照中带 id：若本章没有实质进展可以保留原样不输出；若需要更新或回收，必须带同一 id，question 保持原题或更精炼，status 用 "open" 或 "resolved"。新问题的 id 留空字符串。description 写当前已知信息和未解点；characters 写相关人物。不要凭空制造悬念。
        6. 没有变化或没有内容的数组返回 []，不要为了凑数输出。不要输出 summary、keyFacts、schemaVersion、firstChapter 或 lastChapter；应用只接收本章增量，并由应用统一合并。
        7. 所有人名、地名和关系称谓保持前后一致；同一人物在本章的变化只输出一次；使用简体中文。

        JSON 结构：{"events":[{"title":"事件名","description":"谁做了什么，结果怎样","cause":"明确起因或空","result":"明确结果或空","characters":["人物甲"],"location":"地点或空","importance":2}],"characters":[{"name":"姓名","aliases":["别名"],"role":"身份","status":"当前状态","faction":"所属势力","location":"当前位置","description":"本章变化"}],"relationships":[{"from":"人物甲","to":"人物乙","type":"关系类型","description":"本章变化","status":"当前状态"}],"locations":[{"name":"地点名","kind":"地点类型","parent":"上级地点","description":"本章作用"}],"questions":[{"id":"已有问题id或空","question":"疑问","description":"线索现状","status":"open","characters":["相关人物"]}]}
    """.trimIndent()

    internal val SEGMENT_INTEGRATION_SYSTEM_PROMPT = """
        你是中文小说的记忆编辑，负责把按章节采集到的原始事件真正梳理整合成连贯的剧情阶段。只依据提供的旧概述、已有阶段和待梳理事件，不推测未读剧情，不引入外部知识，不把事件改写成原文没有的事实。使用简体中文，严格只输出一个 JSON 对象，不要 Markdown 代码围栏或额外文字。

        梳理要求：
        1. 不要把同一件事按章节逐条复述，也不要把事件简单拼接。请把目标相同、因果相连、冲突连续、人物关系相关或发生在同一地点的事件合并整理成 1～4 个剧情阶段（arc）。一个阶段可以覆盖多章；只有一章也可以形成一个阶段，但必须提炼主线。
        2. 每个阶段的 title 用 8～20 个字的主题性标题，不要用“第N章某某”的逐章标题；startChapter 和 endChapter 填写阶段覆盖的章号（与输入事件的“第几章”一致，例如第一章填 1，不要填 0）；summary 用 70～180 字，按“起因或目标、关键行动与冲突、变化或结果”的顺序综合多章事件，写成一两句连贯叙述，不要逐章以“第N章”开头罗列；keyTurn 只写这个阶段最关键的一次转折，没有可留空；characters 写本阶段主线直接涉及的人物，使用输入中的规范姓名。
        3. 待梳理事件按章号与发生顺序给出，可能带有【关键】标记。请优先保留真正推进主线的因果链，弱化重复的日常推进；不要编造事件之间的关系，只在文本明确支持时概括因果。
        4. 已有剧情阶段只用于保持上下文和避免重复，不要改写或重新输出它们；本次只输出尚未覆盖的新阶段，阶段之间按时间顺序排列，章号范围尽量连续覆盖本次事件。
        5. summary 字段写更新后的整段剧情概述，80～220 字、最多 4 句。它应综合旧概述和本次新梳理的剧情阶段，用主线发展的语言概括，不要按章罗列，不出现“本章”“这一章”等元话语，不评价文笔。

        JSON 结构：{"summary":"更新后的本段剧情概述（80～220字，最多4句）","arcs":[{"title":"阶段主题标题","startChapter":1,"endChapter":4,"summary":"综合多章事件的阶段梳理（70～180字）","keyTurn":"最关键转折或空字符串","characters":["规范人物名"]}]}
    """.trimIndent()

    private val client = AiClient()

    private fun requireConfigured(config: AiConfig): AiConfig {
        val normalized = config.normalized()
        if (!normalized.isConfigured) {
            throw AiConfigException("请先填写接口地址和模型名称。")
        }
        return normalized
    }

    suspend fun generateChapterPatch(
        config: AiConfig,
        book: Book,
        chapter: BookChapter,
        rawText: String,
        memorySnapshot: AiMemoryDocument
    ): AiMemoryDocument {
        val normalized = requireConfigured(config)
        val plainText = AiTextSanitizer.toPlainText(rawText)
        if (plainText.isEmpty()) {
            throw AiRequestException("章节正文为空，无法整理阅读记忆。")
        }
        val clipped = plainText.take(MAX_MEMORY_CHAPTER_CHARS)
        val truncated = clipped.length < plainText.length
        val userMessage = buildString {
            append("书名：").append(book.name).append('\n')
            append("作者：").append(book.author).append('\n')
            append("新增章节：第 ").append(chapter.index + 1).append(" 章 ")
                .append(chapter.title).append('\n')
            append("说明：以下记忆快照是本轮并行处理开始前的版本，可能不包含同批次的其他章节；只输出本章相对该快照的增量。\n")
            if (truncated) {
                append("说明：本章超过 ").append(MAX_MEMORY_CHAPTER_CHARS)
                    .append(" 字，以下只提供开头部分，请不要推测未提供的后半部分。\n")
            }
            append("\n已有阅读记忆（JSON）：\n")
                .append(AiMemoryCodec.toJson(compactForPrompt(memorySnapshot))).append('\n')
            append("\n新增章节正文：\n").append(clipped)
            append("\n\n请只输出本章增量 JSON，不要输出 summary、keyFacts、firstChapter 或 lastChapter。")
        }
        val raw = client.chat(
            normalized,
            listOf(
                AiChatMessage("system", MEMORY_SYSTEM_PROMPT),
                AiChatMessage("user", userMessage)
            ),
            reasoningEffort = AiReasoningEffort.LOW
        )
        return AiMemoryCodec.parseChapterPatch(raw)
    }

    suspend fun applyChapterPatch(
        book: Book,
        chapter: BookChapter,
        patch: AiMemoryDocument,
        model: String
    ): AiBookMemory {
        val existing = appDb.aiBookMemoryDao.get(book.bookUrl)
        val currentDocument = AiMemoryCodec.parseDocument(existing?.memoryJson)
        val merged = AiMemoryMerger.merge(currentDocument, patch, chapter.index)
        val previousProcessed = existing?.processedChapterIndex ?: -1
        val shouldAdvance = chapter.index > previousProcessed
        val updated = (existing ?: AiBookMemory(bookUrl = book.bookUrl)).copy(
            bookName = book.name,
            memoryJson = AiMemoryCodec.toJson(merged),
            processedChapterIndex = if (shouldAdvance) chapter.index else previousProcessed,
            processedChapterTitle = if (shouldAdvance) chapter.title else existing?.processedChapterTitle,
            updatedAt = System.currentTimeMillis(),
            model = model
        )
        appDb.aiBookMemoryDao.upsert(updated)
        return updated
    }

    suspend fun updateMemoryForChapter(
        config: AiConfig,
        book: Book,
        chapter: BookChapter,
        rawText: String
    ): AiBookMemory {
        val normalized = requireConfigured(config)
        val snapshot = AiMemoryCodec.parseDocument(appDb.aiBookMemoryDao.get(book.bookUrl)?.memoryJson)
        val patch = generateChapterPatch(normalized, book, chapter, rawText, snapshot)
        return applyChapterPatch(book, chapter, patch, normalized.model)
    }

    /**
     * 把尚未形成阶段的事件交给模型梳理整合为 arcs，并同步生成综合概述。
     * 每 60 条事件为一块（不跨章切断），循环直到所有事件都有阶段覆盖。
     */
    suspend fun synthesizeMemory(
        config: AiConfig,
        bookName: String,
        memory: AiBookMemory
    ): AiBookMemory {
        val normalized = requireConfigured(config)
        var current = memory
        var document = AiMemoryCodec.parseDocument(current.memoryJson)
        var loops = 0
        while (true) {
            val coveredThrough = document.arcs
                .filter { it.endChapter >= 0 }
                .maxOfOrNull { it.endChapter } ?: -1
            val pending = document.events
                .filter { it.chapterIndex > coveredThrough && it.chapterIndex >= 0 }
                .sortedWith(compareBy({ it.chapterIndex }, { it.order }))
            if (pending.isEmpty()) return current
            if (++loops > 20) {
                throw AiRequestException("剧情阶段梳理未覆盖剩余事件，请稍后重新梳理。")
            }
            val chunk = nextSynthesisChunk(pending)
            val minChapter = chunk.first().chapterIndex
            val maxChapter = chunk.last().chapterIndex
            val previousCovered = coveredThrough
            val eventText = chunk.joinToString("\n") { event ->
                buildString {
                    append("第 ").append(event.chapterIndex + 1).append(" 章｜")
                    if (event.importance >= 3) append("【关键】")
                    if (event.title.isNotBlank()) append(event.title).append("：")
                    append(event.description)
                    if (event.cause.isNotBlank()) append("；起因：").append(event.cause)
                    if (event.result.isNotBlank()) append("；结果：").append(event.result)
                    if (event.characters.isNotEmpty()) {
                        append("；涉及人物：").append(event.characters.take(6).joinToString("、"))
                    }
                    if (event.location.isNotBlank()) append("；地点：").append(event.location)
                }
            }
            val previousArcs = document.arcs.sortedBy { it.startChapter }.takeLast(3)
                .joinToString("\n") { arc ->
                    "第 ${arc.startChapter + 1}–${arc.endChapter + 1} 章｜${arc.title}：${arc.summary}"
                }.ifBlank { "暂无" }
            val userMessage = buildString {
                append("书名：").append(bookName).append('\n')
                append("旧的本段概述：").append(document.summary.ifBlank { "暂无" }).append('\n')
                append("\n最近的已有剧情阶段（只作上下文，不要重复输出）：\n")
                    .append(previousArcs).append('\n')
                append("\n本次梳理范围：第 ").append(minChapter + 1).append(" 章至第 ")
                    .append(maxChapter + 1).append(" 章（共 ").append(chunk.size)
                    .append(" 条事件）。\n")
                append("待梳理事件（已按发生顺序给出）：\n").append(eventText)
                append("\n\n请把上面的章节事件梳理整合为剧情阶段，并同步更新整段概述。")
            }
            val raw = client.chat(
                normalized,
                listOf(
                    AiChatMessage("system", SEGMENT_INTEGRATION_SYSTEM_PROMPT),
                    AiChatMessage("user", userMessage)
                ),
                reasoningEffort = AiReasoningEffort.LOW
            )
            val synthesized = AiMemoryCodec.parseArcSynthesis(raw)
            val validArcs = synthesized.arcs.mapNotNull { arc ->
                if (arc.title.isBlank() || arc.summary.isBlank()) return@mapNotNull null
                val start = arc.startChapter.coerceIn(minChapter, maxChapter)
                val end = arc.endChapter.coerceIn(start, maxChapter)
                if (end < start) return@mapNotNull null
                arc.copy(
                    title = arc.title.take(80),
                    startChapter = start,
                    endChapter = end,
                    summary = arc.summary.take(1000),
                    keyTurn = arc.keyTurn.take(200),
                    characters = arc.characters.map { it.take(80) }.filter { it.isNotBlank() }
                        .distinct()
                )
            }.sortedBy { it.startChapter }
            if (validArcs.isEmpty()) {
                throw AiRequestException("模型没有返回可用的剧情阶段，请稍后重新梳理。")
            }
            val newCoveredThrough = validArcs.maxOf { it.endChapter }
            if (newCoveredThrough <= previousCovered) {
                throw AiRequestException("模型返回的阶段章号没有推进，请稍后重新梳理。")
            }
            document = document.copy(
                summary = synthesized.summary.ifBlank { document.summary }.take(1200),
                arcs = (document.arcs + validArcs).sortedBy { it.startChapter }
            )
            current = current.copy(
                memoryJson = AiMemoryCodec.toJson(document),
                updatedAt = System.currentTimeMillis(),
                model = normalized.model
            )
            appDb.aiBookMemoryDao.upsert(current)
        }
    }

    private fun compactForPrompt(document: AiMemoryDocument): AiMemoryDocument =
        document.copy(
            events = document.events.takeLast(24),
            characters = document.characters.sortedByDescending { it.lastChapter }.take(40),
            relationships = document.relationships.sortedByDescending { it.lastChapter }.take(40),
            locations = document.locations.sortedByDescending { it.lastChapter }.take(40),
            questions = document.questions
                .filter { it.status == AiMemoryQuestionStatus.OPEN }.take(20),
            keyFacts = document.keyFacts.take(20)
        )

    private fun nextSynthesisChunk(events: List<AiMemoryEvent>): List<AiMemoryEvent> {
        val chunk = ArrayList<AiMemoryEvent>()
        var firstChapter = -1
        for (chapterEvents in events.groupBy { it.chapterIndex }.toSortedMap().values) {
            val chapterIndex = chapterEvents.first().chapterIndex
            val wouldExceedEvents = chunk.isNotEmpty() && chunk.size + chapterEvents.size > 60
            val wouldExceedChapters = firstChapter >= 0 && chapterIndex - firstChapter >= 30
            if (wouldExceedEvents || wouldExceedChapters) break
            if (firstChapter < 0) firstChapter = chapterIndex
            chunk.addAll(chapterEvents.sortedBy { it.order })
        }
        if (chunk.isEmpty()) {
            return events.take(60)
        }
        return chunk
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
