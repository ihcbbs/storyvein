package io.legado.app.ai

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resumeWithException

class AiClient(
    private val httpClient: OkHttpClient = defaultHttpClient()
) {

    suspend fun chat(
        config: AiConfig,
        messages: List<AiChatMessage>,
        reasoningEffort: AiReasoningEffort = AiReasoningEffort.DEFAULT
    ): String {
        val normalized = config.normalized()
        if (!normalized.isConfigured) {
            throw AiConfigException("请先填写完整的接口地址和模型名称。")
        }
        var effort = reasoningEffort
        while (true) {
            val request = try {
                Request.Builder()
                    .url(normalized.endpoint)
                    .post(
                        AiProtocol.buildChatBody(normalized, messages, effort)
                            .toRequestBody(JSON_MEDIA_TYPE)
                    )
                    .header("Accept", "application/json")
                    .header("User-Agent", "LegadoAIReader/1.0")
                    .apply {
                        if (normalized.apiKey.isNotBlank()) {
                            header("Authorization", "Bearer ${normalized.apiKey}")
                        }
                    }
                    .build()
            } catch (_: IllegalArgumentException) {
                throw AiRequestException("接口地址格式无效。请输入以 https:// 或 http:// 开头的完整地址。")
            }
            val response = try {
                httpClient.newCall(request).await()
            } catch (e: AiRequestException) {
                throw e
            } catch (e: IOException) {
                throw AiRequestException(networkMessage(e), cause = e)
            }
            val successful = response.isSuccessful
            val responseCode = response.code
            val bodyText = response.use { it.body.string() }
            if (successful) {
                return AiProtocol.extractText(bodyText)
            }
            // 部分兼容服务不接受 reasoning_effort，降级为不发送该字段，避免关闭思考反而破坏总结。
            if ((responseCode == 400 || responseCode == 422) &&
                effort != AiReasoningEffort.DEFAULT
            ) {
                effort = AiReasoningEffort.DEFAULT
                continue
            }
            throw AiRequestException(
                AiProtocol.userMessageForHttp(responseCode, bodyText),
                statusCode = responseCode
            )
        }
    }

    suspend fun testConnection(config: AiConfig) {
        chat(
            config,
            listOf(AiChatMessage("user", "请只回复：连接成功"))
        )
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    continuation.resumeWithException(AiRequestException(networkMessage(e), cause = e))
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) {
                    continuation.resumeWith(Result.success(response))
                } else {
                    response.close()
                }
            }
        })
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private fun defaultHttpClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(300, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .callTimeout(600, TimeUnit.SECONDS)
                .build()

        private fun networkMessage(e: IOException): String = when (e) {
            is UnknownHostException -> "无法解析模型服务地址。请检查网络、DNS 和接口地址。"
            is SocketTimeoutException -> "模型服务响应超时。请稍后重试，或检查接口是否可用。"
            is SSLException -> "HTTPS 安全连接失败。请检查接口地址或证书配置。"
            is ConnectException -> "无法连接模型服务。请检查网络和接口地址。"
            else -> "模型请求失败：${e.localizedMessage ?: e.javaClass.simpleName}"
        }
    }
}
