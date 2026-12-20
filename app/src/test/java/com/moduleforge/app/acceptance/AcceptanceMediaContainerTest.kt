package com.moduleforge.app.acceptance

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.webkit.WebChromeClient
import com.moduleforge.app.web.FullscreenVideoHost
import com.moduleforge.app.web.MediaBridge
import com.moduleforge.app.web.MediaHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 独立验收补充：音视频宿主容器配置（全屏容器、音频焦点、退出暂停）。
 *
 * 真机上的出声与真实全屏渲染无法在沙箱内验证；这里验证的是宿主侧可观测的配置与调用。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AcceptanceMediaContainerTest {

    @Test
    fun `media host requests audio focus while playing and releases with pause script`() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val scripts = mutableListOf<String>()
        val host = MediaHost(app) { scripts.add(it) }

        host.onState(1)
        val request = shadowOf(audioManager).lastAudioFocusRequest
        assertNotNull("页面有媒体在播放时必须申请音频焦点", request)

        host.pauseAll()
        assertTrue("暂停时必须向页面下发暂停全部音视频的脚本", scripts.isNotEmpty())
        assertEquals(MediaBridge.pauseAllScript(), scripts.last())
    }

    @Test
    fun `fullscreen video host fills the content view and restores state on hide`() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val originalOrientation = activity.requestedOrientation
        val host = FullscreenVideoHost(activity)
        val video = TextView(activity).apply { text = "video" }
        var hidden = 0
        val callback = object : WebChromeClient.CustomViewCallback {
            override fun onCustomViewHidden() {
                hidden++
            }
        }

        host.show(video, callback)

        assertEquals("容器应铺满内容区", 1, content.childCount)
        val frame = content.getChildAt(0) as ViewGroup
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, frame.layoutParams.width)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, frame.layoutParams.height)
        assertEquals("视频 View 必须挂进容器", 1, frame.childCount)
        assertEquals(View.VISIBLE, frame.visibility)
        assertTrue("全屏时应允许传感器旋转", activity.requestedOrientation != originalOrientation)
        assertEquals("自定义 View 回调不能提前触发", 0, hidden)

        host.hide()

        assertEquals("退出全屏应移除容器", 0, content.childCount)
        assertEquals("退出全屏应恢复原方向", originalOrientation, activity.requestedOrientation)
        assertEquals("退出全屏应回调页面", 1, hidden)
    }

    @Test
    fun `media pause script covers both audio and video`() {
        val script = MediaBridge.pauseAllScript()
        assertTrue(script.contains("audio"))
        assertTrue(script.contains("video"))
        assertTrue(script.contains("pause"))
    }
}
