package com.moduleforge.app.web

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.LlmSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CopyOnWriteArrayList

/**
 * `window.native.clipboard` 的原生侧契约：
 * 主线程执行、成功回传文本、失败回传可读错误（不允许静默空串）。
 */
@RunWith(RobolectricTestRunner::class)
class ClipboardBridgeTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private val clipboard: ClipboardManager
        get() = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private fun bridge(
        isForeground: () -> Boolean = { true },
        scripts: MutableList<String>,
    ): NativeBridge = NativeBridge(
        context = app,
        moduleId = "clipboard-test",
        aiHost = AiHost(app) { LlmSettings() },
        isForeground = isForeground,
        evaluate = { scripts.add(it) },
    )

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `writeText puts the text on the system clipboard and reports success`() {
        val scripts = CopyOnWriteArrayList<String>()
        bridge(scripts = scripts).clipboardWrite("w1", "愿望原文")
        idle()

        assertEquals("愿望原文", clipboard.primaryClip!!.getItemAt(0).text.toString())
        val callback = scripts.single()
        assertTrue("回调必须带回 id：$callback", callback.contains("\"w1\""))
        assertTrue("写入成功必须回传 ok=true：$callback", callback.contains("true"))
        assertTrue("回调必须带回写入的文本：$callback", callback.contains("愿望原文"))
    }

    @Test
    fun `readText returns the current clipboard text`() {
        clipboard.setPrimaryClip(ClipData.newPlainText("test", "剪贴板里的内容"))
        val scripts = CopyOnWriteArrayList<String>()

        bridge(scripts = scripts).clipboardRead("r1")
        idle()

        val callback = scripts.single()
        assertTrue("读成功必须回传 ok=true：$callback", callback.contains("\"r1\"") && callback.contains("true"))
        assertTrue("必须回传剪贴板文本：$callback", callback.contains("剪贴板里的内容"))
    }

    @Test
    fun `readText in background reports a readable error instead of silence`() {
        clipboard.setPrimaryClip(ClipData.newPlainText("test", "不应被读到"))
        val scripts = CopyOnWriteArrayList<String>()

        bridge(isForeground = { false }, scripts = scripts).clipboardRead("r2")
        idle()

        val callback = scripts.single()
        assertTrue("后台读取必须失败：$callback", callback.contains("\"r2\"") && callback.contains("false"))
        assertTrue("错误信息要说明前台限制：$callback", callback.contains("前台"))
        assertTrue("不能把剪贴板内容回传给页面：$callback", !callback.contains("不应被读到"))
    }

    @Test
    fun `bridge methods work from the java bridge thread`() {
        val scripts = CopyOnWriteArrayList<String>()
        val native = bridge(scripts = scripts)
        val worker = Thread { native.clipboardRead("r3") }
        worker.start()
        worker.join(5_000)
        idle()

        assertTrue("JavaBridge 线程调用也必须回到主线程并回传结果：$scripts", scripts.isNotEmpty())
        assertTrue(scripts.single().contains("\"r3\""))
    }
}
