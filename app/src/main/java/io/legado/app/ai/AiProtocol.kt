package io.legado.app.ai

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * OpenAI Chat Completions 兼容协议的纯数据处理部分，便于在 JVM 单元测试中验证。
 */
object AiProtocol {

    fun buildChatBody(
        config: AiConfig,
        messages: List<AiChatMessage>,
        reasoningEffort: AiReasoningEffort = AiReasoningEffort.DEFAULT
    ): String {
        val root = JsonObject()
        root.addProperty("model", config.model)
        root.addProperty("stream", false)
        root.add(
            "messages",
            JsonArray().apply {
                messages.forEach { message ->
                    add(
                        JsonObject().apply {
                            addProperty("role", message.role)
                            addProperty("content", message.content)
                        }
                    )
                }
            }
        )
        reasoningEffort.requestValue?.let { root.addProperty("reasoning_effort", it) }
        return root.toString()
    }

    fun extractText(responseBody: String): String {
        val root = runCatching { JsonParser.parseString(responseBody) }
            .getOrElse {
                throw AiRequestException("模型服务返回的内容不是有效 JSON。请检查接口地址是否为兼容 Chat Completions 的完整地址。")
            }
        if (!root.isJsonObject) {
            throw AiRequestException("模型服务返回了无法识别的数据。")
        }
        val obj = root.asJsonObject
        obj.get("error")?.takeUnless { it.isJsonNull }?.let { error ->
            throw AiRequestException(errorMessage(error))
        }
        val choices = obj.get("choices")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
        val first = choices?.firstOrNull()
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?: throw AiRequestException("模型服务响应中没有 choices 字段。请检查接口地址与模型名称。")
        val message = first.get("message")
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
        val text = message?.get("content")?.let(::extractContent)
            ?: first.get("text")?.let(::extractContent)
            ?: ""
        if (text.isBlank()) {
            val finishReason = first.get("finish_reason")
                ?.takeIf { it.isJsonPrimitive }
                ?.asString
            val suffix = if (finishReason == "length") {
                "模型输出达到长度上限。"
            } else {
                "模型没有返回文本内容。"
            }
            throw AiRequestException("$suffix 请稍后重试，或换用支持文本输出的模型。")
        }
        return text.trim()
    }

    fun parseChapterSummary(raw: String): ChapterSummary {
        extractJsonObject(raw)?.let { obj ->
            val summary = obj.get("summary")
                ?.takeIf { it.isJsonPrimitive }
                ?.asString
                ?.trim()
                .orEmpty()
            val pointsElement = obj.get("keyPoints")
                ?: obj.get("key_points")
                ?: obj.get("points")
            val points = pointsElement
                ?.takeIf { it.isJsonArray }
                ?.asJsonArray
                ?.mapNotNull { item ->
                    item.takeIf { it.isJsonPrimitive }
                        ?.asString
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                }
                .orEmpty()
            if (summary.isNotEmpty()) {
                return ChapterSummary(summary, points)
            }
        }
        val fallback = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (fallback.isBlank()) {
            throw AiRequestException("模型返回的摘要为空。请重新生成。")
        }
        return ChapterSummary(fallback, emptyList())
    }

    fun userMessageForHttp(code: Int, responseBody: String): String {
        val detail = extractErrorMessage(responseBody)
        val detailSuffix = if (detail.isBlank()) "" else " 服务返回：$detail"
        return when (code) {
            400 -> "模型服务拒绝了请求。请检查模型名称与接口格式。$detailSuffix"
            401, 403 -> "API Key 无效，或当前密钥没有访问该模型的权限。请检查 API Key 与模型名称。"
            404 -> "接口地址或模型不存在。请确认接口地址是完整的 /chat/completions 地址，并核对模型名称。"
            408 -> "模型服务请求超时。请稍后重试。"
            413 -> "本次发送的文本太长，模型服务拒绝处理。请尝试选择更短的文字。"
            429 -> "请求过于频繁，或模型服务额度不足。请稍后重试，并检查用量与余额。"
            in 500..599 -> "模型服务暂时不可用（HTTP $code）。请稍后重试。"
            else -> "模型请求失败（HTTP $code）。$detailSuffix".trim()
        }
    }

    fun extractJsonObject(raw: String): JsonObject? {
        val text = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching {
            JsonParser.parseString(text.substring(start, end + 1))
                .takeIf { it.isJsonObject }
                ?.asJsonObject
        }.getOrNull()
    }

    private fun extractContent(content: JsonElement): String {
        if (content.isJsonNull) return ""
        if (content.isJsonPrimitive) return content.asString
        if (!content.isJsonArray) return ""
        return content.asJsonArray.joinToString("") { part ->
            when {
                part.isJsonPrimitive -> part.asString
                part.isJsonObject -> {
                    val obj = part.asJsonObject
                    val type = obj.get("type")
                        ?.takeIf { it.isJsonPrimitive }
                        ?.asString
                    val text = obj.get("text")
                    if ((type == null || type == "text" || type == "output_text")
                        && text != null
                        && text.isJsonPrimitive
                    ) {
                        text.asString
                    } else {
                        ""
                    }
                }

                else -> ""
            }
        }
    }

    private fun errorMessage(error: JsonElement): String {
        val message = when {
            error.isJsonObject -> error.asJsonObject.get("message")
                ?.takeIf { it.isJsonPrimitive }
                ?.asString

            error.isJsonPrimitive -> error.asString
            else -> null
        }
        return "模型服务返回错误：${message?.take(200)?.ifBlank { "未知错误" } ?: "未知错误"}"
    }

    private fun extractErrorMessage(responseBody: String): String {
        if (responseBody.isBlank() || responseBody.trimStart().startsWith("<")) return ""
        return runCatching {
            val root = JsonParser.parseString(responseBody)
            if (!root.isJsonObject) return@runCatching ""
            val obj = root.asJsonObject
            val error = obj.get("error")
            when {
                error?.isJsonObject == true -> error.asJsonObject.get("message")
                    ?.takeIf { it.isJsonPrimitive }
                    ?.asString

                error?.isJsonPrimitive == true -> error.asString
                obj.get("message")?.isJsonPrimitive == true -> obj.get("message").asString
                else -> ""
            }
        }.getOrNull()
            .orEmpty()
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(200)
    }
}
