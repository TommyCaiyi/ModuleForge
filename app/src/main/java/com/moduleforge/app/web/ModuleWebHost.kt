package com.moduleforge.app.web

import android.net.Uri
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.File

/**
 * 两条 WebView 运行链路共用的装配逻辑。
 *
 * 默认链路是 [com.moduleforge.app.ui.BareModuleActivity]（独立 Activity + 裸 WebView），
 * 回退链路是 Compose 运行页；两者的容器不同，但「能力」必须是同一套：
 * 视口兼容、TTS、媒体/全屏、网络策略、错误处理与生命周期暂停都从这里取，
 * 避免以前那种「Bare 有、回退页没有」的能力漂移。
 *
 * 诊断型注入（RuntimeLog / GlWatch / RenderCompat / 探针）不属于模块能力，仍留在回退页内部。
 */
object ModuleWebHost {

    const val START_PATH = "/module/index.html"

    fun startUrl(): String = "https://" + WebNetworkPolicy.ASSET_HOST + START_PATH

    fun assetLoader(context: android.content.Context, moduleDir: File): WebViewAssetLoader =
        WebViewAssetLoader.Builder()
            .setDomain(WebNetworkPolicy.ASSET_HOST)
            .addPathHandler("/module/", WebViewAssetLoader.InternalStoragePathHandler(context, moduleDir))
            .build()

    /** 两条链路一致的基础设置；缓存策略/字号这类与容器相关的项由调用方另行设置。 */
    fun applySettings(settings: WebSettings) {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = true
        settings.setGeolocationEnabled(true)
        ModuleWebSettings.applyMedia(settings)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        // 默认 useWideViewPort=false 会忽略 <meta name="viewport">，
        // 布局视口可能与可见区域不一致，导致 100vh / fixed bottom 锚点跑偏。
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = false
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
    }

    /**
     * 运行所需的脚本注入（顺序固定）：视口契约 → 视口 meta → TTS → 媒体 → native 壳 → 文件 → AI。
     *
     * 视口契约（`--app-vh` / `--app-vw` / `--app-safe-bottom`）是生成提示词强制模块使用的接口，
     * 属于模块能力而不是诊断，因此和其余桥一样只在这一处注入，默认链路与回退链路自动一致。
     */
    fun inject(html: String): String = ViewportShim.inject(
        TtsBridge.inject(
            MediaBridge.inject(
                ClipboardBridge.inject(
                    BridgeShell.inject(
                        FileBridge.inject(
                            AiBridge.inject(HtmlViewport.ensureMeta(html)),
                        ),
                    ),
                ),
            ),
        ),
    )

    fun readModuleHtml(moduleDir: File): String? =
        runCatching { File(moduleDir, "index.html").readText() }.getOrNull()

    /**
     * 页面主文档：统一注入后返回；读不到文件时返回 null，交给 AssetLoader 走正常 404。
     */
    fun documentResponse(html: String): WebResourceResponse = WebResourceResponse(
        "text/html",
        "utf-8",
        ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)),
    ).apply { setResponseHeaders(mapOf("Cache-Control" to "no-store")) }

    /** 非文档子资源的统一处理：本地域 → AssetLoader，https → 放行，其余 → 空响应阻断。 */
    fun resourceResponse(url: Uri, loader: WebViewAssetLoader): WebResourceResponse? =
        when (WebNetworkPolicy.resourceAction(url.host, url.scheme)) {
            WebNetworkPolicy.ResourceAction.ALLOW -> null
            WebNetworkPolicy.ResourceAction.LOCAL -> loader.shouldInterceptRequest(url)
            WebNetworkPolicy.ResourceAction.BLOCK -> blockedResponse()
        }

    fun blockedResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    fun isDocument(url: Uri): Boolean = url.host == WebNetworkPolicy.ASSET_HOST && url.path == START_PATH
}
