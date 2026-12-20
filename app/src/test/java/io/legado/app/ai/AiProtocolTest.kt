package io.legado.app.ai

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProtocolTest {

    @Test
    fun buildsOpenAiCompatibleChatBody() {
        val body = JsonParser.parseString(
            AiProtocol.buildChatBody(
                AiConfig(endpoint = "https://example.test/v1/chat/completions", model = "reader-model"),
                listOf(
                    AiChatMessage("system", "system prompt"),
                    AiChatMessage("user", "user prompt")
                )
            )
        ).asJsonObject
        assertEquals("reader-model", body.get("model").asString)
        assertEquals(false, body.get("stream").asBoolean)
        assertEquals("system", body.getAsJsonArray("messages")[0].asJsonObject.get("role").asString)
        assertEquals("user prompt", body.getAsJsonArray("messages")[1].asJsonObject.get("content").asString)
    }

    @Test
    fun addsReasoningEffortOnlyWhenRequested() {
        val config = AiConfig(endpoint = "https://example.test/v1/chat/completions", model = "reader-model")
        val messages = listOf(AiChatMessage("user", "hello"))
        val defaultBody = JsonParser.parseString(
            AiProtocol.buildChatBody(config, messages)
        ).asJsonObject
        assertTrue(!defaultBody.has("reasoning_effort"))
        val noneBody = JsonParser.parseString(
            AiProtocol.buildChatBody(config, messages, AiReasoningEffort.NONE)
        ).asJsonObject
        assertEquals("none", noneBody.get("reasoning_effort").asString)
        val lowBody = JsonParser.parseString(
            AiProtocol.buildChatBody(config, messages, AiReasoningEffort.LOW)
        ).asJsonObject
        assertEquals("low", lowBody.get("reasoning_effort").asString)
    }

    @Test
    fun extractsTextFromStringAndContentParts() {
        val asString = """
            {"choices":[{"message":{"role":"assistant","content":"  摘要  "}}]}
        """.trimIndent()
        assertEquals("摘要", AiProtocol.extractText(asString))

        val asParts = """
            {"choices":[{"message":{"content":[{"type":"text","text":"第一段"},{"type":"output_text","text":"第二段"}]}}]}
        """.trimIndent()
        assertEquals("第一段第二段", AiProtocol.extractText(asParts))
    }

    @Test
    fun surfacesServiceError() {
        val error = assertThrows(AiRequestException::class.java) {
            AiProtocol.extractText("""{"error":{"message":"quota exhausted"}}""")
        }
        assertTrue(error.message.orEmpty().contains("quota exhausted"))
    }

    @Test
    fun parsesFencedChapterSummaryJson() {
        val raw = """
            ```json
            {"summary":"主角进入新城。","keyPoints":["城主更换","令牌失踪"]}
            ```
        """.trimIndent()
        val summary = AiProtocol.parseChapterSummary(raw)
        assertEquals("主角进入新城。", summary.summary)
        assertEquals(listOf("城主更换", "令牌失踪"), summary.keyPoints)
    }

    @Test
    fun fallsBackToPlainSummary() {
        val summary = AiProtocol.parseChapterSummary("  这一段只返回了普通文本。 ")
        assertEquals("这一段只返回了普通文本。", summary.summary)
        assertTrue(summary.keyPoints.isEmpty())
    }

    @Test
    fun mapsCommonHttpErrorsToActionableMessages() {
        assertTrue(AiProtocol.userMessageForHttp(401, "{}").contains("API Key"))
        assertTrue(AiProtocol.userMessageForHttp(429, "{}").contains("额度"))
        assertTrue(AiProtocol.userMessageForHttp(404, "{}").contains("接口地址"))
        assertTrue(AiProtocol.userMessageForHttp(400, """{"error":{"message":"bad model"}}""").contains("bad model"))
    }

    @Test
    fun cacheKeysChangeWithKindModelOrContent() {
        val base = AiCacheKeys.chapterSummary("book", 1, "model-a", "content")
        assertEquals(base, AiCacheKeys.chapterSummary("book", 1, "model-a", "content"))
        assertNotEquals(base, AiCacheKeys.chapterSummary("book", 1, "model-b", "content"))
        assertNotEquals(base, AiCacheKeys.chapterSummary("book", 2, "model-a", "content"))
        assertNotEquals(base, AiCacheKeys.chapterSummary("book", 1, "model-a", "content changed"))
        assertNotEquals(
            AiCacheKeys.selection(AiSelectionMode.EXPLAIN, "book", 1, "model-a", "text"),
            AiCacheKeys.selection(AiSelectionMode.SUMMARIZE, "book", 1, "model-a", "text")
        )
    }
}
