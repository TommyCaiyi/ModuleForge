package com.moduleforge.app.web

import android.app.Application
import android.os.Looper
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.LlmSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 保存桥接的线程约束：`@JavascriptInterface` 跑在 WebView 的 JavaBridge 线程，
 * 而接收方要改排队状态、弹 SAF（只能在主线程）。
 *
 * 回归背景：不切线程时两次并发 `saveFile` 可能同时通过 `!saving` 判断，
 * 弹两个保存对话框并让后者的 pending 覆盖前者，前一个 Promise 永远挂起。
 */
@RunWith(RobolectricTestRunner::class)
class NativeBridgeSaveThreadTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun base64(text: String): String =
        Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    @Test
    fun `save request is delivered on the main thread`() {
        val received = CopyOnWriteArrayList<SaveRequest>()
        val onMain = AtomicBoolean(false)
        val bridge = NativeBridge(
            context = app,
            moduleId = "save-thread-1",
            aiHost = AiHost(app) { LlmSettings() },
            isForeground = { true },
            onSaveRequest = { request ->
                onMain.set(Looper.myLooper() == Looper.getMainLooper())
                received.add(request)
            },
            evaluate = {},
        )

        val worker = Thread { bridge.saveFile("s1", "a.txt", "text/plain", base64("hello")) }
        worker.start()
        worker.join(5_000)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, received.size)
        assertTrue("保存请求必须在主线程回调，否则会在后台线程弹 SAF", onMain.get())
        assertEquals("hello", String(received.single().bytes, Charsets.UTF_8))
    }

    @Test
    fun `two concurrent saves both reach the host`() {
        val received = CopyOnWriteArrayList<SaveRequest>()
        val bridge = NativeBridge(
            context = app,
            moduleId = "save-thread-2",
            aiHost = AiHost(app) { LlmSettings() },
            isForeground = { true },
            onSaveRequest = { received.add(it) },
            evaluate = {},
        )

        val start = CountDownLatch(1)
        val workers = (1..2).map { index ->
            Thread {
                start.await()
                bridge.saveFile("s$index", "file$index.txt", "text/plain", base64("payload$index"))
            }
        }
        workers.forEach { it.start() }
        start.countDown()
        workers.forEach { it.join(5_000) }
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            "两个并发保存都必须到达宿主，不能被后一个覆盖",
            listOf("s1", "s2"),
            received.map { it.id }.sorted(),
        )
    }
}
