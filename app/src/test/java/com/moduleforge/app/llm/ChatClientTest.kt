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
        model = "qwen-plus",
        apiKey = "sk-test",
    )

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
    fun `streams with web search enabled and ignores search metadata`() = runBlocking {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody(sse(chunk("你"), chunk("好", searchInfo = true)))
        )
        val deltas = StringBuilder()

        val text = ChatClient().complete(settings(), messages()) { deltas.append(it) }

        assertEquals("你好", text)
        assertEquals("你好", deltas.toString())
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertTrue(body.getBoolean("enable_search"))
        assertTrue(body.getJSONObject("search_options").getBoolean("forced_search"))
        assertTrue(body.getBoolean("stream"))
    }

    @Test
    fun `downgrades forced search before dropping enable_search`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"unknown parameter: search_options"}}""")
        )
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody(sse(chunk("正常")))
        )

        val text = ChatClient().complete(settings(), messages())

        assertEquals("正常", text)
        val first = JSONObject(server.takeRequest().body.readUtf8())
        val second = JSONObject(server.takeRequest().body.readUtf8())
        assertTrue(first.getBoolean("enable_search"))
        assertTrue(first.has("search_options"))
        assertTrue(second.getBoolean("enable_search"))
        assertFalse(second.has("search_options"))
    }

    @Test
    fun `drops enable_search after both search levels are rejected`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"unknown parameter: search_options"}}""")
        )
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"unknown parameter: enable_search"}}""")
        )
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody(sse(chunk("正常")))
        )

        val text = ChatClient().complete(settings(), messages())

        assertEquals("正常", text)
        server.takeRequest()
        server.takeRequest()
        val third = JSONObject(server.takeRequest().body.readUtf8())
        assertFalse(third.has("enable_search"))
        assertFalse(third.has("search_options"))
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
