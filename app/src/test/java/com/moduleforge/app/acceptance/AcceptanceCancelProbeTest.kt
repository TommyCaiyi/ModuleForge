package com.moduleforge.app.acceptance

import android.os.Looper
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.web.AiHost
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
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
 * 独立取证：模块内 `window.native.ai()` 取消之后，宿主还会不会继续下发增量 / 完成 / 错误回调。
 *
 * 交付自测里这条用例（AiHostStreamTest.cancel stops the request and never reports done）
 * 在本次全量首跑中失败过一次，这里用 12 轮重复观测量化事实，不对产品行为做任何放松：
 * 只断言「取消 1 秒后必须彻底安静、且不得出现完成回调」，同时把每轮的即时增量数打印出来。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AcceptanceCancelProbeTest {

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
            )
        }
    }

    @After
    fun tearDown() {
        host.shutdown()
        server.shutdown()
    }

    @Test
    fun `cancel latency is measured over twelve rounds`() {
        val immediate = mutableListOf<Int>()
        val after200 = mutableListOf<Int>()
        val settled = mutableListOf<Int>()
        val doneCount = mutableListOf<Int>()
        val errorCount = mutableListOf<Int>()

        repeat(12) { round ->
            val id = "cancel_$round"
            val body = buildString {
                repeat(200) { append("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"x\"}}]}\n\n") }
                append("data: [DONE]\n\n")
            }
            server.enqueue(
                MockResponse().setHeader("Content-Type", "text/event-stream")
                    .setBody(body)
                    .throttleBody(64, 50, TimeUnit.MILLISECONDS)
            )
            scripts.clear()
            host.start(id, requestJson()) { scripts.add(it) }
            idleFor(300)
            host.cancel(id)

            val atCancel = deltas().size
            idleFor(200)
            val at200 = deltas().size
            idleFor(1_000)
            val atSettled = deltas().size

            immediate.add(atCancel)
            after200.add(at200)
            settled.add(atSettled)
            doneCount.add(scripts.count { it.contains("__mfAiDone") })
            errorCount.add(scripts.count { it.contains("__mfAiError") })
            val errorScript = scripts.firstOrNull { it.contains("__mfAiError") }
            println(
                "round=$round deltasAtCancel=$atCancel after200=$at200 after1200=$atSettled " +
                    "done=${doneCount.last()} error=${errorCount.last()} errorPayload=${errorScript?.take(160)}"
            )
        }

        println("SUMMARY immediate=$immediate after200=$after200 settled=$settled done=$doneCount error=$errorCount")
        assertTrue("取消后不得出现完成回调：$doneCount", doneCount.all { it == 0 })
        // 取消 1 秒之后必须完全安静（不放松这条）；即时与 200ms 的增量数如实记录
        assertTrue("取消 1 秒后仍在继续下发增量：$settled", settled.indices.all { settled[it] == after200[it] })
    }

    private fun requestJson(): String = JSONObject().put(
        "messages",
        JSONArray().put(JSONObject().put("role", "user").put("content", "你好")),
    ).put("stream", true).toString()

    private fun deltas(): List<String> = scripts.filter { it.contains("__mfAiDelta") }

    private fun idleFor(ms: Long) {
        val deadline = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }
}
