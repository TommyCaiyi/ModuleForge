package com.moduleforge.app.llm

import com.moduleforge.app.data.LlmSettings
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ModuleGeneratorNetworkTest {

    private lateinit var server: MockWebServer

    private val moduleJson = """
        {"name":"番茄钟","description":"25 分钟专注计时",
         "html":"<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>番茄钟</title></head><body><h1>番茄钟</h1><p>专注计时工具</p><script>console.log(1)</script></body></html>"}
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
        model: String = "qwen-plus",
        pathPrefix: String = "/compatible-mode/v1",
    ) = LlmSettings(
        baseUrl = server.url(pathPrefix).toString(),
        model = model,
        apiKey = "sk-test-key",
    )

    private fun completion(
        content: String,
        reasoning: String = "",
        finishReason: String = "stop",
        model: String = "qwen-plus",
    ): String {
        val message = JSONObject().apply {
            put("role", "assistant")
            put("content", content)
            if (reasoning.isNotEmpty()) put("reasoning_content", reasoning)
        }
        return JSONObject().apply {
            put("model", model)
            put("choices", org.json.JSONArray().put(
                JSONObject().apply {
                    put("index", 0)
                    put("message", message)
                    put("finish_reason", finishReason)
                }
            ))
            put("usage", JSONObject().put("total_tokens", 100))
        }.toString()
    }

    private fun enqueueCompletion(
        content: String,
        reasoning: String = "",
        finishReason: String = "stop",
    ) {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(completion(content, reasoning, finishReason))
        )
    }

    private fun nextBody(): JSONObject = JSONObject(server.takeRequest().body.readUtf8())

    @Test
    fun `calls compatible endpoint and parses structured result`() = runBlocking {
        enqueueCompletion(moduleJson)

        val result = ModuleGenerator().generate(settings(), "做一个番茄钟")

        val recorded = server.takeRequest()
        assertEquals("/compatible-mode/v1/chat/completions", recorded.path)
        assertEquals("Bearer sk-test-key", recorded.getHeader("Authorization"))

        val requestBody = JSONObject(recorded.body.readUtf8())
        assertEquals("qwen-plus", requestBody.getString("model"))
        assertEquals("json_object", requestBody.getJSONObject("response_format").getString("type"))

        val messages = requestBody.getJSONArray("messages")
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertTrue(messages.getJSONObject(1).getString("content").contains("做一个番茄钟"))

        assertEquals("番茄钟", result.name)
        assertTrue(result.html.contains("<h1>番茄钟</h1>"))
    }

    @Test
    fun `falls back to reasoning content when content is empty`() = runBlocking {
        enqueueCompletion(content = "", reasoning = moduleJson, finishReason = "stop")

        val result = ModuleGenerator().generate(settings(model = "deepseek-r1"), "做一个番茄钟")

        assertEquals("番茄钟", result.name)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `does not send thinking params and retries empty result with prompt nudge`() = runBlocking {
        enqueueCompletion(content = "", reasoning = "", finishReason = "length")
        enqueueCompletion(moduleJson)

        val result = ModuleGenerator().generate(
            settings(model = "qwen-plus", pathPrefix = "/dashscope/compatible-mode/v1"),
            "做一个番茄钟",
        )

        val first = nextBody()
        val second = nextBody()
        // 不干预思考：不发送任何思考开关参数，也不设 max_tokens
        assertFalse(first.has("enable_thinking"))
        assertFalse(first.has("thinking"))
        assertFalse(first.has("max_tokens"))
        // 空返回后补一条提示再要一次
        assertFalse(second.has("enable_thinking"))
        val messages = second.getJSONArray("messages")
        val last = messages.getJSONObject(messages.length() - 1)
        assertTrue(last.getString("content").contains("不要输出解释"))
        assertEquals("番茄钟", result.name)
    }

    @Test
    fun `empty response nudges non qwen model without thinking param`() = runBlocking {
        enqueueCompletion(content = "", reasoning = "", finishReason = "length")
        enqueueCompletion(moduleJson)

        val result = ModuleGenerator().generate(
            settings(model = "deepseek-r1", pathPrefix = "/dashscope/compatible-mode/v1"),
            "做一个番茄钟",
        )

        nextBody() // 第一次请求
        val second = nextBody()
        assertFalse(second.has("enable_thinking"))
        val messages = second.getJSONArray("messages")
        val last = messages.getJSONObject(messages.length() - 1)
        assertTrue(last.getString("content").contains("不要输出解释"))
        assertEquals("番茄钟", result.name)
    }

    @Test
    fun `repairs invalid json in a second request`() = runBlocking {
        val garbage = "抱歉，我先解释一下思路：这个需求需要一个计时器，但我没有按格式输出。"
        enqueueCompletion(garbage)
        enqueueCompletion(moduleJson)

        val result = ModuleGenerator().generate(settings(), "做一个番茄钟")

        nextBody() // 第一次请求
        val repair = nextBody()
        val repairMessages = repair.getJSONArray("messages")
        assertTrue(repairMessages.getJSONObject(0).getString("content").contains("JSON"))
        assertTrue(repairMessages.getJSONObject(1).getString("content").contains("这个需求需要一个计时器"))
        assertEquals("番茄钟", result.name)
    }

    @Test
    fun `empty result after retries reports finish reason and snippet`() = runBlocking {
        enqueueCompletion(content = "", reasoning = "", finishReason = "length")
        enqueueCompletion(content = "", reasoning = "", finishReason = "length")

        try {
            ModuleGenerator().generate(settings(), "做一个番茄钟")
            throw AssertionError("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            val message = e.message.orEmpty()
            assertTrue(message.contains("为空"))
            assertTrue(message.contains("length"))
            assertTrue(message.contains("响应片段"))
        }
    }

    @Test
    fun `retries without json mode when gateway rejects response_format`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"unsupported response_format"}"""))
        enqueueCompletion(moduleJson)

        val result = ModuleGenerator().generate(settings(), "做一个记账本")

        val first = nextBody()
        val second = nextBody()
        assertTrue(first.has("response_format"))
        assertFalse(second.has("response_format"))
        assertEquals("番茄钟", result.name)
    }

    @Test
    fun `surfaces friendly message for invalid api key`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"invalid_api_key"}"""))
        try {
            ModuleGenerator().generate(settings(), "任意需求")
            throw AssertionError("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            val message = e.message.orEmpty()
            assertTrue(message.contains("API Key"))
            assertTrue(message.contains("401"))
            assertTrue(message.contains("响应片段"))
        }
    }

    @Test
    fun `rejects blank requirement before any network call`() = runBlocking {
        try {
            ModuleGenerator().generate(settings(), "   ")
            throw AssertionError("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `connection test verifies text then multimodal image`() = runBlocking {
        enqueueCompletion(content = "正常")
        enqueueCompletion(content = "蓝色")

        val report = ModuleGenerator().testConnection(settings())

        assertTrue(report.message.contains("连接成功"))
        assertTrue(report.message.contains("正常"))
        assertTrue(report.message.contains("图片多模态测试通过"))
        assertTrue(report.message.contains("图片输入可用"))

        val textRequest = nextBody()
        assertFalse(textRequest.has("response_format"))
        val visionRequest = nextBody()
        val messages = visionRequest.getJSONArray("messages")
        val content = messages.getJSONObject(messages.length() - 1).getJSONArray("content")
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertEquals("image_url", content.getJSONObject(1).getString("type"))
        val url = content.getJSONObject(1).getJSONObject("image_url").getString("url")
        assertTrue(url.startsWith("data:image/png;base64,"))
    }

    @Test
    fun `connection test accepts reasoning only reply`() = runBlocking {
        enqueueCompletion(content = "", reasoning = "正常")
        enqueueCompletion(content = "蓝色")

        val report = ModuleGenerator().testConnection(settings(model = "deepseek-r1"))

        assertTrue(report.message.contains("连接成功"))
        assertTrue(report.message.contains("正常"))
    }

    @Test
    fun `text pass but image rejection fails the whole test`() = runBlocking {
        enqueueCompletion(content = "正常")
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"The model does not support image input."}}""")
        )

        try {
            ModuleGenerator().testConnection(settings(model = "qwen-plus"))
            throw AssertionError("图片多模态不被支持时应当整体判失败")
        } catch (e: GenerationException) {
            val message = e.message.orEmpty()
            assertTrue("要指明是图片这一步失败", message.contains("图片多模态测试未通过"))
            assertTrue(message.contains("该模型不支持图片多模态输入"))
            assertTrue(message.contains("不支持图片输入"))
            assertTrue(message.contains("qwen-vl-plus"))
            // 不再出现「文本通过就算成功」的口径
            assertFalse(message.contains("连接成功"))
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `image step network error is reported as an image step failure`() = runBlocking {
        enqueueCompletion(content = "正常")
        server.enqueue(
            MockResponse().setResponseCode(500)
                .setBody("""{"error":{"message":"upstream exploded"}}""")
        )

        try {
            ModuleGenerator().testConnection(settings())
            throw AssertionError("图片这一步报错时应当整体判失败")
        } catch (e: GenerationException) {
            val message = e.message.orEmpty()
            assertTrue(message.contains("图片多模态测试未通过"))
            assertTrue(message.contains("500"))
        }
    }

    @Test
    fun `text step failure is labelled as the text step`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(403)
                .setBody("""{"error":{"message":"forbidden"}}""")
        )

        try {
            ModuleGenerator().testConnection(settings())
            throw AssertionError("文本测试失败时应整体判失败")
        } catch (e: GenerationException) {
            val message = e.message.orEmpty()
            assertTrue(message.contains("文本测试未通过"))
            assertFalse(message.contains("图片多模态"))
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `connection test keeps auth errors distinct from multimodal rejection`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"invalid_api_key"}"""))

        try {
            ModuleGenerator().testConnection(settings())
            throw AssertionError("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            val message = e.message.orEmpty()
            assertTrue(message.contains("文本测试未通过"))
            assertTrue(message.contains("API Key"))
            assertTrue(message.contains("401"))
            assertTrue(!message.contains("多模态"))
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `generation request enables web search`() = runBlocking {
        enqueueCompletion(moduleJson)

        ModuleGenerator().generate(settings(), "做一个番茄钟")

        val body = nextBody()
        assertTrue(body.getBoolean("enable_search"))
        assertTrue(body.getJSONObject("search_options").getBoolean("forced_search"))
        assertFalse(body.has("enable_thinking"))
    }

    @Test
    fun `system prompt allows trusted https cdn with visible fallback`() = runBlocking {
        enqueueCompletion(moduleJson)

        ModuleGenerator().generate(settings(), "做一个 3D 立方体")

        val messages = nextBody().getJSONArray("messages")
        val system = messages.getJSONObject(0).getString("content")
        assertTrue(system.contains("https"))
        assertTrue(system.contains("three.js"))
        assertTrue(system.contains("three@0.149.0"))
        assertTrue(system.contains("BootCDN"))
        assertTrue(system.contains("onerror"))
        assertTrue(system.contains("type=\"module\""))
        assertTrue(system.contains("兜底") || system.contains("可见错误"))
        assertTrue(system.contains("导航"))
    }

    @Test
    fun `generation sends reference images as multimodal content`() = runBlocking {
        enqueueCompletion(moduleJson)

        ModuleGenerator().generate(
            settings(),
            "照这张截图做一个界面",
            images = listOf(ImagePayload("image/jpeg", "QUJD", width = 640, height = 480)),
        )

        val messages = nextBody().getJSONArray("messages")
        val content = messages.getJSONObject(1).getJSONArray("content")
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertTrue(content.getJSONObject(0).getString("text").contains("1 张参考图片"))
        assertEquals("image_url", content.getJSONObject(1).getString("type"))
        assertEquals(
            "data:image/jpeg;base64,QUJD",
            content.getJSONObject(1).getJSONObject("image_url").getString("url"),
        )
    }

    @Test
    fun `image rejection stops retries and explains multimodal`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"The model does not support image input."}}""")
        )

        try {
            ModuleGenerator().generate(
                settings(model = "qwen-plus"),
                "照这张截图做",
                images = listOf(ImagePayload("image/jpeg", "QUJD")),
            )
            throw AssertionError("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            val message = e.message.orEmpty()
            assertTrue(message.contains("不支持图片输入"))
            assertTrue(message.contains("qwen-vl-plus"))
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `test connection enables web search`() = runBlocking {
        enqueueCompletion("正常")
        enqueueCompletion("蓝色")

        ModuleGenerator().testConnection(settings())

        val body = nextBody()
        assertTrue(body.getBoolean("enable_search"))
        assertTrue(body.getJSONObject("search_options").getBoolean("forced_search"))
    }

    @Test
    fun `downgrades forced search when server rejects search_options`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"unknown field: search_options"}}""")
        )
        enqueueCompletion(moduleJson)

        val result = ModuleGenerator().generate(settings(), "做一个番茄钟")

        val first = nextBody()
        val second = nextBody()
        assertTrue(first.getBoolean("enable_search"))
        assertTrue(first.getJSONObject("search_options").getBoolean("forced_search"))
        assertTrue(second.getBoolean("enable_search"))
        assertFalse(second.has("search_options"))
        assertTrue(second.has("response_format"))
        assertEquals("番茄钟", result.name)
        assertTrue(result.searchNotice.orEmpty().contains("降级"))
    }

    @Test
    fun `drops search before response_format when both search levels are rejected`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"Unsupported parameter: search_options"}}""")
        )
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"Unsupported parameter: enable_search"}}""")
        )
        enqueueCompletion(moduleJson)

        val result = ModuleGenerator().generate(settings(), "做一个番茄钟")

        nextBody()
        nextBody()
        val third = nextBody()
        assertFalse(third.has("enable_search"))
        assertFalse(third.has("search_options"))
        assertTrue(third.has("response_format"))
        assertTrue(result.searchNotice.orEmpty().contains("不支持联网搜索"))
    }

    @Test
    fun `regeneration sends the complete previous html without silent truncation`() = runBlocking {
        val head = "<!DOCTYPE html><html><head><title>大模块</title></head><body><h1>计数器</h1>"
        // 70,000 字填充，整段旧源码远超旧实现的 60,000 字截断阈值
        val filler = "<!-- 旧代码填充 -->".repeat(5_000)
        val tail = "<script>window.__mfTail = '尾部标记-7c1e';</script></body></html>"
        val previous = head + filler + tail
        assertTrue(previous.length > 60_000)
        assertTrue(previous.length < PreviousHtmlPolicy.LARGE_SOURCE_CHARS)

        enqueueCompletion(moduleJson)
        ModuleGenerator().generate(settings(), "加一个清零按钮", previousHtml = previous)

        val messages = nextBody().getJSONArray("messages")
        val content = messages.getJSONObject(1).getString("content")

        // 整段原样进入提示词：一个字符都没少，末尾脚本标记仍在
        assertTrue(content.contains(previous))
        assertTrue(content.contains("尾部标记-7c1e"))
        assertFalse(content.contains("中间省略"))
        // 同时明确要求保留旧功能，避免模型为了体积删功能
        assertTrue(content.contains("最小必要修改"))
        assertTrue(content.contains("必须原样保留"))
    }
}
