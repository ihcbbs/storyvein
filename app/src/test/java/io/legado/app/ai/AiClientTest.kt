package io.legado.app.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket

class AiClientTest {

    @Test
    fun sendsBearerTokenAndParsesAssistantText() = runBlocking {
        TestHttpServer(200, """{"choices":[{"message":{"content":"摘要结果"}}]}""").use { server ->
            val result = AiClient().chat(
                AiConfig(endpoint = server.endpoint, model = "demo", apiKey = "local-test-key"),
                listOf(AiChatMessage("user", "hello"))
            )
            assertEquals("摘要结果", result)
            assertEquals("Bearer local-test-key", server.header("Authorization"))
            assertTrue(server.body.contains("\"model\":\"demo\""))
            assertTrue(server.body.contains("\"content\":\"hello\""))
        }
    }

    @Test
    fun mapsUnauthorizedResponseToActionableError() = runBlocking {
        TestHttpServer(401, """{"error":{"message":"invalid api key"}}""").use { server ->
            try {
                AiClient().chat(
                    AiConfig(endpoint = server.endpoint, model = "demo", apiKey = "bad-key"),
                    listOf(AiChatMessage("user", "hello"))
                )
                fail("应当抛出 AiRequestException")
            } catch (e: AiRequestException) {
                assertEquals(401, e.statusCode)
                assertTrue(e.message.orEmpty().contains("API Key"))
            }
        }
    }

    @Test
    fun sendsReasoningEffortWhenRequested() = runBlocking {
        TestHttpServer(200, """{"choices":[{"message":{"content":"摘要结果"}}]}""").use { server ->
            AiClient().chat(
                AiConfig(endpoint = server.endpoint, model = "demo"),
                listOf(AiChatMessage("user", "hello")),
                reasoningEffort = AiReasoningEffort.NONE
            )
            assertTrue(server.body.contains("\"reasoning_effort\":\"none\""))
        }
    }

    /**
     * 单元测试不访问外网，用 JDK 的 ServerSocket 提供一次性的本地 Chat Completions 响应。
     */
    private class TestHttpServer(
        private val status: Int,
        private val responseBody: String
    ) : Closeable {
        private val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        private val headers = linkedMapOf<String, String>()
        @Volatile
        private var capturedHeaders: Map<String, String> = emptyMap()
        @Volatile
        var body: String = ""
            private set
        private val worker = Thread {
            runCatching {
                socket.accept().use { client ->
                    val input = BufferedInputStream(client.getInputStream())
                    val headerBytes = ByteArrayOutputStream()
                    var matched = 0
                    while (matched < 4) {
                        val value = input.read()
                        if (value < 0) break
                        headerBytes.write(value)
                        matched = when {
                            matched == 0 && value == '\r'.code -> 1
                            matched == 1 && value == '\n'.code -> 2
                            matched == 2 && value == '\r'.code -> 3
                            matched == 3 && value == '\n'.code -> 4
                            value == '\r'.code -> 1
                            else -> 0
                        }
                    }
                    val headerText = headerBytes.toString(Charsets.UTF_8.name())
                    headerText.split("\r\n").drop(1).forEach { line ->
                        val separator = line.indexOf(':')
                        if (separator > 0) {
                            headers[line.substring(0, separator).trim()] =
                                line.substring(separator + 1).trim()
                        }
                    }
                    val length = headers.entries
                        .firstOrNull { it.key.equals("Content-Length", ignoreCase = true) }
                        ?.value
                        ?.toIntOrNull()
                        ?: 0
                    val requestBytes = ByteArray(length)
                    var offset = 0
                    while (offset < length) {
                        val count = input.read(requestBytes, offset, length - offset)
                        if (count < 0) break
                        offset += count
                    }
                    body = requestBytes.copyOf(offset).toString(Charsets.UTF_8)
                    capturedHeaders = headers.toMap()
                    val bytes = responseBody.toByteArray(Charsets.UTF_8)
                    val reason = if (status == 200) "OK" else "Error"
                    val responseHead = "HTTP/1.1 $status $reason\r\n" +
                        "Content-Type: application/json; charset=utf-8\r\n" +
                        "Content-Length: ${bytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    client.getOutputStream().write(responseHead.toByteArray(Charsets.UTF_8))
                    client.getOutputStream().write(bytes)
                    client.getOutputStream().flush()
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val endpoint: String get() = "http://127.0.0.1:${socket.localPort}/v1/chat/completions"

        fun header(name: String): String? =
            capturedHeaders.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        override fun close() {
            runCatching { socket.close() }
            worker.join(2000)
        }
    }
}
