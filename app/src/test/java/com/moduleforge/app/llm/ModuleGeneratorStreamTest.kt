package com.moduleforge.app.llm

import com.moduleforge.app.data.LlmSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.util.concurrent.TimeUnit


class ModuleGeneratorStreamTest {

    private lateinit var server: MockWebServer

    private val moduleJson = """
        {"name":"番茄钟","description":"25 分钟专注计时",
         "html":"<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>番茄钟</title></head><body><h1>番茄钟</h1><p>专注计时工具，支持暂停与重置</p><script>console.log(1)</script></body></html>"}
    """.trimIndent()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun settings(
        model: String = "deepseek-v4.1-flash",
        pathPrefix: String = "/compatible-mode/v1",
    ) = LlmSettings(
        baseUrl = server.url(pathPrefix).toString(),
        model = model,
        apiKey = "sk-test-key",
    ).also { ApiProtocols.remember(it, ApiProtocol.CHAT_ENABLE_SEARCH) }

    private fun deltaEvent(
        content: String? = null,
        reasoning: String? = null,
        finishReason: String? = null,
    ): String {
        val delta = JSONObject()
        if (content != null) delta.put("content", content)
        if (reasoning != null) delta.put("reasoning_content", reasoning)
        val choice = JSONObject().apply {
            put("index", 0)
            put("delta", delta)
            put("finish_reason", finishReason ?: JSONObject.NULL)
        }
        return JSONObject().apply {
            put("model", "deepseek-v4.1-flash")
            put("choices", JSONArray().put(choice))
        }.toString()
    }

    private fun sse(vararg events: String): String = buildString {
        events.forEach { event ->
            append("data: ").append(event).append("\n\n")
        }
        append("data: [DONE]\n\n")
    }

    private fun enqueueSse(body: String) {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(body)
        )
    }

    private fun nextBody(): JSONObject = JSONObject(server.takeRequest().body.readUtf8())

    @Test
    fun `fusion prompt asks for an overall description in the same request`() = runBlocking {
        enqueueSse(sse(deltaEvent(content = moduleJson), deltaEvent(finishReason = "stop")))

        ModuleGenerator().generateStream(settings(), "加统计", fusionDescription = true) { }

        val body = JSONObject(server.takeRequest().body.readUtf8())
        val system = body.getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue("融合提示词应要求概括整体能力", system.contains("整体能力"))
        assertTrue(system.contains("原有能力"))
    }

    @Test
    fun `plain prompt does not ask for an overall description`() = runBlocking {
        enqueueSse(sse(deltaEvent(content = moduleJson), deltaEvent(finishReason = "stop")))

        ModuleGenerator().generateStream(settings(), "做一个番茄钟") { }

        val body = JSONObject(server.takeRequest().body.readUtf8())
        val system = body.getJSONArray("messages").getJSONObject(0).getString("content")
        assertFalse(system.contains("整体能力"))
    }

    @Test
    fun `stage label stays thinking until the first content delta`() {
        assertEquals("思考中", GenerationProgress(reasoningChars = 120, reasoningTail = "想想").stageLabel)
        assertEquals("生成中", GenerationProgress(contentChars = 1, contentTail = "{").stageLabel)
        assertEquals("生成中", GenerationProgress(contentChars = 900, reasoningChars = 300).stageLabel)
    }

    @Test
    fun `chat stream switches stage once from thinking to generating`() = runBlocking {
        val half = moduleJson.length / 2
        val events = arrayOf(
            deltaEvent(reasoning = "先规划页面结构…"),
            deltaEvent(reasoning = "再写样式与脚本。"),
            deltaEvent(content = moduleJson.take(half)),
            deltaEvent(content = moduleJson.drop(half)),
            deltaEvent(finishReason = "stop"),
        )
        enqueueSse(sse(*events))

        val stages = ArrayList<String>()
        ModuleGenerator().generateStream(settings(), "做一个番茄钟") { stages.add(it.stageLabel) }

        assertTrue("应当有进度回调", stages.isNotEmpty())
        assertEquals("思考中", stages.first())
        assertEquals(listOf("思考中", "生成中"), stages.distinct())
        assertEquals("只切换一次", 1, stages.zipWithNext().count { (a, b) -> a != b })
    }

    @Test
    fun `streams deltas and reports live progress`() = runBlocking {
        val contentChunks = moduleJson.chunked(140)
        val events = buildList {
            add(deltaEvent(reasoning = "先规划页面结构…"))
            add(deltaEvent(reasoning = "再写样式与脚本。"))
            contentChunks.forEach { add(deltaEvent(content = it)) }
            add(deltaEvent(finishReason = "stop"))
        }
        enqueueSse(sse(*events.toTypedArray()))

        val progress = ArrayList<GenerationProgress>()
        val result = ModuleGenerator().generateStream(settings(), "做一个番茄钟") { progress.add(it) }

        val requestBody = nextBody()
        assertTrue(requestBody.getBoolean("stream"))

        assertEquals("番茄钟", result.name)
        assertTrue(result.html.contains("<h1>番茄钟</h1>"))

        assertTrue("应当有进度回调", progress.isNotEmpty())
        assertTrue("应当统计思考字数", progress.any { it.reasoningChars > 0 })
        assertTrue(
            "正文进度应递增",
            progress.zipWithNext().all { (a, b) -> b.contentChars >= a.contentChars },
        )
        assertEquals(moduleJson.length, progress.last().contentChars)
        assertTrue(progress.last().contentTail.isNotBlank())
    }

    @Test
    fun `supports multiline data events and keepalive comments`() = runBlocking {
        val json = deltaEvent(content = moduleJson)
        // 把一个 event 拆成多行 data，并在中间插入 keep-alive 注释
        val splitAt = json.indexOf("\"choices\"")
        val body = buildString {
            append(": keep-alive\n\n")
            append("data: ").append(json.substring(0, splitAt)).append("\n")
            append("data: ").append(json.substring(splitAt)).append("\n\n")
            append(": keep-alive\n\n")
            append("data: ").append(deltaEvent(finishReason = "stop")).append("\n\n")
            append("data: [DONE]\n\n")
        }
        enqueueSse(body)

        val result = ModuleGenerator().generateStream(settings(), "做一个番茄钟") {}

        assertEquals("番茄钟", result.name)
    }

    @Test
    fun `truncated stream reports explicit length error`() = runBlocking {
        val partial = moduleJson.substring(0, moduleJson.length / 2)
        enqueueSse(
            sse(
                deltaEvent(content = partial),
                deltaEvent(finishReason = "length"),
            )
        )

        try {
            ModuleGenerator().generateStream(settings(), "做一个番茄钟") {}
            throw AssertionError("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            val message = e.message.orEmpty()
            assertTrue(message.contains("服务端输出上限"))
            assertTrue(message.contains("length"))
            assertTrue(message.contains("思考"))
            assertTrue(message.contains("正文"))
            assertTrue(message.contains("本次已尝试"))
        }
    }

    @Test
    fun `empty stream retries with a prompt nudge and never sends thinking params`() = runBlocking {
        enqueueSse("data: [DONE]\n\n")
        enqueueSse(
            sse(
                deltaEvent(content = moduleJson),
                deltaEvent(finishReason = "stop"),
            )
        )

        val result = ModuleGenerator().generateStream(
            settings(model = "deepseek-v4.1-flash", pathPrefix = "/dashscope/compatible-mode/v1"),
            "做一个番茄钟",
        ) {}

        val first = nextBody()
        val second = nextBody()
        assertFalse(first.has("enable_thinking"))
        assertFalse(first.has("thinking"))
        assertFalse(first.has("max_tokens"))
        assertFalse(second.has("enable_thinking"))
        assertTrue(second.getBoolean("stream"))
        val messages = second.getJSONArray("messages")
        val last = messages.getJSONObject(messages.length() - 1)
        assertTrue(last.getString("content").contains("不要输出解释"))
        assertEquals("番茄钟", result.name)
    }

    @Test
    fun `falls back to plain json when server ignores stream`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(
                    JSONObject().apply {
                        put("model", "deepseek-v4.1-flash")
                        put(
                            "choices",
                            JSONArray().put(
                                JSONObject().apply {
                                    put("index", 0)
                                    put(
                                        "message",
                                        JSONObject().apply {
                                            put("role", "assistant")
                                            put("content", moduleJson)
                                        }
                                    )
                                    put("finish_reason", "stop")
                                }
                            )
                        )
                    }.toString()
                )
        )

        val result = ModuleGenerator().generateStream(settings(), "做一个番茄钟") {}

        assertEquals("番茄钟", result.name)
        assertTrue(nextBody().getBoolean("stream"))
    }

    @Test
    fun `cancelling the job aborts the request`() = runBlocking {
        val body = buildString {
            repeat(300) { append("data: ").append(deltaEvent(content = "x".repeat(20))).append("\n\n") }
            append("data: [DONE]\n\n")
        }
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(body)
                .throttleBody(64, 50, TimeUnit.MILLISECONDS)
        )

        val job = launch(Dispatchers.IO) {
            runCatching {
                ModuleGenerator().generateStream(settings(), "做一个番茄钟") {}
            }
        }
        delay(300)
        job.cancel()
        withTimeout(5_000) { job.join() }
        assertTrue(job.isCancelled)
    }

    @Test
    fun `reasoning only answer falls through to json error with attempts`() = runBlocking {
        // 少量思考、正常结束：不触发提前中止，正文回退为思考内容，最后按 JSON 不合法报错并带上尝试记录
        enqueueSse(sse(deltaEvent(reasoning = "先想想怎么做", finishReason = "stop")))
        enqueueSse(sse(deltaEvent(content = "这不是 JSON", finishReason = "stop")))

        try {
            ModuleGenerator().generateStream(
                settings(model = "deepseek-v4.1-flash-1017", pathPrefix = "/dashscope/compatible-mode/v1"),
                "做一个番茄钟",
            ) {}
            throw AssertionError("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            val message = e.message.orEmpty()
            assertTrue(message.contains("不是合法 JSON"))
            assertTrue(message.contains("本次已尝试"))
            assertTrue(message.contains("enable_search"))
        }
    }

    @Test
    fun `request body omits max_tokens and thinking switches`() = runBlocking {
        enqueueSse(sse(deltaEvent(content = moduleJson), deltaEvent(finishReason = "stop")))

        ModuleGenerator().generateStream(
            settings(model = "deepseek-v4.1-flash-1017", pathPrefix = "/dashscope/compatible-mode/v1"),
            "做一个番茄钟",
        ) {}

        val body = nextBody()
        assertTrue(body.getBoolean("stream"))
        assertEquals("deepseek-v4.1-flash-1017", body.getString("model"))
        assertFalse(body.has("max_tokens"))
        assertFalse(body.has("enable_thinking"))
        assertFalse(body.has("thinking"))
    }

    @Test
    fun `long reasoning is not aborted`() = runBlocking {
        val reasoningChunk = "想".repeat(200)
        val firstBody = buildString {
            repeat(80) {
                append("data: ").append(deltaEvent(reasoning = reasoningChunk)).append("\n\n")
            }
            append("data: ").append(deltaEvent(finishReason = "stop")).append("\n\n")
            append("data: [DONE]\n\n")
        }
        enqueueSse(firstBody)
        // 正文为空 → 用 reasoning 内容尝试解析失败 → 只发一次修复请求
        enqueueSse(sse(deltaEvent(content = moduleJson), deltaEvent(finishReason = "stop")))

        val progress = ArrayList<GenerationProgress>()
        val result = ModuleGenerator().generateStream(
            settings(model = "deepseek-v4.1-flash-1017", pathPrefix = "/dashscope/compatible-mode/v1"),
            "做一个番茄钟",
        ) { progress.add(it) }

        assertTrue(progress.any { it.reasoningChars >= 12_000 })
        assertEquals(2, server.requestCount)
        assertEquals("番茄钟", result.name)
    }
}
