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

    suspend fun chat(config: AiConfig, messages: List<AiChatMessage>): String {
        val normalized = config.normalized()
        if (!normalized.isConfigured) {
            throw AiConfigException("请先填写完整的接口地址和模型名称。")
        }
        val request = try {
            Request.Builder()
                .url(normalized.endpoint)
                .post(
                    AiProtocol.buildChatBody(normalized, messages)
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
        response.use {
            val bodyText = it.body.string()
            if (!it.isSuccessful) {
                throw AiRequestException(
                    AiProtocol.userMessageForHttp(it.code, bodyText),
                    statusCode = it.code
                )
            }
            return AiProtocol.extractText(bodyText)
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
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .callTimeout(180, TimeUnit.SECONDS)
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
