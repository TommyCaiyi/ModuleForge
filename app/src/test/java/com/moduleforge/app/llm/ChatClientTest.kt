package com.moduleforge.app.llm

import com.moduleforge.app.data.LlmSettings
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test


class ChatClientTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun settings() = LlmSettings(
        baseUrl = server.url("/compatible-mode/v1").toString(),
        model = "deepseek-v4.1-flash",
        apiKey = "sk-test",
    ).also { ApiProtocols.remember(it, ApiProtocol.CHAT_ENABLE_SEARCH) }

    private fun messages(): JSONArray = JSONArray().put(
        JSONObject().put("role", "user").put("content", "你好")
    )

    private fun sse(vararg chunks: String): String = buildString {
        chunks.forEach { chunk ->
            append("data: ").append(chunk).append("\n\n")
        }
        append("data: [DONE]\n\n")
    }

    private fun chunk(content: String, searchInfo: Boolean = false): String {
        val delta = JSONObject().put("content", content)
        if (searchInfo) {
            delta.put("search_info", JSONObject().put("search_results", JSONArray().put("https://example.com")))
        }
        return JSONObject().put(
            "choices", JSONArray().put(JSONObject().put("index", 0).put("delta", delta))
        ).toString()
    }

    @Test
    fun `plain json response ignores search_info`() = runBlocking {
        val message = JSONObject()
            .put("role", "assistant")
            .put("content", "答案")
            .put("search_info", JSONObject().put("search_results", JSONArray().put("https://x")))
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody(JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message))).toString())
        )

        assertEquals("答案", ChatClient().complete(settings(), messages()))
    }

    @Test
    fun `image request reports multimodal unsupported clearly`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"The model does not support image input."}}""")
        )
        val messages = JSONArray().put(
            JSONObject().put("role", "user").put(
                "content",
                JSONArray()
                    .put(JSONObject().put("type", "text").put("text", "图里是什么"))
                    .put(
                        JSONObject().put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/png;base64,QUJD"))
                    ),
            )
        )

        try {
            ChatClient().complete(settings(), messages)
            throw AssertionError("应当抛出 ChatException")
        } catch (e: ChatException) {
            val message = e.message.orEmpty()
            assertTrue(message.contains("不支持图片输入"))
            assertTrue(message.contains("qwen-vl-plus"))
            assertFalse(message.contains("HTTP 400"))
        }
    }
}
