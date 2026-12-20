package com.moduleforge.app.web

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.widget.FrameLayout

/**
 * 模块内 <video> 全屏播放的宿主容器。
 *
 * WebChromeClient.onShowCustomView 只给一个 View 和回调，宿主必须自己把它铺满窗口、
 * 隐藏系统栏并允许横竖屏，退出时恢复原来的方向和系统栏。这里用 Activity 的 content
 * 根布局承载，Bare 与 Compose 两条路径共用。
 */
class FullscreenVideoHost(context: Context) {

    private val activity: Activity? = context.findActivity()
    private var container: FrameLayout? = null
    private var callback: WebChromeClient.CustomViewCallback? = null
    private var originalOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var originalSystemUi = 0

    fun show(view: View, callback: WebChromeClient.CustomViewCallback) {
        val host = activity ?: run {
            callback.onCustomViewHidden()
            return
        }
        if (container != null) {
            callback.onCustomViewHidden()
            return
        }
        val root = host.findViewById<ViewGroup>(android.R.id.content) ?: run {
            callback.onCustomViewHidden()
            return
        }
        this.callback = callback
        originalOrientation = host.requestedOrientation
        val decor = host.window.decorView
        originalSystemUi = decor.systemUiVisibility

        val frame = FrameLayout(host).apply {
            setBackgroundColor(Color.BLACK)
            addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        root.addView(
            frame,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        container = frame

        host.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        @Suppress("DEPRECATION")
        decor.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    fun hide() {
        val host = activity
        val frame = container ?: return
        container = null
        runCatching { (frame.parent as? ViewGroup)?.removeView(frame) }
        if (host != null) {
            host.requestedOrientation = originalOrientation
            @Suppress("DEPRECATION")
            host.window.decorView.systemUiVisibility = originalSystemUi
        }
        callback?.onCustomViewHidden()
        callback = null
    }

    fun release() {
        hide()
    }

    private fun Context.findActivity(): Activity? {
        var current: Context? = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return current as? Activity
    }
}

/** 一次模块运行持有的媒体能力，页面销毁时统一释放。 */
class ModuleMediaRuntime(
    val tts: TtsHost,
    val media: MediaHost,
    val fullscreen: FullscreenVideoHost,
) {
    fun pauseAll() {
        media.pauseAll()
        tts.cancel()
    }

    fun release() {
        pauseAll()
        tts.shutdown()
        media.release()
        fullscreen.release()
    }
}
