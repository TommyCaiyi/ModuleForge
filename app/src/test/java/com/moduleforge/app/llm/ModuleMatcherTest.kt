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


/** 许愿前的「有没有现成模块」匹配：提示词、解析与各种降级路径。 */
class ModuleMatcherTest {

    private lateinit var server: MockWebServer

    private val candidates = listOf(
        ModuleCandidate(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时，支持休息提醒"),
        ModuleCandidate(id = "mod-ledger", name = "记账本", description = "记录每天的收入与支出"),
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

    private fun settings(apiKey: String = "sk-test-key") = LlmSettings(
        baseUrl = server.url("/compatible-mode/v1").toString(),
        model = "deepseek-v4.1-flash",
        apiKey = apiKey,
    ).also { ApiProtocols.remember(it, ApiProtocol.CHAT_ENABLE_SEARCH) }

    private fun completion(content: String): String {
        val message = JSONObject().apply {
            put("role", "assistant")
            put("content", content)
        }
        return JSONObject().apply {
            put("model", "deepseek-v4.1-flash")
            put("choices", JSONArray().put(
                JSONObject().apply {
                    put("index", 0)
                    put("message", message)
                    put("finish_reason", "stop")
                }
            ))
        }.toString()
    }

    private fun enqueueCompletion(content: String) {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(completion(content))
        )
    }

    private fun enqueueSse(content: String) {
        val delta = JSONObject().apply { put("content", content) }
        val event = JSONObject().apply {
            put("model", "deepseek-v4.1-flash")
            put(
                "choices",
                JSONArray().put(
                    JSONObject().apply {
                        put("index", 0)
                        put("delta", delta)
                        put("finish_reason", "stop")
                    }
                )
            )
        }
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: $event\n\ndata: [DONE]\n\n")
        )
    }

    private fun nextBody(): JSONObject = JSONObject(server.takeRequest().body.readUtf8())

    @Test
    fun `returns hit when model picks an existing module`() = runBlocking {
        enqueueCompletion("""{"match":true,"id":"mod-focus","reason":"这个魔方就是专注计时"}""")

        val outcome = ModuleGenerator().matchExistingModule(
            settings = settings(),
            requirement = "想要一个能帮我专注 25 分钟的工具",
            modules = candidates,
        )

        assertEquals(MatchOutcome.Hit("mod-focus", "番茄钟", "这个魔方就是专注计时"), outcome)

        val recorded = server.takeRequest()
        assertEquals("/compatible-mode/v1/chat/completions", recorded.path)
        assertEquals("Bearer sk-test-key", recorded.getHeader("Authorization"))

        val body = JSONObject(recorded.body.readUtf8())
        assertEquals("deepseek-v4.1-flash", body.getString("model"))
        assertTrue(body.getBoolean("stream"))
        assertFalse(body.has("response_format"))
        // 匹配只需要语义判断，不带联网搜索，也不影响生成的参数
        assertFalse(body.has("enable_search"))
        assertFalse(body.has("max_tokens"))

        val messages = body.getJSONArray("messages")
        val system = messages.getJSONObject(0).getString("content")
        assertTrue(system.contains("名称与说明"))
        assertTrue(system.contains("不要只做关键词比对"))
        val user = messages.getJSONObject(1).getString("content")
        assertTrue(user.contains("番茄钟"))
        assertTrue(user.contains("25 分钟专注计时，支持休息提醒"))
        assertTrue(user.contains("想要一个能帮我专注 25 分钟的工具"))
    }

    @Test
    fun `returns none when model says no module fits`() = runBlocking {
        enqueueCompletion("""{"match":false,"id":"","reason":"现有模块都不涉及天气"}""")

        val outcome = ModuleGenerator().matchExistingModule(
            settings = settings(),
            requirement = "查明天会不会下雨",
            modules = candidates,
        )

        assertEquals(MatchOutcome.None, outcome)
    }

    @Test
    fun `unknown module id degrades to none instead of jumping elsewhere`() = runBlocking {
        enqueueCompletion("""{"match":true,"id":"mod-不存在","reason":"看起来像"}""")

        val outcome = ModuleGenerator().matchExistingModule(
            settings = settings(),
            requirement = "记账",
            modules = candidates,
        )

        assertEquals(MatchOutcome.None, outcome)
    }

    @Test
    fun `resolves hit by module name when id is omitted`() {
        val outcome = ModuleGenerator().parseMatchOutcome(
            """{"match":true,"name":"记账本","reason":"需求就是记账"}""",
            candidates,
        )
        assertEquals(MatchOutcome.Hit("mod-ledger", "记账本", "需求就是记账"), outcome)
    }

    @Test
    fun `parses partial candidates with coverage and gaps sorted by coverage`() {
        val modules = listOf(
            ModuleCandidate("mod-focus", "番茄钟", "25 分钟专注计时"),
            ModuleCandidate("mod-ledger", "记账本", "记录收支"),
        )
        val raw = """
            {"match": true, "complete": false, "id": "mod-focus", "reason": "只能覆盖一部分",
             "candidates": [
               {"id": "mod-ledger", "reason": "只能记账", "covered": ["记录收支"],
                "missing": ["预算提醒"], "coverage": 40},
               {"id": "mod-focus", "reason": "能计时", "covered": ["专注计时", "休息提醒"],
                "missing": ["统计报表"], "coverage": 66}
             ]}
        """.trimIndent()

        val outcome = ModuleGenerator().parseMatchOutcome(raw, modules)

        assertTrue(outcome is MatchOutcome.Partial)
        val candidates = (outcome as MatchOutcome.Partial).candidates
        assertEquals(listOf("mod-focus", "mod-ledger"), candidates.map { it.moduleId })
        assertEquals(66, candidates[0].coverage)
        assertEquals(listOf("统计报表"), candidates[0].missing)
        assertEquals(listOf("专注计时", "休息提醒"), candidates[0].covered)
    }

    @Test
    fun `complete candidate is reported as a full hit`() {
        val modules = listOf(ModuleCandidate("mod-focus", "番茄钟", "25 分钟专注计时"))
        val raw = """
            {"match": true, "complete": true, "id": "mod-focus", "reason": "完全覆盖",
             "candidates": [{"id": "mod-focus", "reason": "完全覆盖", "covered": ["专注计时"],
                             "missing": [], "coverage": 100}]}
        """.trimIndent()

        assertEquals(
            MatchOutcome.Hit("mod-focus", "番茄钟", "完全覆盖"),
            ModuleGenerator().parseMatchOutcome(raw, modules),
        )
    }

    @Test
    fun `candidates with unknown ids are dropped`() {
        val modules = listOf(ModuleCandidate("mod-focus", "番茄钟", "专注计时"))
        val raw = """
            {"match": true, "complete": false,
             "candidates": [{"id": "mod-ghost", "reason": "不存在", "coverage": 80}]}
        """.trimIndent()

        assertEquals(MatchOutcome.None, ModuleGenerator().parseMatchOutcome(raw, modules))
    }

    @Test
    fun `parses json wrapped in prose and markdown fence`() {
        val raw = """
            好的，判断如下：
            ```json
            {"matched": true, "moduleId": "mod-focus", "reason": "专注计时"}
            ```
        """.trimIndent()
        val outcome = ModuleGenerator().parseMatchOutcome(raw, candidates)
        assertEquals(MatchOutcome.Hit("mod-focus", "番茄钟", "专注计时"), outcome)
    }

    @Test
    fun `unparsable answer throws generation exception`() {
        try {
            ModuleGenerator().parseMatchOutcome("抱歉，我无法判断。", candidates)
            throw AssertionError("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            assertTrue(e.message.orEmpty().contains("没有约定的 JSON"))
        }
    }

    @Test
    fun `empty answer from server throws generation exception`() = runBlocking {
        enqueueCompletion("")

        try {
            ModuleGenerator().matchExistingModule(settings(), "记账", candidates)
            throw AssertionError("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            assertTrue(e.message.orEmpty().contains("没有返回内容"))
        }
    }

    @Test
    fun `empty module library makes no request`() = runBlocking {
        val outcome = ModuleGenerator().matchExistingModule(settings(), "记账", emptyList())

        assertEquals(MatchOutcome.None, outcome)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `blank api key fails before any network call`() = runBlocking {
        try {
            ModuleGenerator().matchExistingModule(settings(apiKey = ""), "记账", candidates)
            throw AssertionError("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            assertTrue(e.message.orEmpty().contains("API Key"))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `http error surfaces friendly message`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(401).setBody("""{"error":"invalid_api_key"}""")
        )

        try {
            ModuleGenerator().matchExistingModule(settings(), "记账", candidates)
            throw AssertionError("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            val message = e.message.orEmpty()
            assertTrue(message.contains("API Key"))
            assertTrue(message.contains("401"))
        }
    }

    @Test
    fun `reports streaming progress while matching`() = runBlocking {
        enqueueSse("""{"match":true,"id":"mod-focus","reason":"就是它"}""")

        val progress = ArrayList<MatchProgress>()
        val outcome = ModuleGenerator().matchExistingModule(
            settings = settings(),
            requirement = "专注计时",
            modules = candidates,
            onProgress = { progress.add(it) },
        )

        assertEquals(MatchOutcome.Hit("mod-focus", "番茄钟", "就是它"), outcome)
        assertTrue("应当有进度回调", progress.isNotEmpty())
        assertTrue("应当统计已收到的字数", progress.last().receivedChars > 0)
    }
}
