package com.moduleforge.app.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.moduleforge.app.web.AiHost
import com.moduleforge.app.web.FullscreenVideoHost
import com.moduleforge.app.web.HostProbe
import com.moduleforge.app.web.HtmlPipeline
import com.moduleforge.app.web.MediaBridge
import com.moduleforge.app.web.MediaHost
import com.moduleforge.app.web.ModuleMediaRuntime
import com.moduleforge.app.web.ModuleWebHost
import com.moduleforge.app.web.NativeBridge
import com.moduleforge.app.web.RenderSession
import com.moduleforge.app.web.SaveRequest
import com.moduleforge.app.web.TtsBridge
import com.moduleforge.app.web.TtsHost
import com.moduleforge.app.web.ViewportShim
import com.moduleforge.app.web.WebNetworkPolicy
import com.moduleforge.app.web.WebViewThread
import org.json.JSONObject
import java.io.File

/**
 * 回退运行链路（Compose 运行页）的 WebView 装配。
 *
 * 从 `ModuleRunScreen.kt` 拆出，避免单文件继续膨胀；基础能力仍全部走 [ModuleWebHost]，
 * 与默认链路（`BareModuleActivity`）共用同一套设置、注入与网络策略，这里只多挂诊断脚本。
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun buildRunWebView(
    context: android.content.Context,
    moduleId: String,
    moduleDir: File,
    startUrl: String,
    aiHost: AiHost,
    onBlocked: () -> Unit,
    onDialog: (JsDialogRequest) -> Unit,
    onFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean,
    onWebPermission: (PermissionRequest) -> Unit,
    onGeolocation: (String, GeolocationPermissions.Callback) -> Unit,
    onSaveRequest: (SaveRequest) -> Unit,
    onSaveError: (String, String) -> Unit,
    onDownload: (String, String?, String) -> Unit,
    onCreated: (WebView) -> Unit,
    onRuntimeCreated: (ModuleMediaRuntime) -> Unit = {},
    onPageSettled: () -> Unit,
    onPageCommitted: () -> Unit,
    renderSession: RenderSession,
    pureMode: Boolean,
    onConsole: (level: Int, source: String, line: Int, message: String) -> Unit,
    onNativeEvent: (kind: String, detail: String) -> Unit,
    onWebViewInfo: (String) -> Unit,
): WebView {
    val assetLoader = ModuleWebHost.assetLoader(context, moduleDir)

    val webView = WebView(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        settings.apply {
            // 与默认链路（BareModuleActivity）共用同一套能力设置
            ModuleWebHost.applySettings(this)
            cacheMode = WebSettings.LOAD_NO_CACHE
            textZoom = 100
        }
        // 注入名不能叫 native：Java 对象上无法安全挂纯 JS 的 ai()，
        // 由 BridgeShell 建一个普通 JS 对象对外提供 window.native
        if (!pureMode) {
            addJavascriptInterface(
                NativeBridge(
                    context = context,
                    moduleId = moduleId,
                    aiHost = aiHost,
                    // 只有 App 在前台且这个 WebView 拿到焦点时才允许读剪贴板
                    isForeground = { hasWindowFocus() },
                    evaluate = { js -> WebViewThread.evaluate(this, js) },
                    onSaveRequest = onSaveRequest,
                    onSaveError = onSaveError,
                ),
                "__mfNativeRaw",
            )
        }
        val runtime = ModuleMediaRuntime(
            tts = TtsHost(context) { js -> WebViewThread.evaluate(this, js) },
            media = MediaHost(context) { js -> WebViewThread.evaluate(this, js) },
            fullscreen = FullscreenVideoHost(context),
        )
        onRuntimeCreated(runtime)
        if (!pureMode) {
            addJavascriptInterface(runtime.tts, TtsBridge.JS_INTERFACE)
            addJavascriptInterface(runtime.media, MediaBridge.JS_INTERFACE)
        }

        setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            onDownload(url, contentDisposition, mimeType.orEmpty())
        }

        webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                runtime.fullscreen.show(view, callback)
            }

            override fun onHideCustomView() {
                runtime.fullscreen.hide()
            }

            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                val level = when (message.messageLevel()) {
                    ConsoleMessage.MessageLevel.ERROR -> 2
                    ConsoleMessage.MessageLevel.WARNING -> 1
                    else -> 0
                }
                val source = message.sourceId().orEmpty()
                val text = message.message().orEmpty()
                onConsole(level, source, message.lineNumber(), text)
                val logText = "控制台：$text ($source:${message.lineNumber()})"
                val js = "window.__mfLogs&&window.__mfLogs.push({t:Date.now(),l:$level," +
                    "m:${JSONObject.quote(logText.take(500))},s:'webkit',n:${message.lineNumber()}});"
                WebViewThread.evaluate(this@apply, js)
                return true
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean = onFileChooser(filePathCallback, fileChooserParams)

            override fun onPermissionRequest(request: PermissionRequest) {
                onWebPermission(request)
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback,
            ) {
                onGeolocation(origin, callback)
            }

            override fun onJsAlert(
                view: WebView,
                url: String,
                message: String,
                result: JsResult,
            ): Boolean {
                onDialog(
                    JsDialogRequest(message, JsDialogKind.ALERT) { _, _ -> result.confirm() }
                )
                return true
            }

            override fun onJsConfirm(
                view: WebView,
                url: String,
                message: String,
                result: JsResult,
            ): Boolean {
                onDialog(
                    JsDialogRequest(message, JsDialogKind.CONFIRM) { confirmed, _ ->
                        if (confirmed) result.confirm() else result.cancel()
                    }
                )
                return true
            }

            override fun onJsPrompt(
                view: WebView,
                url: String,
                message: String,
                defaultValue: String?,
                result: android.webkit.JsPromptResult,
            ): Boolean {
                onDialog(
                    JsDialogRequest(
                        message = message,
                        kind = JsDialogKind.PROMPT,
                        defaultValue = defaultValue.orEmpty(),
                    ) { confirmed, text ->
                        if (confirmed) result.confirm(text.orEmpty()) else result.cancel()
                    }
                )
                return true
            }
        }

        webViewClient = object : WebViewClient() {
            private fun pushLog(view: WebView, message: String, level: Int = 2) {
                val js = "window.__mfLogs&&window.__mfLogs.push({t:Date.now(),l:$level," +
                    "m:${JSONObject.quote(message.take(500))},s:'webkit',n:0});"
                WebViewThread.evaluate(view, js)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                val desc = runCatching { error.description?.toString().orEmpty() }.getOrDefault("")
                pushLog(view, "资源加载失败：${request.url} $desc")
                onNativeEvent("资源错误", "${request.url} $desc")
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse,
            ) {
                pushLog(view, "HTTP ${errorResponse.statusCode}：${request.url}")
                onNativeEvent("HTTP错误", "${errorResponse.statusCode} ${request.url}")
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                val url = request.url
                if (ModuleWebHost.isDocument(url)) {
                    val html = ModuleWebHost.readModuleHtml(moduleDir)
                    if (html != null) {
                        // 纯模式：一个字节都不注入，用来对照「是不是 App 注入把页面搞坏了」
                        val compatible = HtmlPipeline.patched(html, renderSession.strategy, pureMode)
                        return ModuleWebHost.documentResponse(compatible)
                    }
                    return assetLoader.shouldInterceptRequest(url)
                }
                return ModuleWebHost.resourceResponse(url, assetLoader)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                val url = request.url
                if (WebNetworkPolicy.allowNavigation(url.host)) return false
                onBlocked()
                return true
            }

            override fun onPageCommitVisible(view: WebView, url: String?) {
                // 宿主观测器：unhandledrejection / rAF 心跳，必须在页面脚本跑起来之前挂上
                HostProbe.install(view)
                if (!pureMode) ViewportShim.install(view)
                onPageCommitted()
            }

            override fun onPageFinished(view: WebView, url: String?) {
                // 有些内核 onPageCommitVisible 不回调，这里补一次（脚本本身幂等）
                HostProbe.install(view)
                if (!pureMode) ViewportShim.install(view)
                onPageSettled()
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail?,
            ): Boolean {
                Toast.makeText(context, "模块渲染进程崩溃，已退出本页", Toast.LENGTH_LONG).show()
                onNativeEvent("render", "didCrash=${detail?.didCrash()}")
                return true
            }
        }
        var lastWidth = 0
        var lastHeight = 0
        addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
            val width = right - left
            val height = bottom - top
            if (width != lastWidth || height != lastHeight) {
                onNativeEvent("size", "${lastWidth}x${lastHeight} → ${width}x${height}")
                if (width == 0 || height == 0) {
                    onNativeEvent("size", "尺寸归零，可能是合成器空帧的来源")
                }
                lastWidth = width
                lastHeight = height
                if (!pureMode) ViewportShim.install(v as WebView)
            }
        }
        // 等 WebView 拿到真实尺寸再加载，避免首帧用 0 高度视口排版（vh 会被算成 0）
        post {
            if (width > 0 && height > 0) {
                WebViewThread.run(this) { it.loadUrl(startUrl) }
            } else {
                val listener = object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(
                        v: View,
                        left: Int,
                        top: Int,
                        right: Int,
                        bottom: Int,
                        oldLeft: Int,
                        oldTop: Int,
                        oldRight: Int,
                        oldBottom: Int,
                    ) {
                        if (v.width > 0 && v.height > 0) {
                            v.removeOnLayoutChangeListener(this)
                            (v as? WebView)?.let { view ->
                                WebViewThread.run(view) { it.loadUrl(startUrl) }
                            }
                        }
                    }
                }
                addOnLayoutChangeListener(listener)
            }
        }
    }
    onCreated(webView)
    runCatching {
        val pkg = WebView.getCurrentWebViewPackage()
        onWebViewInfo(
            "UA=${WebSettings.getDefaultUserAgent(context)}\n" +
                "内核=${pkg?.packageName ?: "?"} ${pkg?.versionName ?: "?"}",
        )
    }
    return webView
}
