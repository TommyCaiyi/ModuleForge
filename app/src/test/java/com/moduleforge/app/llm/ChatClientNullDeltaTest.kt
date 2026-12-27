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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config


/**
 * 复现并守住「返回文本开头出现大量 null」的缺陷。
 *
 * 必须在 Robolectric 下跑：设备上的 `org.json`（Android 实现）对 `"content": null`
 * 调 `optString("content")` 返回字面量 `"null"`，而 JVM 版 org.json 返回空串，
 * 所以纯 JVM 单测看不见这个缺陷。这里的 SSE 分片按 DashScope / OpenAI 兼容接口的真实形状手写。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ChatClientNullDeltaTest {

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

    /** 原样拼 SSE：每个分片一行 data，中间空行分事件，末尾 [DONE]。 */
    private fun enqueueSse(vararg chunks: String) {
        val body = buildString {
            chunks.forEach { append("data: ").append(it).append("\n\n") }
            append("data: [DONE]\n\n")
        }
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
        )
    }

    private class Stream(val text: String, val deltas: String)

    private fun stream(): Stream {
        val deltas = StringBuilder()
        val text = runBlocking { ChatClient().complete(settings(), messages()) { deltas.append(it) } }
        return Stream(text, deltas.toString())
    }

    @Test
    fun `null content with reasoning_content never leaks literal null`() {
        // 真实思考型模型的典型前几片：content 显式为 null，正文还没开始
        enqueueSse(
            """{"choices":[{"index":0,"delta":{"content":null,"reasoning_content":"先看需求，"}}],"object":"chat.completion.chunk"}""",
            """{"choices":[{"index":0,"delta":{"content":null,"reasoning_content":"再组织答案。"}}],"object":"chat.completion.chunk"}""",
            """{"choices":[{"index":0,"delta":{"content":"答案","reasoning_content":null}}],"object":"chat.completion.chunk"}""",
            """{"choices":[{"index":0,"delta":{"content":"是 42"}}],"object":"chat.completion.chunk"}""",
            """{"choices":[{"index":0,"delta":{"content":null,"reasoning_content":null}}],"object":"chat.completion.chunk"}""",
            """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}],"object":"chat.completion.chunk"}""",
        )

        val result = stream()

        assertFalse("流式增量里出现了字面量 null：${result.deltas}", result.deltas.contains("null"))
        assertFalse("最终文本以 null 开头：${result.text}", result.text.startsWith("null"))
        assertEquals("答案是 42", result.text)
        assertEquals("增量拼起来应当完整等于正文", "答案是 42", result.deltas)
    }

    @Test
    fun `null content falls back to reasoning without literal null`() {
        // 只有 reasoning_content：content 显式 null 与缺失两种写法都要算空
        enqueueSse(
            """{"choices":[{"index":0,"delta":{"content":null,"reasoning_content":"只有思考"}}]}""",
            """{"choices":[{"index":0,"delta":{"reasoning_content":"，没有正文"}}]}""",
            """{"choices":[{"index":0,"delta":{"content":null,"reasoning_content":null},"finish_reason":"stop"}]}""",
        )

        val result = stream()

        assertFalse("流式增量里出现了字面量 null：${result.deltas}", result.deltas.contains("null"))
        assertEquals("只有思考，没有正文", result.text)
        assertTrue("回退到思考内容时也要照常回调一次全量", result.deltas.isNotEmpty())
    }

    @Test
    fun `content only stream keeps text unchanged`() {
        enqueueSse(
            """{"choices":[{"index":0,"delta":{"content":"你好"}}]}""",
            """{"choices":[{"index":0,"delta":{"content":"，世界"},"finish_reason":"stop"}]}""",
        )

        val result = stream()

        assertEquals("你好，世界", result.text)
        assertEquals("你好，世界", result.deltas)
    }

    @Test
    fun `all null chunks are treated as empty response`() {
        // 两者都为 null 的空分片不应当被累加成 "null"，结束判定仍是「返回为空」
        enqueueSse(
            """{"choices":[{"index":0,"delta":{"content":null,"reasoning_content":null}}]}""",
            """{"choices":[{"index":0,"delta":{"content":null}}]}""",
            """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""",
        )

        try {
            stream()
            throw AssertionError("应当抛出 ChatException")
        } catch (e: ChatException) {
            assertTrue(e.message.orEmpty().contains("返回为空"))
        }
    }

    @Test
    fun `plain json null content falls back to reasoning without literal null`() {
        val message = JSONObject()
            .put("role", "assistant")
            .put("content", JSONObject.NULL)
            .put("reasoning_content", "完整思考")
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody(JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message))).toString())
        )

        val result = stream()

        assertEquals("完整思考", result.text)
        assertEquals("完整思考", result.deltas)
    }
}
