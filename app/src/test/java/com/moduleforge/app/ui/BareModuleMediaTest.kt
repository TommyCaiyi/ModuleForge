package com.moduleforge.app.ui

import android.app.Application
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** 默认运行路径 BareModuleActivity 的媒体设置必须与 Compose 路径一致。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class BareModuleMediaTest {

    @Test
    fun `bare webview enables autoplay and passive mixed content`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        // 裸页只允许打开模块根目录（filesDir/modules）下的子目录，测试目录必须符合这一约束
        val dir = File(File(app.filesDir, "modules"), "bare-media").apply { mkdirs() }
        File(dir, "index.html").writeText("<!DOCTYPE html><html><head></head><body>hi</body></html>")
        val intent = Intent(app, BareModuleActivity::class.java).apply {
            putExtra(BareModuleActivity.EXTRA_DIR, dir.absolutePath)
            putExtra(BareModuleActivity.EXTRA_MODULE_ID, "bare-media")
            putExtra(BareModuleActivity.EXTRA_TITLE, "媒体测试")
        }

        val activity = Robolectric.buildActivity(BareModuleActivity::class.java, intent).setup().get()
        val webView = findWebView(activity.window.decorView as ViewGroup)
        assertNotNull("裸页里应当有 WebView", webView)

        val settings = webView!!.settings
        assertFalse(settings.mediaPlaybackRequiresUserGesture)
        assertEquals(
            WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE,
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
