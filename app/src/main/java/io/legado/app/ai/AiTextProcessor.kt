package io.legado.app.ai

import java.security.MessageDigest
import kotlin.math.min

object AiCacheKeys {

    fun chapterSummary(
        bookUrl: String,
        chapterIndex: Int,
        model: String,
        content: String
    ): String = sha256(
        listOf("chapter_summary", bookUrl, chapterIndex.toString(), model, content)
            .joinToString("\u0000")
    )

    fun selection(
        mode: AiSelectionMode,
        bookUrl: String,
        chapterIndex: Int,
        model: String,
        selectedText: String
    ): String = sha256(
        listOf(mode.cacheKind, bookUrl, chapterIndex.toString(), model, selectedText)
            .joinToString("\u0000")
    )

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
        val hex = "0123456789abcdef"
        return buildString(bytes.size * 2) {
            bytes.forEach { byte ->
                val valueInt = byte.toInt() and 0xff
                append(hex[valueInt ushr 4])
                append(hex[valueInt and 0x0f])
            }
        }
    }
}

object AiTextChunker {

    /**
     * 优先在换行或句末处分段，最多返回 maxChunks 段。调用方应先按总长度上限截取原文。
     */
    fun split(text: String, maxChars: Int, maxChunks: Int): List<String> {
        require(maxChars > 0) { "maxChars 必须大于 0" }
        require(maxChunks > 0) { "maxChunks 必须大于 0" }
        val normalized = text.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return emptyList()
        val chunks = ArrayList<String>(min(maxChunks, 6))
        var start = 0
        while (start < normalized.length && chunks.size < maxChunks) {
            val slotsLeft = maxChunks - chunks.size
            val minimumEnd = maxOf(start + 1, normalized.length - (slotsLeft - 1) * maxChars)
            var end = min(normalized.length, start + maxChars)
            if (end < normalized.length) {
                val newline = normalized.lastIndexOf('\n', end - 1)
                val sentenceEnd = normalized.lastIndexOfAny(charArrayOf('。', '！', '？', '；', '”'), end - 1)
                val boundary = maxOf(newline, sentenceEnd + 1)
                if (boundary >= minimumEnd && boundary > start + maxChars / 2 && boundary <= end) {
                    end = boundary
                }
            }
            val chunk = normalized.substring(start, end).trim()
            if (chunk.isNotEmpty()) chunks.add(chunk)
            start = end
            while (start < normalized.length && normalized[start] == '\n') start++
        }
        return chunks
    }
}
