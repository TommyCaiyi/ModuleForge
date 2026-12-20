package com.moduleforge.app.web

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.webkit.WebViewAssetLoader
import com.moduleforge.app.ui.BareModuleActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * 两条运行链路的共同契约（[ModuleWebHost]）：
 * 设置项、脚本注入、网络策略只有一份实现；默认链路（BareModuleActivity）实际装配出来的
 * WebView 必须与这套实现一致 —— 这是「能力漂移」的回归测试。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class ModuleWebHostTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun moduleDir(id: String = "mw1"): File =
        File(File(app.filesDir, "modules"), id).apply {
            mkdirs()
            File(this, "index.html").writeText(
                "<!DOCTYPE html><html><head><title>桥测试</title></head>" +
                    "<body><script>window.native.getItem('k')</script></body></html>"
            )
        }

    @Test
    fun `settings are the mobile browser baseline`() {
        val webView = WebView(app)
        ModuleWebHost.applySettings(webView.settings)

        val settings = webView.settings
        assertTrue(settings.javaScriptEnabled)
        assertTrue(settings.domStorageEnabled)
        assertFalse("模块页面不能读本地文件", settings.allowFileAccess)
        assertTrue(settings.allowContentAccess)
        assertTrue("必须读取 <meta viewport>", settings.useWideViewPort)
        assertFalse(settings.loadWithOverviewMode)
        assertFalse(settings.supportZoom())
        assertFalse(settings.builtInZoomControls)
        assertFalse(settings.displayZoomControls)
        assertFalse(settings.javaScriptCanOpenWindowsAutomatically)
        assertFalse(settings.supportMultipleWindows())
        assertFalse("媒体自动播放与页面一致", settings.mediaPlaybackRequiresUserGesture)
    }

    @Test
    fun `injection contains every runtime bridge and stays idempotent`() {
        val html = ModuleWebHost.readModuleHtml(moduleDir())!!
        val injected = ModuleWebHost.inject(html)

        listOf(
            "name=\"viewport\"" to "视口",
            ViewportShim.MARKER to "视口契约",
            TtsBridge.MARKER to "语音",
            MediaBridge.MARKER to "媒体",
            "mf-native-shell" to "native 壳",
            ClipboardBridge.MARKER to "剪贴板",
            "mf-file-bridge" to "文件",
            "mf-ai-bridge" to "AI",
        ).forEach { (marker, label) ->
            assertTrue("缺少$label 注入：$marker", injected.contains(marker))
        }
        // 提示词要求模块用 var(--app-vh)，注入产物必须真的写出这三个变量
        listOf("--app-vh", "--app-vw", "--app-safe-bottom").forEach { variable ->
            assertTrue("注入产物必须声明 $variable", injected.contains(variable))
        }
        assertTrue("模块脚本必须仍在", injected.contains("window.native.getItem"))
        assertEquals("注入必须幂等", injected, ModuleWebHost.inject(injected))
    }

    @Test
    fun `viewport contract is injected in module html for both run paths`() {
        val html = ModuleWebHost.readModuleHtml(moduleDir("mw4"))!!
        val injected = ModuleWebHost.inject(html)

        // 回退链路直接消费 ModuleWebHost.inject
        listOf(ViewportShim.VH_VAR, ViewportShim.VW_VAR, ViewportShim.SAFE_BOTTOM_VAR)
            .forEach { variable ->
                assertTrue("回退链路缺少 $variable", injected.contains("'$variable'"))
            }
        assertTrue(
            "视口契约必须写在模块文档里，而不是等页面加载完再补",
            injected.indexOf(ViewportShim.MARKER) < injected.indexOf("<body"),
        )
    }

    @Test
    fun `document response is not cached`() {
        val response = ModuleWebHost.documentResponse("<html></html>")

        assertEquals("text/html", response.mimeType)
        assertEquals("utf-8", response.encoding)
        assertTrue(response.responseHeaders!!["Cache-Control"].orEmpty().contains("no-store"))
    }

    @Test
    fun `network policy allows https and blocks http`() {
        val loader = ModuleWebHost.assetLoader(app, moduleDir())
        val https = Uri.parse("https://cdn.example.com/lib.js")
        val http = Uri.parse("http://cdn.example.com/lib.js")

        assertNull("https 子资源交给 WebView 正常加载", ModuleWebHost.resourceResponse(https, loader))
        val blocked = ModuleWebHost.resourceResponse(http, loader)
        assertNotNull(blocked)
        assertEquals(0, blocked!!.data.readBytes().size)
    }

    @Test
    fun `local module assets are served by the loader`() {
        val dir = moduleDir("mw2")
        File(dir, "app.js").writeText("console.log('local')")
        val loader: WebViewAssetLoader = ModuleWebHost.assetLoader(app, dir)

        val response = ModuleWebHost.resourceResponse(
            Uri.parse("https://${WebNetworkPolicy.ASSET_HOST}/module/app.js"),
            loader,
        )

        assertEquals("console.log('local')", response!!.data.readBytes().toString(Charsets.UTF_8))
        assertTrue(ModuleWebHost.isDocument(Uri.parse(ModuleWebHost.startUrl())))
    }

    @Test
    fun `bare activity uses the shared settings and injection`() {
        val dir = moduleDir("mw3")
        val intent = Intent(app, BareModuleActivity::class.java).apply {
            putExtra(BareModuleActivity.EXTRA_DIR, dir.absolutePath)
            putExtra(BareModuleActivity.EXTRA_MODULE_ID, "mw3")
        }

        val activity = Robolectric.buildActivity(BareModuleActivity::class.java, intent).setup().get()
        val webView = findWebView(activity.window.decorView as ViewGroup)
        assertNotNull("裸页里应当有 WebView", webView)

        val settings = webView!!.settings
        assertTrue(settings.useWideViewPort)
        assertFalse(settings.allowFileAccess)
        assertFalse(settings.mediaPlaybackRequiresUserGesture)
        assertEquals(
            ModuleWebHost.startUrl(),
            shadowOf(webView).lastLoadedUrl,
        )

        val client = shadowOf(webView).webViewClient
        val html = client.shouldInterceptRequest(webView, requestFor(ModuleWebHost.startUrl()))
            ?.data?.readBytes()?.toString(Charsets.UTF_8)
        assertNotNull("主文档必须由宿主注入后返回", html)
        assertTrue(html!!.contains("mf-native-shell"))
        assertTrue(html.contains(TtsBridge.MARKER))
        assertTrue(html.contains("桥测试"))
        // 默认链路也必须带视口契约：提示词强制模块用 var(--app-vh)，缺了就是「贴底面板跑出屏幕外」
        assertTrue("默认链路缺少视口契约注入", html.contains(ViewportShim.MARKER))
        assertTrue("默认链路缺少 --app-vh", html.contains("--app-vh"))
        // 诊断型注入不属于模块能力，默认链路里不能出现
        assertFalse(html.contains("mf-runtime-log"))
        assertFalse(html.contains("mf-render-compat"))
    }

    private fun requestFor(url: String): WebResourceRequest = object : WebResourceRequest {
        private val uri = Uri.parse(url)
        override fun getUrl(): Uri = uri
        override fun isForMainFrame(): Boolean = true
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = false
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findWebView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }
}
