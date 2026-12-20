package com.moduleforge.app.web

import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ViewportShimTest {

    @Test
    fun `script exposes viewport height variables`() {
        val script = ViewportShim.script()
        assertTrue(script.contains("--app-vh"))
        assertTrue(script.contains("--app-vw"))
        assertTrue(script.contains("--app-safe-bottom"))
        assertTrue(script.contains("visualViewport"))
        assertTrue(script.contains("window.innerHeight"))
        // visualViewport.height 为 0 时必须回退到布局视口，并用 important 防止模块自带旧 shim 覆盖
        assertTrue(script.contains("root.clientHeight"))
        assertTrue(script.contains("'important'"))
        assertTrue(script.contains("DOMContentLoaded"))
        assertTrue(script.contains("__mfViewportBound"))
    }

    @Test
    fun `script corrects fixed bottom panels when layout viewport is taller`() {
        val script = ViewportShim.script()
        assertTrue(script.contains("getComputedStyle"))
        assertTrue(script.contains("'fixed'"))
        assertTrue(script.contains("delta"))
        assertTrue(script.contains("el.style.bottom"))
        assertTrue(script.contains("restore"))
    }

    @Test
    fun `install evaluates script inside the webview`() {
        val webView = WebView(ApplicationProvider.getApplicationContext())
        ViewportShim.install(webView)
        val evaluated = shadowOf(webView).lastEvaluatedJavascript.orEmpty()
        assertTrue(evaluated.contains("--app-vh"))
    }
}
