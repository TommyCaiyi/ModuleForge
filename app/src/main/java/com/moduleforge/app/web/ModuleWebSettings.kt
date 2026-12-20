package com.moduleforge.app.web

import android.webkit.WebSettings

/**
 * 两条 WebView 运行路径共用的媒体设置，避免 BareModuleActivity 与 ModuleRunScreen 行为漂移。
 *
 * - mediaPlaybackRequiresUserGesture=false：模块内的 <audio>/<video> 与 speechSynthesis
 *   可以在用户没有再次点击的情况下播放；
 * - MIXED_CONTENT_COMPATIBILITY_MODE：允许 https 页面加载被动混合内容（音频/视频/图片），
 *   主动脚本仍被拦截；http 外链仍由 WebNetworkPolicy 统一阻断，不会绕过只允许 https 的策略。
 */
object ModuleWebSettings {

    fun applyMedia(settings: WebSettings) {
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    }
}
