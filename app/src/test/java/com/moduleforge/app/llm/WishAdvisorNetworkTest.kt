package com.moduleforge.app.llm

import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.data.WishEntry
import com.moduleforge.app.data.WishOutcome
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
import java.time.LocalDateTime
import java.time.ZoneId

class WishAdvisorNetworkTest {

    private lateinit var server: MockWebServer

    private val now = LocalDateTime.of(2026, 12, 17, 14, 32)
    private val context = WishContext.from(now)

    private val history = listOf(
        WishEntry("a", "做一个喝水提醒", epoch(now.minusDays(1)), WishOutcome.SUCCESS),
        WishEntry("b", "做一个喝水提醒", epoch(now.minusDays(2)), WishOutcome.SUCCESS),
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun epoch(value: LocalDateTime): Long =
        value.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun settings() = LlmSettings(
        baseUrl = server.url("/compatible-mode/v1").toString(),
        model = "qwen-plus",
        apiKey = "sk-test-key",
    )

    private fun completion(content: String) = JSONObject().apply {
        put("model", "qwen-plus")
        put(
            "choices",
            JSONArray().put(
                JSONObject().apply {
                    put("index", 0)
                    put(
                        "message",
                        JSONObject().apply {
                            put("role", "assistant")
                            put("content", content)
                        }
                    )
                    put("finish_reason", "stop")
                }
            )
        )
    }.toString()

    private fun enqueue(content: String) {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(completion(content))
        )
    }

    @Test
    fun `sends time weekday season and history in a separate request`() = runBlocking {
        enqueue("""{"suggestions":["想记录今天喝了几次水","想让自己下午更提神"]}""")

        val result = WishAdvisor().recommend(settings(), history, context)

        assertTrue(result.fromAi)
        assertEquals(2, result.suggestions.size)

        val request = server.takeRequest()
        assertEquals("/compatible-mode/v1/chat/completions", request.path)
        assertEquals("Bearer sk-test-key", request.getHeader("Authorization"))

        val body = JSONObject(request.body.readUtf8())
        assertEquals("qwen-plus", body.getString("model"))
        assertFalse(body.getBoolean("stream"))
        assertEquals("json_object", body.getJSONObject("response_format").getString("type"))

        val messages = body.getJSONArray("messages")
        val prompt = (0 until messages.length())
            .joinToString("\n") { messages.getJSONObject(it).getString("content") }
        assertTrue(prompt.contains("2026-12-17 14:32"))
        assertTrue(prompt.contains("星期四"))
        assertTrue(prompt.contains("工作日"))
        assertTrue(prompt.contains("冬季"))
        assertTrue(prompt.contains("做一个喝水提醒"))
        // 提示词明确要求第一人称需要短句并禁止产物词
        assertTrue(prompt.contains("第一人称"))
        assertTrue(prompt.contains("禁止出现"))
        assertTrue(prompt.contains("「魔方」"))
        assertEquals("想记录今天喝了几次水", result.suggestions[0])
    }

    @Test
    fun `uses local templates when the model request fails`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("server error"))

        val result = WishAdvisor().recommend(settings(), history, context)

        assertFalse(result.fromAi)
        assertEquals(LocalWishTemplates.forContext(context), result.suggestions)
        assertTrue(result.notice.orEmpty().contains("本地建议"))
    }

    @Test
    fun `does not call the model without history`() = runBlocking {
        val result = WishAdvisor().recommend(settings(), emptyList(), context)

        assertFalse(result.fromAi)
        assertEquals(LocalWishTemplates.forContext(context), result.suggestions)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `retries without response_format when the server rejects it`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"message":"Unsupported parameter: response_format"}}""")
        )
        enqueue("""{"suggestions":["想安排周四下午要做的几件事"]}""")

        val result = WishAdvisor().recommend(settings(), history, context)

        assertTrue(result.fromAi)
        assertEquals(2, server.requestCount)
        server.takeRequest()
        assertFalse(JSONObject(server.takeRequest().body.readUtf8()).has("response_format"))
    }
}
