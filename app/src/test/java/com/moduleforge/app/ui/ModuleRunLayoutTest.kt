package com.moduleforge.app.ui

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.Module
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class ModuleRunLayoutTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `webview fills the visible area below the app bar`() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = File(app.filesDir, "run-layout").apply { mkdirs() }
        File(dir, "index.html").writeText("<!DOCTYPE html><html><body><h1>hi</h1></body></html>")
        val module = Module(
            id = "layout-1",
            name = "布局测试",
            description = "",
            requirement = "",
            createdAt = 1L,
            updatedAt = 1L,
        )

        composeRule.setContent {
            ModuleForgeTheme {
                ModuleRunScreen(
                    module = module,
                    moduleDir = dir,
                    onBack = {},
                    onEditSource = {},
                    onRegenerate = {},
                    onOpenList = {},
                )
            }
        }
        composeRule.waitForIdle()

        val root = composeRule.activity.window.decorView as ViewGroup
        val webView = findWebView(root)
        assertNotNull("页面里应当有 WebView", webView)

        val rootHeight = root.height
        // Robolectric 的 WebView 没有实现 onMeasure，量它所在的 Compose 容器即可
        val containerHeight = (webView!!.parent as View).height
        // 窗口 891dp、密度 2.0 → 1782px；顶栏 64dp → 128px，可见区域 1654px
        assertEquals(1782, rootHeight)
        assertEquals(1654, containerHeight)
        assertEquals(128, rootHeight - containerHeight)
        // 底部不能留原生间隔：WebView 容器必须一直铺到窗口底部
        assertEquals(root.bottom, (webView.parent as View).bottom)

        val settings = webView.settings
        assertTrue(settings.useWideViewPort)
        assertFalse(settings.loadWithOverviewMode)
        assertFalse(settings.supportZoom())
        assertFalse("模块音视频需要无需手势自动播放", settings.mediaPlaybackRequiresUserGesture)
        assertEquals(
            android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE,
            settings.mixedContentMode,
        )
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
