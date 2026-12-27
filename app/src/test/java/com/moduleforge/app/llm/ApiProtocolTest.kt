package com.moduleforge.app.llm

import com.moduleforge.app.data.LlmSettings
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 联网搜索的协议协商：Responses + web_search → Chat Completions + enable_search → 普通请求，
 * 选择结果按 endpoint|model 缓存。
 */
class ApiProtocolTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        ApiProtocols.reset()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun settings(model: String = "kimi-k3.1-pro", path: String = "/v1") = LlmSettings(
        baseUrl = server.url(path).toString(),
        model = model,
        apiKey = "sk-test",
    )

    private fun messages(): JSONArray = JSONArray().put(
        JSONObject().put("role", "user").put("content", "杭州今天天气")
    )

    private fun responsesBody(text: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(
            JSONObject().apply {
                put("object", "response")
                put("output_text", text)
                put(
                    "output",
                    JSONArray().put(
                        JSONObject().apply {
                            put("type", "message")
                            put(
                                "content",
                                JSONArray().put(
                                    JSONObject().put("type", "output_text").put("text", text)
                                ),
                            )
                        }
                    ),
                )
            }.toString()
        )

    private fun sse(vararg parts: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(buildString {
            parts.forEach { append("data: ").append(it).append("\n\n") }
            append("data: [DONE]\n\n")
        })

    private fun chunk(content: String): String = JSONObject().put(
        "choices",
        JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject().put("content", content))),
    ).toString()

    private fun rejected(message: String): MockResponse =
        MockResponse().setResponseCode(400).setBody("""{"error":{"message":"$message"}}""")

    // ------------------------------------------------------------ Responses

    @Test
    fun `chat client prefers responses with web_search tool`() = runBlocking {
        server.enqueue(responsesBody("晴，12 度"))

        val text = ChatClient().complete(settings(), messages())

        assertEquals("晴，12 度", text)
        val request = server.takeRequest()
        assertEquals("/v1/responses", request.path)
        val body = JSONObject(request.body.readUtf8())
        assertEquals("web_search", body.getJSONArray("tools").getJSONObject(0).getString("type"))
        assertFalse(body.has("enable_search"))
        assertFalse(body.has("messages"))
        val input = body.getJSONArray("input")
        assertEquals("user", input.getJSONObject(0).getString("role"))
        assertEquals(
            "input_text",
            input.getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("type"),
        )
        assertEquals(ApiProtocol.RESPONSES_WEB_SEARCH, ApiProtocols.initial(settings()))
    }

    @Test
    fun `responses output array is parsed when output_text is missing`() {
        val body = JSONObject().apply {
            put(
                "output",
                JSONArray().put(
                    JSONObject().apply {
                        put("type", "message")
                        put(
                            "content",
                            JSONArray().put(JSONObject().put("type", "output_text").put("text", "第一段"))
                                .put(JSONObject().put("type", "output_text").put("text", "第二段")),
                        )
                    }
                ),
            )
        }.toString()
        assertEquals("第一段第二段", ApiProtocols.responsesText(body))
    }

    // ------------------------------------------------------------ 回退链

    @Test
    fun `falls back to chat enable_search when responses is rejected`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not found"}"""))
        server.enqueue(sse(chunk("晴")))

        val text = ChatClient().complete(settings("glm-5.2"), messages())

        assertEquals("晴", text)
        val first = server.takeRequest()
        assertEquals("/v1/responses", first.path)
        val second = server.takeRequest()
        assertEquals("/v1/chat/completions", second.path)
        val body = JSONObject(second.body.readUtf8())
        assertTrue(body.getBoolean("enable_search"))
        assertEquals("max", body.getJSONObject("search_options").getString("search_strategy"))
        assertEquals(ApiProtocol.CHAT_ENABLE_SEARCH, ApiProtocols.initial(settings("glm-5.2")))
    }

    @Test
    fun `falls back to plain chat when enable_search is rejected`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not found"}"""))
        server.enqueue(rejected("Unsupported parameter: enable_search"))
        server.enqueue(sse(chunk("晴")))

        val text = ChatClient().complete(settings("kimi-k2.6"), messages())

        assertEquals("晴", text)
        server.takeRequest()
        server.takeRequest()
        val plain = JSONObject(server.takeRequest().body.readUtf8())
        assertFalse(plain.has("enable_search"))
        assertFalse(plain.has("search_options"))
        assertEquals(ApiProtocol.CHAT_PLAIN, ApiProtocols.initial(settings("kimi-k2.6")))
    }

    @Test
    fun `protocol choice is cached per endpoint and model`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not found"}"""))
        server.enqueue(sse(chunk("晴")))
        ChatClient().complete(settings("kimi-k3.1-pro"), messages())
        server.takeRequest()
        server.takeRequest()

        // 第二次直接走缓存的 Chat Completions，不再请求 /responses
        server.enqueue(sse(chunk("再")))
        assertEquals("再", ChatClient().complete(settings("kimi-k3.1-pro"), messages()))
        assertEquals("/v1/chat/completions", server.takeRequest().path)

        assertNull(ApiProtocols.initial(settings("another-model")).let {
            if (it == ApiProtocol.RESPONSES_WEB_SEARCH) null else it
        })
    }

    @Test
    fun `generation reports the real rejection reason when search is unavailable`() = runBlocking {
        server.enqueue(rejected("unknown field: tools"))
        server.enqueue(rejected("Unsupported parameter: enable_search"))
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                buildString {
                    append("data: ")
                    append(
                        JSONObject().put(
                            "choices",
                            JSONArray().put(
                                JSONObject().put("index", 0)
                                    .put("delta", JSONObject().put("content", moduleJson))
                            ),
                        ).toString()
                    )
                    append("\n\n")
                    append("data: ")
                    append(
                        JSONObject().put(
                            "choices",
                            JSONArray().put(
                                JSONObject().put("index", 0)
                                    .put("delta", JSONObject())
                                    .put("finish_reason", "stop")
                            ),
                        ).toString()
                    )
                    append("\n\ndata: [DONE]\n\n")
                }
            )
        )

        val result = ModuleGenerator().generateStream(settings("kimi-k2.6"), "做一个天气卡") {}

        assertEquals("番茄钟", result.name)
        val notice = result.searchNotice.orEmpty()
        assertTrue(notice.contains("HTTP 400"))
        assertTrue(notice.contains("enable_search"))
    }

    @Test
    fun `generation uses responses first and keeps body free of vendor search fields`() = runBlocking {
        server.enqueue(responsesBody(moduleJson))

        val result = ModuleGenerator().generateStream(settings("deepseek-v4.1-flash"), "做一个天气卡") {}

        assertEquals("番茄钟", result.name)
        assertNull(result.searchNotice)
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals(setOf("model", "input", "tools", "stream"), body.keys().asSequence().toSet())
        assertEquals("web_search", body.getJSONArray("tools").getJSONObject(0).getString("type"))
    }


    // ------------------------------------------------------------ 流式与超时

    @Test
    fun `parses responses sse deltas incrementally`() = runBlocking {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                buildString {
                    append("data: ").append(JSONObject().put("type", "response.created").toString()).append("\n\n")
                    append("data: ").append(
                        JSONObject().put("type", "response.output_text.delta").put("delta", "晴，").toString()
                    ).append("\n\n")
                    append("data: ").append(
                        JSONObject().put("type", "response.output_text.delta").put("delta", "12 度").toString()
                    ).append("\n\n")
                    append("data: ").append(JSONObject().put("type", "response.completed").toString()).append("\n\n")
                }
            )
        )
        val pieces = mutableListOf<String>()

        val text = ChatClient().complete(settings(), messages()) { pieces += it }

        assertEquals("晴，12 度", text)
        assertEquals(listOf("晴，", "12 度"), pieces)
    }

    @Test
    fun `404 falls back immediately`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not found"}"""))
        server.enqueue(sse(chunk("晴")))
        val started = System.nanoTime()

        ChatClient().complete(settings("glm-5.2"), messages())

        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("404 回退耗时 ${elapsedMs}ms", elapsedMs < 2_000)
    }

    @Test
    fun `slow responses times out quickly and falls back without caching the timeout`() = runBlocking {
        // /responses 卡住 3 秒不返回：1 秒读空闲就应放弃，改走 Chat Completions
        val chatBody = "data: " + JSONObject().put(
            "choices",
            JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject().put("content", "晴"))),
        ).toString() + "\n\ndata: [DONE]\n\n"
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return if (path.endsWith("/responses")) {
                    Thread.sleep(3_000)
                    MockResponse().setResponseCode(504).setBody("{}")
                } else {
                    MockResponse().setHeader("Content-Type", "text/event-stream").setBody(chatBody)
                }
            }
        }
        val started = System.nanoTime()

        val text = ChatClient(responsesReadSeconds = 1).complete(settings("deepseek-v4.1-flash"), messages())

        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertEquals("晴", text)
        assertTrue("超时回退耗时 ${elapsedMs}ms", elapsedMs < 2_500)
        assertEquals(ApiProtocol.CHAT_ENABLE_SEARCH, ApiProtocols.initial(settings("deepseek-v4.1-flash")))
    }

    private val moduleJson = JSONObject().apply {
        put("name", "番茄钟")
        put("description", "专注计时")
        put("emoji", "🍅")
        put(
            "html",
            "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>番茄钟</title></head>" +
                "<body><h1>25:00</h1><script>console.log(1)</script></body></html>",
        )
        put("usesAI", false)
    }.toString()
}
