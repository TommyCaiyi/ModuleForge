package com.moduleforge.app.web

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 音视频宿主：自动播放设置、媒体事件桥与退出暂停脚本。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MediaBridgeTest {

    @Test
    fun `media bridge reports play state and can pause everything`() {
        val script = MediaBridge.script()

        assertTrue(script.contains(MediaBridge.JS_INTERFACE))
        assertTrue(script.contains("onState(playing)"))
        assertTrue(script.contains("'audio,video'"))
        assertTrue(script.contains("__mfPauseMedia"))
        assertTrue(script.contains("pause()"))

        val pause = MediaBridge.pauseAllScript()
        assertTrue(pause.contains("audio,video"))
        assertTrue(pause.contains(".pause()"))
    }

    @Test
    fun `media settings allow autoplay and passive mixed content`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val webView = android.webkit.WebView(app)
        ModuleWebSettings.applyMedia(webView.settings)

        assertFalse(
            "音频/视频必须无需额外手势即可播放",
            webView.settings.mediaPlaybackRequiresUserGesture,
        )
        assertEquals(
            android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE,
            webView.settings.mixedContentMode,
        )
    }

    @Test
    fun `pause all asks the page to pause audio and video`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        var lastScript = ""
        val host = MediaHost(app) { script -> lastScript = script }

        host.pauseAll()

        assertTrue(lastScript.contains("audio,video"))
        assertTrue(lastScript.contains(".pause()"))
    }
}
