package io.legado.app.ai

data class AiConfig(
    val endpoint: String = "",
    val model: String = "",
    val apiKey: String = ""
) {
    val isConfigured: Boolean
        get() = endpoint.isNotBlank() && model.isNotBlank()

    fun normalized(): AiConfig = copy(
        endpoint = endpoint.trim(),
        model = model.trim(),
        apiKey = apiKey.trim()
    )
}

data class AiChatMessage(
    val role: String,
    val content: String
)

enum class AiReasoningEffort(val requestValue: String?) {
    DEFAULT(null),
    NONE("none"),
    LOW("low")
}

data class AiResult(
    val text: String,
    val fromCache: Boolean,
    val model: String
)

data class ChapterSummary(
    val summary: String,
    val keyPoints: List<String>
) {
    fun toDisplayText(): String = buildString {
        append(summary.trim())
        if (keyPoints.isNotEmpty()) {
            append("\n\n要点\n")
            keyPoints.forEach { point ->
                append("• ").append(point.trim()).append('\n')
            }
        }
    }.trim()
}

enum class AiSelectionMode(val cacheKind: String) {
    EXPLAIN("selection_explain"),
    SUMMARIZE("selection_summarize")
}

class AiRequestException(
    message: String,
    val statusCode: Int? = null,
    cause: Throwable? = null
) : Exception(message, cause)

class AiConfigException(message: String) : Exception(message)
