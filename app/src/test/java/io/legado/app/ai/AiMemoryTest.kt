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
        assertTrue(prompt.contains("严格只输出一个 JSON 对象"))
        assertTrue(prompt.contains("80～200 字"))
        assertTrue(prompt.contains("最多 3 句"))
        assertTrue(prompt.contains("直接出场"))
        assertTrue(prompt.contains("通常 0～4 条"))
        assertTrue(prompt.contains("不要为了凑数输出"))
        assertTrue(prompt.contains("更新后的已读剧情概述"))
        assertTrue(prompt.contains("当前分段"))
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
