package com.moduleforge.app.web

import android.os.Looper
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.llm.ApiProtocol
import com.moduleforge.app.llm.ApiProtocols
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * `window.native.ai()` 原生执行端的端到端复验：真实 SSE → ChatClient → 60ms 合批 → `__mfAiDelta` / `__mfAiDone`。
 *
 * 重点守住两件事：
 * 1. 分片里 `content` / `reasoning_content` 为 null 或缺失时，下发给 JS 的 chunk 不含字面量 "null"；
 * 2. 原有合批、取消、错误回调行为不变。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AiHostStreamTest {

    private companion object {
        const val ID = "ai_1"
    }

    private lateinit var server: MockWebServer
    private lateinit var host: AiHost
    private val scripts = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        scripts.clear()
        host = AiHost(RuntimeEnvironment.getApplication()) {
            LlmSettings(
                baseUrl = server.url("/compatible-mode/v1").toString(),
                model = "deepseek-v4.1-flash",
                apiKey = "sk-test",
            ).also { ApiProtocols.remember(it, ApiProtocol.CHAT_ENABLE_SEARCH) }
        }
    }

    @After
    fun tearDown() {
        host.shutdown()
        server.shutdown()
    }

    private fun requestJson(): String = JSONObject().put(
        "messages",
        JSONArray().put(JSONObject().put("role", "user").put("content", "你好")),
    ).put("stream", true).toString()

    private fun enqueueSse(vararg chunks: String) {
        val body = buildString {
            chunks.forEach { append("data: ").append(it).append("\n\n") }
            append("data: [DONE]\n\n")
        }
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
        )
    }

    /** 把主线（Main）任务跑起来，直到 [condition] 成立或超时。 */
    private fun await(timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("等待流式回调超时，已收到：$scripts")
    }

    private fun idleFor(ms: Long) {
        val deadline = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    /** 从 `window.__mfAiDelta && window.__mfAiDelta("ai_1", "文本")` 里取回文本参数。 */
    private fun bridgeText(fn: String, script: String): String? {
        val prefix = "window.$fn && window.$fn(${JSONObject.quote(ID)}, "
        if (!script.startsWith(prefix) || !script.endsWith(")")) return null
        val quoted = script.substring(prefix.length, script.length - 1)
        return JSONArray("[$quoted]").getString(0)
    }

    private fun deltas(): List<String> = scripts.mapNotNull { bridgeText("__mfAiDelta", it) }

    private fun doneText(): String? =
        scripts.firstNotNullOfOrNull { bridgeText("__mfAiDone", it) }

    private fun errorText(): String? =
        scripts.firstNotNullOfOrNull { bridgeText("__mfAiError", it) }

    @Test
    fun `null content chunks never reach the page as literal null`() {
        // 思考型模型的真实形状：先来一串 content=null 的分片，正文才开始
        enqueueSse(
            """{"choices":[{"index":0,"delta":{"content":null,"reasoning_content":"先看需求，"}},"object":"chat.completion.chunk"}""",
            """{"choices":[{"index":0,"delta":{"content":null,"reasoning_content":"再组织答案。"}}],"object":"chat.completion.chunk"}""",
            """{"choices":[{"index":0,"delta":{"content":null,"reasoning_content":null}}],"object":"chat.completion.chunk"}""",
            """{"choices":[{"index":0,"delta":{"content":"答案","reasoning_content":null}}],"object":"chat.completion.chunk"}""",
            """{"choices":[{"index":0,"delta":{"content":"是 42"}}],"object":"chat.completion.chunk"}""",
            """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}],"object":"chat.completion.chunk"}""",
        )

        host.start(ID, requestJson()) { scripts.add(it) }
        await { scripts.any { bridgeText("__mfAiDone", it) != null } }

        val deltas = deltas()
        val joined = deltas.joinToString("")
        assertTrue("至少要下发一次增量", deltas.isNotEmpty())
        assertFalse("增量里出现了字面量 null：$deltas", joined.contains("null"))
        assertFalse("增量以 null 开头：$joined", joined.startsWith("null"))
        assertEquals("增量拼起来必须等于正文", "答案是 42", joined)
        assertEquals("完成回调必须等于正文", "答案是 42", doneText())
        assertEquals("不应有错误回调：$scripts", null, errorText())
        assertTrue("合批后回调次数不应超过分片数（${deltas.size}）", deltas.size <= 6)
    }

    @Test
    fun `rapid chunks are batched without losing or duplicating text`() {
        val chunks = (1..60).map { """{"choices":[{"index":0,"delta":{"content":"第${it}段"}}]}""" }
        enqueueSse(*chunks.toTypedArray())
        val expected = (1..60).joinToString("") { "第${it}段" }

        host.start(ID, requestJson()) { scripts.add(it) }
        await { scripts.any { bridgeText("__mfAiDone", it) != null } }

        val deltas = deltas()
        assertEquals("合批不能丢字或重字", expected, deltas.joinToString(""))
        assertEquals("完成回调必须等于全文", expected, doneText())
        assertTrue("合批后回调次数应少于分片数，实际 ${deltas.size}", deltas.size < chunks.size)
        assertEquals(1, scripts.count { it.contains("__mfAiDone") })
    }

    @Test
    fun `cancel stops the request and reports neither done nor error`() {
        val body = buildString {
            repeat(200) { append("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"x\"}}]}\n\n") }
            append("data: [DONE]\n\n")
        }
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody(body)
                .throttleBody(64, 50, TimeUnit.MILLISECONDS)
        )

        host.start(ID, requestJson()) { scripts.add(it) }
        // 请求正在进行（响应体被限速、还没读完）时取消
        idleFor(300)
        // 基线必须在取消之前取：取消后再取会把「取消瞬间已排队未执行」的增量放过去
        val beforeCancel = deltas().size
        assertTrue("取消前应已收到增量，否则用例没有意义：$beforeCancel", beforeCancel > 0)
        host.cancel(ID)
        // 给取消副作用（关连接抛 Socket closed、已排队的合批）留出冒出来的机会
        idleFor(1_500)

        assertEquals("取消后不应有完成回调", null, doneText())
        // D-01：用户主动取消不是错误，不能把 Socket closed 当成失败派发给页面
        assertEquals("取消不应派发错误回调", null, errorText())
        assertEquals("取消后不得再下发增量", beforeCancel, deltas().size)
    }

    @Test
    fun `deltas already posted before cancel never reach the page after idle`() {
        // 限速流：取消前已经有若干合批增量 post 进主线程队列，但都还没执行
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody(
                    buildString {
                        repeat(200) { append("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"x\"}}]}\n\n") }
                        append("data: [DONE]\n\n")
                    },
                )
                .throttleBody(64, 50, TimeUnit.MILLISECONDS),
        )

        host.start(ID, requestJson()) { scripts.add(it) }
        // 先跑起主线程，确认流已经开始下发（不然后面的取消可能早于第一条增量）
        await { deltas().isNotEmpty() }
        val beforePause = deltas().size

        // 暂停主 Looper：不 idle，增量只会 post 进队列而不会执行
        Thread.sleep(400)

        host.cancel(ID)
        // 恢复主 Looper：队列里取消前已 post 的增量必须被投递前复核拦住
        idleFor(1_000)

        assertEquals(
            "取消前已 post 但未执行的增量不得在取消后落到页面",
            beforePause,
            deltas().size,
        )
        assertEquals("取消后不应有完成回调", null, doneText())
        assertEquals("取消后不应有错误回调", null, errorText())
    }

    @Test
    fun `late delta after cancel never reaches the page`() {
        // 只有一个分片、限速让它在取消之后才被读到：取消门控必须拦住这条晚到增量
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"晚到\"}}]}\n\ndata: [DONE]\n\n")
                .throttleBody(8, 400, TimeUnit.MILLISECONDS)
        )

        host.start(ID, requestJson()) { scripts.add(it) }
        // 还没读到任何内容就取消
        host.cancel(ID)
        idleFor(1_500)

        assertTrue("取消后不应下发任何增量：$scripts", deltas().isEmpty())
        assertEquals("取消后不应有完成回调", null, doneText())
        assertEquals("取消后不应有错误回调", null, errorText())
    }

    @Test
    fun `http error still reports through mfAiError`() {
        server.enqueue(
            MockResponse().setResponseCode(500).setBody("""{"error":{"message":"boom"}}""")
        )

        host.start(ID, requestJson()) { scripts.add(it) }
        await { scripts.any { bridgeText("__mfAiError", it) != null } }

        val message = errorText().orEmpty()
        assertTrue("错误信息应带状态码：$message", message.contains("HTTP 500"))
        assertEquals("出错时不应有完成回调", null, doneText())
        assertTrue("出错时不应下发增量", deltas().isEmpty())
    }
}
