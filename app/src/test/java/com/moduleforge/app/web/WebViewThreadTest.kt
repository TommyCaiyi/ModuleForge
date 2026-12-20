package com.moduleforge.app.web

import android.app.Application
import android.os.Looper
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class WebViewThreadTest {

    private fun webView(): WebView = WebView(ApplicationProvider.getApplicationContext<Application>())

    @Test
    fun `delta from worker thread never touches webview directly`() {
        val view = webView()
        var calledOn: Thread? = null
        val worker = Thread {
            WebViewThread.run(view) { calledOn = Thread.currentThread() }
        }
        worker.start()
        worker.join()

        assertNull("worker 线程上不应直接执行 WebView 调用", calledOn)
        shadowOf(Looper.getMainLooper()).idle()
        assertSame(Looper.getMainLooper().thread, calledOn)
    }

    @Test
    fun `calls after destroy are dropped`() {
        val view = webView()
        WebViewThread.markDestroyed(view)
        var ran = false
        WebViewThread.run(view) { ran = true }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(WebViewThread.isDestroyed(view))
        assertFalse("销毁后回调必须丢弃", ran)
    }
}
