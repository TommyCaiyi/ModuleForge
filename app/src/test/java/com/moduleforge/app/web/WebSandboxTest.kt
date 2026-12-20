package com.moduleforge.app.web

import android.net.Uri
import androidx.webkit.WebViewAssetLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WebSandboxTest {

    private fun loaderFor(moduleId: String, html: String): Pair<WebViewAssetLoader, File> {
        val app = RuntimeEnvironment.getApplication()
        val dir = File(app.filesDir, "modules/$moduleId").apply { mkdirs() }
        File(dir, "index.html").writeText(html)
        val loader = WebViewAssetLoader.Builder()
            .setDomain("appassets.androidplatform.net")
            .addPathHandler("/module/", WebViewAssetLoader.InternalStoragePathHandler(app, dir))
            .build()
        return loader to dir
    }

    @Test
    fun `serves module html through local asset domain`() {
        val (loader, _) = loaderFor("m1", "<!DOCTYPE html><html><body><h1>本地模块</h1></body></html>")

        val response = loader.shouldInterceptRequest(
            Uri.parse("https://appassets.androidplatform.net/module/index.html")
        )

        assertNotNull(response)
        assertTrue(response!!.mimeType.orEmpty().startsWith("text/html"))
        val body = response.data.readBytes().toString(Charsets.UTF_8)
        assertTrue(body.contains("本地模块"))
    }

    @Test
    fun `does not serve files outside the module directory`() {
        val app = RuntimeEnvironment.getApplication()
        File(app.filesDir, "secret.txt").writeText("top-secret")
        val (loader, _) = loaderFor("m2", "<html><body>ok</body></html>")

        val response = loader.shouldInterceptRequest(
            Uri.parse("https://appassets.androidplatform.net/module/../../../secret.txt")
        )

        // 越权文件不会被真的读取出来：要么返回空响应，要么内容不含目标文件内容
        val body = runCatching { response?.data?.readBytes()?.toString(Charsets.UTF_8) }.getOrNull()
        assertTrue(body == null || !body.contains("top-secret"))
    }

    @Test
    fun `native bridge stores values per module`() {
        val app = RuntimeEnvironment.getApplication()
        val host = AiHost(app) { com.moduleforge.app.data.LlmSettings() }
        val bridgeA = NativeBridge(app, "module-a", host, isForeground = { true }) {}
        val bridgeB = NativeBridge(app, "module-b", host, isForeground = { true }) {}

        bridgeA.setItem("count", "3")
        bridgeB.setItem("count", "9")

        assertEquals("3", bridgeA.getItem("count"))
        assertEquals("9", bridgeB.getItem("count"))
        assertTrue(bridgeA.keys().contains("count"))

        bridgeA.removeItem("count")
        assertNull(bridgeA.getItem("count"))
        assertEquals("9", bridgeB.getItem("count"))
        assertEquals("module-a", bridgeA.moduleId())
    }
}
