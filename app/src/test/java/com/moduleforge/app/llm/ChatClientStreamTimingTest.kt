package com.moduleforge.app.llm

import com.moduleforge.app.data.LlmSettings
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit


/**
 * ChatClient 必须是真正的逐行流式：每个 SSE 事件到达就回调，而不是整包读完再一次性回调。
 *
 * 用 MockWebServer 边写边 sleep 的方式构造「慢速流」，记录每次回调的时间戳：
 * 首字必须明显早于整段结束；如果退化成 `body.string()`，所有回调都会挤在最后。
 */
class ChatClientStreamTimingTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun settings() = LlmSettings(
        baseUrl = server.url("/compatible-mode/v1").toString(),
        model = "deepseek-v4.1-flash",
        apiKey = "sk-test",
    ).also { ApiProtocols.remember(it, ApiProtocol.CHAT_ENABLE_SEARCH) }

    private fun messages(): JSONArray =
        JSONArray().put(JSONObject().put("role", "user").put("content", "你好"))

    private fun chunk(piece: String): String = JSONObject().put(
        "choices",
        JSONArray().put(
            JSONObject().put("index", 0).put("delta", JSONObject().put("content", piece))
        ),
    ).toString()

    /**
     * 用 MockWebServer 的限速把响应体拉长：如果实现仍然 `body.string()` 整包读取，
     * 所有增量回调都会挤在最后；逐行读取时首字应该几乎立刻到达。
     */
    private fun throttledSse(pieces: List<String>, bytesPerPeriod: Long, periodMillis: Long): MockResponse {
        val body = buildString {
            pieces.forEach { piece ->
                append("data: ").append(chunk(piece)).append("\n\n")
            }
            append("data: [DONE]\n\n")
        }
        return MockResponse()
            .setHeader("Content-Type", "text/event-stream")
            .setBody(body)
            .throttleBody(bytesPerPeriod, periodMillis, TimeUnit.MILLISECONDS)
    }

    @Test
    fun `first delta arrives long before the stream finishes`() = runBlocking {
        val pieces = (1..20).map { "第${it}段" }
        // 每 ~100 字节放行一次、间隔 100ms：整段约 2 秒才读完，首字应在第一个周期到达
        val oneEvent = (chunk("第1段").length + 8).toLong()
        server.enqueue(throttledSse(pieces, bytesPerPeriod = oneEvent, periodMillis = 100))
        val stamps = mutableListOf<Long>()
        val start = System.nanoTime()

        val text = ChatClient().complete(settings(), messages()) {
            stamps.add((System.nanoTime() - start) / 1_000_000)
        }

        assertEquals(pieces.joinToString(""), text)
        assertEquals("每个事件都要单独回调", pieces.size, stamps.size)
        val first = stamps.first()
        val last = stamps.last()
        assertTrue("首字应早于整段结束很多，实际 ${first}ms", first < 800)
        assertTrue("末字应明显晚于首字，实际 首=${first}ms 末=${last}ms", last - first >= 800)
    }

    /**
     * 回归：服务端发完 `[DONE]` 但不关连接（部分代理/自建网关如此）时，
     * 必须立刻结束，而不是一直等到 120s 读超时。
     *
     * 构造：[DONE] 之后还挂着 60KB 填充 + 限速（约 6 秒才读完）。命中 [DONE] 的实现应 < 1.5s 返回。
     */
    @Test
    fun `done event ends the stream without waiting for eof`() = runBlocking {
        val body = "data: " + chunk("完成") + "\n\ndata: [DONE]\n\n" + "x".repeat(60_000)
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(body)
                .throttleBody(10_000, 1, TimeUnit.SECONDS)
        )

        val start = System.nanoTime()
        val text = ChatClient().complete(settings(), messages())
        val elapsed = (System.nanoTime() - start) / 1_000_000

        assertEquals("完成", text)
        assertTrue("[DONE] 之后必须立刻结束，实际耗时 ${elapsed}ms", elapsed < 1_500)
    }

    @Test
    fun `plain json response is still supported`() = runBlocking {
        val message = JSONObject().put("role", "assistant").put("content", "答案")
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(
                    JSONObject()
                        .put("choices", JSONArray().put(JSONObject().put("message", message)))
                        .toString()
                )
        )

        val pieces = mutableListOf<String>()
        val text = ChatClient().complete(settings(), messages()) { pieces.add(it) }

        assertEquals("答案", text)
        assertEquals(listOf("答案"), pieces)
    }

    @Test
    fun `sse without content type is still detected by first line`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/octet-stream")
                .setBody("data: " + chunk("流") + "\n\ndata: [DONE]\n\n")
        )

        assertEquals("流", ChatClient().complete(settings(), messages()))
    }

    @Test
    fun `http error carries status and snippet`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))

        try {
            ChatClient().complete(settings(), messages())
            throw AssertionError("应当抛出 ChatException")
        } catch (e: ChatException) {
            assertTrue(e.message.orEmpty().contains("HTTP 500"))
            assertTrue(e.message.orEmpty().contains("boom"))
        }
    }

    @Test
    fun `empty body reports a clear error`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody("")
        )

        try {
            ChatClient().complete(settings(), messages())
            throw AssertionError("应当抛出 ChatException")
        } catch (e: ChatException) {
            assertTrue(e.message.orEmpty().contains("为空"))
        }
    }
}
