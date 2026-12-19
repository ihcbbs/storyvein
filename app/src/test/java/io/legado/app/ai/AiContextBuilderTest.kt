package io.legado.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiContextBuilderTest {

    @Test
    fun systemPromptIncludesReadContextAndMarksExcerptLimit() {
        val memory = AiMemoryDocument(
            summary = "林舟收到匿名信。",
            characters = listOf(AiMemoryCharacter(name = "林舟"))
        )
        val prompt = AiContextBuilder.buildChatSystemPrompt(
            bookName = "测试小说",
            author = "测试作者",
            readChapterIndex = 2,
            readChapterTitle = "钟楼",
            memoryProcessedChapterIndex = 1,
            memory = memory,
            currentChapterText = "当前章节文本".repeat(2000)
        )
        assertTrue(prompt.contains("测试小说"))
        assertTrue(prompt.contains("测试作者"))
        assertTrue(prompt.contains("第 3 章"))
        assertTrue(prompt.contains("第 2 章"))
        assertTrue(prompt.contains("当前章节文本"))
        assertTrue(prompt.contains("正文节选到此结束"))
        assertTrue(prompt.contains("根据已读内容无法确定"))
    }

    @Test
    fun requestMessagesTrimHistoryAndMergeConsecutiveUserTurns() {
        val history = listOf(
            AiChatMessage("system", "should be filtered"),
            AiChatMessage("user", "u1"),
            AiChatMessage("assistant", "a1"),
            AiChatMessage("user", "u2"),
            AiChatMessage("assistant", "a2"),
            AiChatMessage("user", "u3")
        )
        val messages = AiContextBuilder.buildChatRequestMessages(
            systemPrompt = "system context",
            history = history,
            userText = "new question",
            maxHistory = 3
        )
        assertEquals("system", messages.first().role)
        assertEquals("system context", messages.first().content)
        assertEquals(4, messages.size)
        assertEquals("assistant", messages[2].role)
        assertTrue(messages.last().content.contains("u3"))
        assertTrue(messages.last().content.contains("new question"))
        assertFalse(messages.any { it.content.contains("u1") })
    }
}
