package io.legado.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiTextChunkerTest {

    @Test
    fun shortTextStaysInOneChunk() {
        assertEquals(listOf("短文本"), AiTextChunker.split("短文本", maxChars = 100, maxChunks = 6))
    }

    @Test
    fun longTextIsSplitWithoutExceedingChunkLimit() {
        val sentences = (1..30).joinToString("") { "这是第${it}句。" }
        val chunks = AiTextChunker.split(sentences, maxChars = 20, maxChunks = 100)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 20 })
        assertEquals(sentences, chunks.joinToString(""))
    }

    @Test
    fun chunkCountIsCapped() {
        val text = (1..100).joinToString("") { "第${it}句。" }
        val chunks = AiTextChunker.split(text, maxChars = 10, maxChunks = 3)
        assertEquals(3, chunks.size)
        assertTrue(chunks.all { it.length <= 10 })
    }

    @Test
    fun chunkerCoversWholeTextWhenCapacityAllows() {
        val text = (1..120).joinToString("") { "这是第${it}个句子。" }
        val chunks = AiTextChunker.split(text, maxChars = 60, maxChunks = 30)
        assertTrue(chunks.size <= 30)
        assertTrue(chunks.all { it.length <= 60 })
        assertEquals(text, chunks.joinToString(""))
    }
}
