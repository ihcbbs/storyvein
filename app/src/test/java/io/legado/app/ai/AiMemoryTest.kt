package io.legado.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AiMemoryTest {

    @Test
    fun parsesPatchAndRoundTripsStoredJson() {
        val raw = """
            ```json
            {"summary":"主角进入新城。","characters":[{"name":"林舟","aliases":["阿舟"],"role":"主角","status":"警觉"}],"relationships":[{"from":"林舟","to":"顾言","type":"朋友","description":"旧识"}],"locations":[{"name":"旧钟楼","kind":"建筑"}],"keyFacts":["匿名信来自顾言"]}
            ```
        """.trimIndent()
        val patch = AiMemoryCodec.parseModelPatch(raw)
        assertEquals("主角进入新城。", patch.summary)
        assertEquals("林舟", patch.characters.first().name)
        assertEquals("朋友", patch.relationships.first().type)
        assertEquals("匿名信来自顾言", patch.keyFacts.first())
        val stored = AiMemoryCodec.toJson(patch)
        assertEquals(patch, AiMemoryCodec.parseDocument(stored))
    }

    @Test
    fun rejectsInvalidOrEmptyPatch() {
        assertThrows(AiRequestException::class.java) {
            AiMemoryCodec.parseModelPatch("not json")
        }
        assertThrows(AiRequestException::class.java) {
            AiMemoryCodec.parseModelPatch("{}")
        }
        assertThrows(AiRequestException::class.java) {
            AiMemoryCodec.parseChapterPatch("{}")
        }
    }

    @Test
    fun mergeUpdatesCharacterAndAddsRelationship() {
        val current = AiMemoryDocument(
            summary = "旧概述",
            characters = listOf(
                AiMemoryCharacter(
                    name = "林舟",
                    aliases = listOf("阿舟"),
                    status = "平静",
                    firstChapter = 0,
                    lastChapter = 0
                )
            ),
            keyFacts = listOf("林舟收到匿名信")
        )
        val patch = AiMemoryDocument(
            summary = "新概述",
            characters = listOf(
                AiMemoryCharacter(name = "林舟", aliases = listOf("舟哥"), status = "警觉"),
                AiMemoryCharacter(name = "顾言", role = "旧书铺店主")
            ),
            relationships = listOf(
                AiMemoryRelationship(
                    from = "林舟",
                    to = "顾言",
                    type = "朋友",
                    description = "向顾言打听钟楼"
                )
            ),
            keyFacts = listOf("林舟收到匿名信", "顾言认识修钟匠")
        )
        val merged = AiMemoryMerger.merge(current, patch, chapterIndex = 2)
        assertEquals("新概述", merged.summary)
        val lin = merged.characters.first { it.name == "林舟" }
        assertEquals("警觉", lin.status)
        assertEquals(0, lin.firstChapter)
        assertEquals(2, lin.lastChapter)
        assertTrue(lin.aliases.containsAll(listOf("阿舟", "舟哥")))
        val gu = merged.characters.first { it.name == "顾言" }
        assertEquals(2, gu.firstChapter)
        assertEquals(1, merged.relationships.size)
        assertEquals(2, merged.relationships.first().firstChapter)
        assertEquals(2, merged.keyFacts.size)
    }

    @Test
    fun mergeKeepsSummaryWhenPatchIsBlankAndCreatesMissingEndpoint() {
        val current = AiMemoryDocument(summary = "已有概述")
        val patch = AiMemoryDocument(
            relationships = listOf(
                AiMemoryRelationship(from = "顾言", to = "沈明远", type = "师徒")
            )
        )
        val merged = AiMemoryMerger.merge(current, patch, chapterIndex = 3)
        assertEquals("已有概述", merged.summary)
        assertEquals(setOf("顾言", "沈明远"), merged.characters.map { it.name }.toSet())
        assertEquals(3, merged.relationships.first().lastChapter)
    }

    @Test
    fun sanitizerPreservesPlainTextAndRemovesHtml() {
        assertEquals("第一段", AiTextSanitizer.toPlainText("第一段"))
        val plain = AiTextSanitizer.toPlainText("<p>第一段</p><p>第二段</p>")
        assertTrue(plain.contains("第一段"))
        assertTrue(plain.contains("第二段"))
        assertTrue(!plain.contains("<"))
    }

    @Test
    fun memoryPromptAsksForConciseStructuredUpdates() {
        val prompt = AiMemoryRepository.MEMORY_SYSTEM_PROMPT
        assertTrue(prompt.contains("请只输出一个 JSON 对象"))
        assertTrue(prompt.contains("按正文发生的先后"))
        assertTrue(prompt.contains("0～4 条真正推动剧情的事件"))
        assertTrue(prompt.contains("30～90 字"))
        assertTrue(prompt.contains("importance 取 1～3"))
        assertTrue(prompt.contains("questions 记录"))
        assertTrue(prompt.contains("不要输出 summary、keyFacts"))
        assertTrue(prompt.contains("不要为了凑数输出"))
        val integrationPrompt = AiMemoryRepository.SEGMENT_INTEGRATION_SYSTEM_PROMPT
        assertTrue(integrationPrompt.contains("严格只输出一个 JSON 对象"))
        assertTrue(integrationPrompt.contains("恰好 1 个剧情阶段"))
        assertTrue(integrationPrompt.contains("完整覆盖本部分"))
        assertTrue(integrationPrompt.contains("startChapter"))
        assertTrue(integrationPrompt.contains("不要逐章"))
        assertTrue(integrationPrompt.contains("80～220 字"))
    }

    @Test
    fun chapterPatchRoundTripAndTimelineMergeKeepOrderAndQuestions() {
        val patch = AiMemoryCodec.parseChapterPatch(
            """
            {"events":[
              {"title":"旧书铺发现密信","description":"林舟在旧书铺找到匿名信，决定去钟楼。","cause":"修钟匠留下线索","result":"林舟决定当晚出发","characters":["林舟"],"location":"旧书铺","importance":3},
              {"title":"约定同行","description":"顾言要求与林舟一同调查。","characters":["林舟","顾言"],"importance":2}
            ],"characters":[{"name":"林舟","status":"开始调查"}],
             "relationships":[],"locations":[{"name":"旧书铺","kind":"店铺"}],
             "questions":[{"id":"","question":"谁拿走了钟面？","status":"open","characters":["林舟"]}]}
            """.trimIndent()
        )
        assertEquals("", patch.summary)
        assertEquals(2, patch.events.size)
        val roundTrip = AiMemoryCodec.parseDocument(AiMemoryCodec.toJson(patch))
        assertEquals(patch, roundTrip)

        val current = AiMemoryDocument(
            events = listOf(
                AiMemoryEvent(chapterIndex = 1, order = 1, title = "之后的事件", description = "第二章")
            ),
            questions = listOf(
                AiMemoryQuestion(
                    id = "q1",
                    question = "匿名信是谁写的？",
                    status = AiMemoryQuestionStatus.OPEN,
                    openedChapter = 0,
                    lastChapter = 1
                )
            )
        )
        val resolved = AiMemoryDocument(
            questions = listOf(
                AiMemoryQuestion(
                    id = "q1",
                    question = "匿名信是谁写的？",
                    description = "顾言承认信是他写的。",
                    status = AiMemoryQuestionStatus.RESOLVED,
                    characters = listOf("顾言")
                )
            )
        )
        val merged = AiMemoryMerger.merge(current, patch, chapterIndex = 2)
        assertEquals(listOf(1, 2, 2), merged.events.map { it.chapterIndex })
        assertEquals(listOf(0, 1), merged.events.takeLast(2).map { it.order })
        assertTrue(merged.events.last().title == "约定同行")
        val open = merged.questions.first { it.question == "谁拿走了钟面？" }
        assertTrue(open.id.isNotBlank())
        assertEquals(2, open.openedChapter)
        val settled = AiMemoryMerger.merge(merged, resolved, chapterIndex = 4)
        val question = settled.questions.first { it.id == "q1" }
        assertEquals(AiMemoryQuestionStatus.RESOLVED, question.status)
        assertEquals(0, question.openedChapter)
        assertEquals(4, question.resolvedChapter)
        assertEquals("顾言", question.characters.first())
    }

    @Test
    fun timelineAndQuestionsHaveChronologicalPresentation() {
        val timeline = AiMemoryFormatter.formatTimeline(
            listOf(
                AiMemoryEvent(
                    chapterIndex = 12,
                    order = 1,
                    title = "钟楼对峙",
                    description = "林舟在钟楼与顾言对峙。",
                    cause = "寻找钟面",
                    result = "顾言承认身份",
                    characters = listOf("林舟", "顾言"),
                    location = "旧钟楼",
                    importance = 3
                ),
                AiMemoryEvent(
                    chapterIndex = 2,
                    order = 0,
                    title = "收到匿名信",
                    description = "林舟收到一封匿名信。",
                    characters = listOf("林舟"),
                    importance = 2
                )
            )
        )
        assertTrue(timeline.indexOf("第 1–10 章") < timeline.indexOf("第 11–20 章"))
        assertTrue(timeline.contains("第 3 章｜收到匿名信"))
        assertTrue(timeline.contains("【关键】第 13 章｜钟楼对峙"))
        assertTrue(timeline.contains("起因：寻找钟面"))
        assertTrue(timeline.contains("人物：林舟、顾言 · 地点：旧钟楼"))

        val questions = AiMemoryFormatter.formatQuestions(
            listOf(
                AiMemoryQuestion(
                    id = "q2",
                    question = "顾言是谁？",
                    description = "顾言承认自己是沈明远。",
                    status = AiMemoryQuestionStatus.RESOLVED,
                    openedChapter = 0,
                    resolvedChapter = 5
                ),
                AiMemoryQuestion(
                    id = "q1",
                    question = "谁拿走了钟面？",
                    status = AiMemoryQuestionStatus.OPEN,
                    openedChapter = 2,
                    lastChapter = 4,
                    characters = listOf("林舟", "顾言")
                )
            )
        )
        assertTrue(questions.indexOf("【未解】谁拿走了钟面？") < questions.indexOf("【已解】顾言是谁？"))
        assertTrue(questions.contains("第 3 章提出，最近更新第 5 章"))
        assertTrue(questions.contains("第 1 章提出，第 6 章回收"))
    }

    @Test
    fun arcsParseToStoredChaptersAndFormatAsSynthesis() {
        val synthesis = AiMemoryCodec.parseArcSynthesis(
            """
            {"summary":"林舟因匿名信调查旧钟楼，与顾言从试探走向合作，并确认钟面失窃的关键线索。",
             "arcs":[
               {"title":"匿名信与旧钟楼调查","startChapter":1,"endChapter":4,
                "summary":"林舟收到匿名信后前往旧书铺，顾言承认拿走钟面，两人约定共同调查旧钟楼。",
                "keyTurn":"顾言承认拿走钟面","characters":["林舟","顾言"]},
               {"title":"钟面隐藏位置","startChapter":5,"endChapter":8,
                "summary":"两人在旧钟楼找到怀表，逐步追查钟面的隐藏位置。",
                "keyTurn":"怀表指向新位置","characters":["林舟"]}
             ]}
            """.trimIndent()
        )
        assertEquals(0, synthesis.arcs.first().startChapter)
        assertEquals(3, synthesis.arcs.first().endChapter)
        assertEquals("匿名信与旧钟楼调查", synthesis.arcs.first().title)
        val text = AiMemoryFormatter.formatArcs(synthesis.arcs)
        assertTrue(text.indexOf("匿名信与旧钟楼调查") < text.indexOf("钟面隐藏位置"))
        assertTrue(text.contains("第 1–4 章"))
        assertTrue(text.contains("关键转折：顾言承认拿走钟面"))
        assertTrue(text.contains("涉及人物：林舟、顾言"))
        val roundTrip = AiMemoryCodec.parseDocument(AiMemoryCodec.toJson(synthesis))
        assertEquals(synthesis.arcs, roundTrip.arcs)

        val current = AiMemoryDocument(
            summary = synthesis.summary,
            arcs = synthesis.arcs,
            events = listOf(
                AiMemoryEvent(chapterIndex = 7, order = 0, title = "旧事件", description = "旧事件")
            )
        )
        val merged = AiMemoryMerger.merge(
            current,
            AiMemoryDocument(
                characters = listOf(AiMemoryCharacter(name = "林舟", status = "新的状态"))
            ),
            chapterIndex = 8
        )
        assertEquals(synthesis.arcs, merged.arcs)
        assertEquals(synthesis.summary, merged.summary)
    }

    @Test
    fun synthesisPartsUse30ChaptersOr100kCharsAndParseWordCounts() {
        val thirtyChapters = AiMemoryRepository.planNextSynthesisPart(
            startChapter = 0,
            processedLimit = 100,
            chapterChars = (0..100).associateWith { 3_000 }
        )
        assertEquals(0, thirtyChapters.startChapter)
        assertEquals(29, thirtyChapters.endChapter)
        assertEquals(90_000, thirtyChapters.charCount)

        val next = AiMemoryRepository.planNextSynthesisPart(
            startChapter = 30,
            processedLimit = 100,
            chapterChars = (0..100).associateWith { 3_000 }
        )
        assertEquals(30, next.startChapter)
        assertEquals(59, next.endChapter)

        val byChars = AiMemoryRepository.planNextSynthesisPart(
            startChapter = 0,
            processedLimit = 10,
            chapterChars = mapOf(0 to 40_000, 1 to 30_000, 2 to 30_000, 3 to 10_000)
        )
        assertEquals(0, byChars.startChapter)
        assertEquals(2, byChars.endChapter)
        assertEquals(100_000, byChars.charCount)

        // 单章超过 10 万字也至少处理这一章。
        val huge = AiMemoryRepository.planNextSynthesisPart(
            startChapter = 0,
            processedLimit = 5,
            chapterChars = mapOf(0 to 120_000, 1 to 1)
        )
        assertEquals(0, huge.endChapter)
        assertEquals(120_000, huge.charCount)

        assertEquals(123_000, AiMemoryRepository.parseChapterWordCount("12.3万字"))
        assertEquals(1_234, AiMemoryRepository.parseChapterWordCount("1234字"))
        assertEquals(1_234, AiMemoryRepository.parseChapterWordCount("1,234字"))
        assertEquals(0, AiMemoryRepository.parseChapterWordCount(null))
    }

    @Test
    fun partArcAlwaysCoversFullPartAndCoverageRoundTripsThroughMerge() {
        val malformed = listOf(
            AiMemoryArc(
                title = "中段标题",
                startChapter = 10,
                endChapter = 15,
                summary = "只覆盖了部分章节的摘要。"
            ),
            AiMemoryArc(
                title = "后段标题",
                startChapter = 20,
                endChapter = 25,
                summary = "另一个不连续范围的摘要。",
                characters = listOf("林舟")
            )
        )
        val normalized = AiMemoryRepository.normalizePartArc(malformed, 0, 29)!!
        assertEquals(0, normalized.startChapter)
        assertEquals(29, normalized.endChapter)
        assertTrue(normalized.summary.contains("只覆盖了部分章节"))
        assertTrue(normalized.summary.contains("另一个不连续范围"))
        assertEquals(listOf("林舟"), normalized.characters)

        val document = AiMemoryDocument(
            summary = "概述",
            arcs = listOf(normalized),
            synthesisCoveredThrough = 29
        )
        val roundTrip = AiMemoryCodec.parseDocument(AiMemoryCodec.toJson(document))
        assertEquals(29, roundTrip.synthesisCoveredThrough)
        assertEquals(document.arcs, roundTrip.arcs)
        val merged = AiMemoryMerger.merge(
            roundTrip,
            AiMemoryDocument(events = listOf(AiMemoryEvent(chapterIndex = 30))),
            chapterIndex = 30
        )
        assertEquals(29, merged.synthesisCoveredThrough)
        assertEquals(document.arcs, merged.arcs)
        assertEquals(-1, AiMemoryCodec.parseDocument("""{"schemaVersion":2,"arcs":[]}""").synthesisCoveredThrough)
    }

    @Test
    fun orphanSegmentBoundaryFallsBackToPreviousCheckpointOrStart() {
        // 只有 start=207 却没有结尾为 206 的检查点：这是异常孤立边界，应从第 1 章补齐。
        assertEquals(0, AiCatchupManager.resolveEffectiveStart(207, emptyList()))
        // 有效检查点边界：结束章 206 正好衔接 start=207，保持原分段。
        assertEquals(207, AiCatchupManager.resolveEffectiveStart(207, listOf(206)))
        // 删除边界检查点后还有更早的检查点：从更早分段的下一章补齐。
        assertEquals(101, AiCatchupManager.resolveEffectiveStart(207, listOf(100)))
        assertEquals(0, AiCatchupManager.resolveEffectiveStart(0, emptyList()))
    }

    @Test
    fun formatterUsesDistinctLinesForMetadata() {
        val character = AiMemoryCharacter(
            name = "顾言",
            aliases = listOf("沈明远"),
            role = "旧书铺店主",
            status = "承认身份",
            description = "实为修钟匠学徒。"
        )
        assertEquals(
            "• 顾言\n  身份：旧书铺店主\n  别名：沈明远\n  状态：承认身份\n  简介：实为修钟匠学徒。",
            AiMemoryFormatter.formatCharacters(listOf(character))
        )
        val relation = AiMemoryRelationship(
            from = "顾言",
            to = "林舟",
            type = "合作请求",
            description = "请林舟找回钟面。",
            status = "已约定"
        )
        assertEquals(
            "• 顾言 与 林舟：合作请求\n  说明：请林舟找回钟面。\n  状态：已约定",
            AiMemoryFormatter.formatRelationships(listOf(relation))
        )
        val location = AiMemoryLocation(
            name = "旧钟楼顶层",
            kind = "建筑内",
            parent = "旧钟楼",
            description = "窗边有怀表。"
        )
        assertEquals(
            "• 旧钟楼顶层\n  类型：建筑内\n  上级地点：旧钟楼\n  说明：窗边有怀表。",
            AiMemoryFormatter.formatLocations(listOf(location))
        )
        assertEquals("• A\n• B", AiMemoryFormatter.formatFacts(listOf("A", "B")))
    }
}
