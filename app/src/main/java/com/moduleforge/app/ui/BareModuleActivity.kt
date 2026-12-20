package com.moduleforge.app.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.TouchDelegate
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.moduleforge.app.R
import com.moduleforge.app.web.AiBridge
import com.moduleforge.app.web.AiHost
import com.moduleforge.app.web.DownloadHost
import com.moduleforge.app.web.FileChooserHost
import com.moduleforge.app.web.MediaBridge
import com.moduleforge.app.web.MediaHost
import com.moduleforge.app.web.MediaPermissions
import com.moduleforge.app.web.ModuleMediaRuntime
import com.moduleforge.app.web.ModuleWebHost
import com.moduleforge.app.web.RevealPlan
import com.moduleforge.app.web.RevealScript
import com.moduleforge.app.web.ScreenCapture
import com.moduleforge.app.web.NativeBridge
import com.moduleforge.app.web.SaveQueue
import com.moduleforge.app.web.SaveRequest
import com.moduleforge.app.web.TtsBridge
import com.moduleforge.app.web.TtsHost
import com.moduleforge.app.web.WebNetworkPolicy
import com.moduleforge.app.web.WebViewThread
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 模块运行页（默认路径）：独立全屏 Activity + 裸 WebView。
 *
 * 为什么不用 Compose 的 AndroidView：模块在浏览器里能跑、在 App 里只出一片背景色，
 * 差异只可能来自容器这一层（Compose 的图层、裁剪、合成）。这里用最贴近手机浏览器的结构承载：
 * 一个 Activity、一个铺满窗口的 WebView。模块能力（含视口契约 `--app-vh`）全部来自
 * [com.moduleforge.app.web.ModuleWebHost]，与回退链路完全同一套；这里不注入任何诊断脚本
 * （RuntimeLog / RenderCompat / 探针）。
 *
 * 必须保留的能力（都在这一层重新接上）：
 * - `window.native.ai` 流式 + 多模态（AiBridge + NativeBridge + AiHost）
 * - `native.saveFile` 与下载（DownloadHost + SAF）
 * - `<input type="file">`（含拍照）、摄像头/麦克风权限、定位权限
 * - 返回键走 WebView 回退栈
 *
 * 页面就绪后无条件做一次「解封」：结束停在起始帧的 CSS 动画、把 opacity≈0 的祖先置 1、
 * 清掉把内容移出可视区的 clip-path / transform / visibility。它只动运行期样式，
 * 不写回模块文件；正常页面没有这些异常值，实测解封前后像素完全一致。
 *
 * 交付要求：界面上不出现任何诊断信息。右上角只有一个「菜单」入口（新的 warn/error 显示圆点），
 * 菜单与日志都在顶栏下方就地展开（卡片式，不开弹窗），菜单项为改需求 / 源码 / 日志 / 刷新 / 返回；
 * 「返回」回模块列表页，系统返回键仍走 WebView 回退栈。
 */
class BareModuleActivity : Activity() {

    companion object {
        const val EXTRA_DIR = "module_dir"
        const val EXTRA_MODULE_ID = "module_id"
        const val EXTRA_TITLE = "module_title"
        const val EXTRA_FAILED = "load_failed"

        /** 菜单里「改需求」与「源码」需要回到外层页面，这里只把动作带回去。 */
        const val EXTRA_ACTION = "menu_action"
        const val ACTION_REGENERATE = "regenerate"
        const val ACTION_SOURCE = "source"
        /** 「返回」直接回模块列表页，不再走页面内回退栈。 */
        const val ACTION_BACK = "back_to_list"
    }

    private lateinit var webView: WebView
    private lateinit var root: FrameLayout
    private lateinit var badge: View
    private lateinit var menuButton: ImageView
    private lateinit var downloadHost: DownloadHost
    private lateinit var fileChooserHost: FileChooserHost
    private lateinit var aiHost: AiHost
    private var mediaRuntime: ModuleMediaRuntime? = null

    /** 就地展开的面板（菜单或日志），同一时刻只有一个；它是页面内容的一部分，不是弹窗。 */
    private var panel: View? = null
    private var panelScrim: View? = null
    /** 菜单按钮布局完成后的真实矩形（父容器坐标系），面板锚点只用它。 */
    private val menuBounds = Rect()
    private val logs = mutableListOf<LogItem>()
    private var unseen = 0
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCameraUri: Uri? = null
    /** 同一时刻只有一个保存对话框，其余请求排队（见 [SaveQueue]），不再互相覆盖。 */
    private var pendingSave: SaveRequest? = null
    private val saveQueue = SaveQueue()
    private var saving = false
    /** 写文件不占主线程：大文件保存后 UI 不会掉帧。 */
    private val saveExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var pendingPermission: PermissionRequest? = null
    private var pendingGeo: GeolocationPermissions.Callback? = null
    private var pendingGeoOrigin: String? = null
    private var loadFailed = false
    private var startUrl = ""

    private val dir: File by lazy { File(intent.getStringExtra(EXTRA_DIR) ?: "") }
    private val moduleId: String by lazy { intent.getStringExtra(EXTRA_MODULE_ID).orEmpty() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rootDir = File(filesDir, "modules").canonicalFile
        val canonical = runCatching { dir.canonicalFile }.getOrNull()
        // 目录参数来自外层导航，仍复核一次：只允许打开模块根目录下的子目录
        if (canonical == null || !canonical.isDirectory ||
            !canonical.path.startsWith(rootDir.path + File.separator)
        ) {
            failBack("模块目录不存在")
            return
        }
        downloadHost = DownloadHost(this, canonical, WebNetworkPolicy.ASSET_HOST)
        fileChooserHost = FileChooserHost(this)
        // 进程级单例：加密存储不可用时内存态与设置页共享，且不会每次调用都重开 Keystore
        aiHost = AiHost(applicationContext) { com.moduleforge.app.data.SettingsStore.get(this).settings }
        buildUi()
        load(canonical)
    }

    // 本页就是 WebView 宿主，JavaScript 是模块运行的功能本体（与 ModuleRunScreen 同一约定）
    @SuppressLint("SetJavaScriptEnabled")
    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        webView = WebView(this).apply {
            // 与回退链路（ModuleRunScreen）共用同一套设置，避免能力漂移
            ModuleWebHost.applySettings(settings)
            setBackgroundColor(Color.WHITE)
        }
        root.addView(webView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // 右上角菜单入口：24dp 图标贴在距顶 8dp / 距右 8dp 的角上，
        // 点击热区用 TouchDelegate 扩到 48dp（不改变按钮本身的布局边界，面板锚点才准）
        menuButton = ImageView(this).apply {
            setImageResource(R.drawable.ic_run_menu)
            setColorFilter(Color.argb(150, 40, 44, 52))
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "模块菜单"
            setOnClickListener { toggleMenuPanel() }
        }
        val buttonParams = FrameLayout.LayoutParams(dp(24), dp(24)).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = dp(8)
            rightMargin = dp(8)
        }
        root.addView(menuButton, buttonParams)
        menuButton.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            // 每次布局完成都刷新锚点矩形与点击热区，面板不会再用到旧尺寸
            menuBounds.set(left, top, right, bottom)
            updateMenuTouchTarget()
        }
        badge = View(this).apply {
            setBackgroundColor(Color.rgb(229, 72, 77))
            visibility = View.GONE
            contentDescription = "有新日志"
            setOnClickListener { showLogsPanel() }
        }
        val dot = dp(9)
        root.addView(badge, FrameLayout.LayoutParams(dot, dot).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = dp(4)
            rightMargin = dp(4)
        })
        setContentView(root)
    }

    private fun load(moduleDir: File) {
        val assetLoader = ModuleWebHost.assetLoader(this, moduleDir)

        webView.addJavascriptInterface(
            NativeBridge(
                context = this,
                moduleId = moduleId,
                aiHost = aiHost,
                // 只有 App 在前台且这个 WebView 拿到焦点时才允许读剪贴板
                isForeground = { webView.hasWindowFocus() },
                evaluate = { js -> WebViewThread.evaluate(webView, js) },
                onSaveRequest = { request -> enqueueSave(request) },
                onSaveError = { id, reason -> log("保存失败（$id）：$reason", 2) },
            ),
            "__mfNativeRaw",
        )
        val runtime = ModuleMediaRuntime(
            tts = TtsHost(this) { js -> WebViewThread.evaluate(webView, js) },
            media = MediaHost(this) { js -> WebViewThread.evaluate(webView, js) },
            fullscreen = com.moduleforge.app.web.FullscreenVideoHost(this),
        )
        mediaRuntime = runtime
        webView.addJavascriptInterface(runtime.tts, TtsBridge.JS_INTERFACE)
        webView.addJavascriptInterface(runtime.media, MediaBridge.JS_INTERFACE)
        webView.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            runCatching { handleDownload(url, contentDisposition, mimeType.orEmpty()) }
                .onFailure { log("下载失败：${it.message ?: "未知"}", 2) }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                mediaRuntime?.fullscreen?.show(view, callback)
            }

            override fun onHideCustomView() {
                mediaRuntime?.fullscreen?.hide()
            }

            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                val level = message.messageLevel()
                if (level == ConsoleMessage.MessageLevel.ERROR || level == ConsoleMessage.MessageLevel.WARNING) {
                    val source = message.sourceId().orEmpty().let { id ->
                        when {
                            id.isBlank() -> ""
                            message.lineNumber() > 0 -> id + ":" + message.lineNumber()
                            else -> id
                        }
                    }
                    log(
                        message.message().orEmpty(),
                        if (level == ConsoleMessage.MessageLevel.ERROR) 2 else 1,
                        source,
                    )
                }
                return true
            }

            override fun onShowFileChooser(
                view: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ): Boolean {
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = filePathCallback
                val request = runCatching { fileChooserHost.build(params) }.getOrNull()
                if (request == null) {
                    filePathCallback.onReceiveValue(null)
                    pendingFileCallback = null
                    return false
                }
                pendingCameraUri = request.cameraUri
                return runCatching {
                    @Suppress("DEPRECATION")
                    startActivityForResult(request.intent, REQ_FILE)
                    true
                }.getOrElse {
                    filePathCallback.onReceiveValue(null)
                    pendingFileCallback = null
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                val needed = MediaPermissions.androidPermissionsFor(request.resources)
                val missing = needed.filter {
                    checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
                }
                if (missing.isEmpty()) {
                    request.grant(request.resources)
                } else {
                    pendingPermission = request
                    requestPermissions(missing.toTypedArray(), REQ_MEDIA)
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback,
            ) {
                val granted = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
                if (granted) {
                    callback.invoke(origin, true, false)
                } else {
                    pendingGeo = callback
                    pendingGeoOrigin = origin
                    requestPermissions(MediaPermissions.locationPermissions(), REQ_GEO)
                }
            }

            override fun onJsAlert(view: WebView, url: String?, message: String?, result: android.webkit.JsResult?): Boolean {
                AlertDialog.Builder(this@BareModuleActivity)
                    .setMessage(message.orEmpty())
                    .setPositiveButton("知道了") { _, _ -> result?.confirm() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }

            override fun onJsConfirm(view: WebView, url: String?, message: String?, result: android.webkit.JsResult?): Boolean {
                AlertDialog.Builder(this@BareModuleActivity)
                    .setMessage(message.orEmpty())
                    .setPositiveButton("确定") { _, _ -> result?.confirm() }
                    .setNegativeButton("取消") { _, _ -> result?.cancel() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }

            override fun onJsPrompt(
                view: WebView,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: android.webkit.JsPromptResult?,
            ): Boolean {
                val input = EditText(this@BareModuleActivity).apply {
                    setText(defaultValue.orEmpty())
                    setSingleLine()
                }
                AlertDialog.Builder(this@BareModuleActivity)
                    .setMessage(message.orEmpty())
                    .setView(input)
                    .setPositiveButton("确定") { _, _ -> result?.confirm(input.text.toString()) }
                    .setNegativeButton("取消") { _, _ -> result?.cancel() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (ModuleWebHost.isDocument(url)) {
                    val raw = ModuleWebHost.readModuleHtml(moduleDir)
                    // 只注入模块能力（视口契约 + AI / 文件 / 语音 / 媒体 / native 对象），不注入诊断或渲染兼容脚本
                    if (raw != null) return ModuleWebHost.documentResponse(ModuleWebHost.inject(raw))
                    return assetLoader.shouldInterceptRequest(url)
                }
                return ModuleWebHost.resourceResponse(url, assetLoader)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (WebNetworkPolicy.allowNavigation(url.host)) return false
                return true
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError,
            ) {
                if (request.isForMainFrame) {
                    loadFailed = true
                    log("页面加载失败：${error.description}（${request.url}）", 2)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (loadFailed) {
                    failBack("模块页面加载失败")
                    return
                }
                // 页面就绪后先量一次像素；只有「整块同色」才解封 ——
                // 能跑的页面一律不动（实测无条件解封会把正常的 3D 页面改坏）。
                view.postDelayed({ unsealIfBlank() }, 1200)
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: android.webkit.RenderProcessGoneDetail?,
            ): Boolean {
                failBack("渲染进程崩溃")
                return true
            }
        }

        startUrl = ModuleWebHost.startUrl()
        webView.loadUrl(startUrl)
    }

    /** 只有屏幕确实没有内容时才解封：只改运行期样式与动画状态，不改模块文件。 */
    private fun unsealIfBlank() {
        ScreenCapture.capture(webView) { shot ->
            val stats = shot.bitmap?.let { ScreenCapture.stats(it) }
            if (!RevealPlan.autoApply(stats)) return@capture
            WebViewThread.evaluate(webView, RevealScript.buildAll()) {
                webView.postDelayed({
                    ScreenCapture.capture(webView) { after ->
                        val fixed = after.bitmap?.let { ScreenCapture.stats(it) }
                        if (fixed == null || fixed.noPicture) {
                            log("页面没有渲染出内容", 2)
                        }
                    }
                }, 700)
            }
        }
    }

    /** 下载统一走 SAF：data URL / blob / 本地 asset 都能变成字节，外链明确拒绝。 */
    private fun handleDownload(url: String, disposition: String?, mime: String) {
        val id = "dl_" + System.currentTimeMillis()
        when {
            url.startsWith("data:", ignoreCase = true) -> {
                val decoded = downloadHost.decodeDataUrl(url)
                if (decoded == null) {
                    reportSave(id, false, "文件数据无法解析")
                    return
                }
                enqueueSave(
                    SaveRequest(
                        id = id,
                        fileName = downloadHost.sanitizeName(
                            downloadHost.fileNameFromDisposition(disposition),
                            mime = decoded.first,
                        ),
                        mime = decoded.first,
                        bytes = decoded.second,
                    )
                )
            }
            url.startsWith("blob:", ignoreCase = true) -> {
                WebViewThread.evaluate(
                    webView,
                    "window.__mfDownloadBlob && window.__mfDownloadBlob(" +
                        org.json.JSONObject.quote(id) + ", " + org.json.JSONObject.quote(url) + ")",
                )
            }
            downloadHost.isExternalRemote(url) -> {
                reportSave(id, false, "模块内暂不支持下载外链文件")
            }
            else -> {
                val local = downloadHost.resolveAsset(url)
                if (local == null) {
                    reportSave(id, false, "下载失败：无法读取该文件")
                } else {
                    enqueueSave(
                        SaveRequest(
                            id = id,
                            fileName = downloadHost.sanitizeName(local.first, mime = mime),
                            mime = mime.ifBlank { downloadHost.mimeFromName(local.first) },
                            bytes = local.second,
                        )
                    )
                }
            }
        }
    }

    private fun reportSave(id: String, ok: Boolean, message: String) {
        WebViewThread.evaluate(
            webView,
            "window.__mfSaveDone && window.__mfSaveDone(" + org.json.JSONObject.quote(id) + ", " +
                ok + ", " + org.json.JSONObject.quote(message) + ")",
        )
        log(message, if (ok) 1 else 2)
    }

    /** 保存请求入队：同一时刻只弹一个 SAF 对话框，其余排队等待。 */
    private fun enqueueSave(request: SaveRequest) {
        if (!saveQueue.add(request)) {
            reportSave(request.id, false, "同时保存的文件太多，请稍后重试")
            return
        }
        launchNextSave()
    }

    private fun launchNextSave() {
        if (saving) return
        val next = saveQueue.take() ?: return
        saving = true
        pendingSave = next
        runCatching {
            startActivityForResult(createSaveIntent(next.fileName, next.mime), REQ_SAVE)
        }.onFailure {
            saving = false
            pendingSave = null
            reportSave(next.id, false, "无法打开保存对话框：${it.message ?: "未知"}")
            launchNextSave()
        }
    }

    private fun createSaveIntent(name: String, mime: String): Intent {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = mime.ifBlank { "application/octet-stream" }
        intent.putExtra(Intent.EXTRA_TITLE, name.ifBlank { "download" })
        return intent
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_FILE -> {
                val uris = fileChooserHost.resultUris(resultCode, data, pendingCameraUri)
                pendingFileCallback?.onReceiveValue(uris)
                pendingFileCallback = null
                pendingCameraUri = null
            }
            REQ_SAVE -> {
                val request = pendingSave
                pendingSave = null
                val uri = if (resultCode == RESULT_OK) data?.data else null
                if (request == null) {
                    saving = false
                    launchNextSave()
                    return
                }
                if (uri == null) {
                    reportSave(request.id, false, "已取消")
                    saving = false
                    launchNextSave()
                    return
                }
                // 写文件放到后台线程，完成后回主线程回报结果并推进队列
                saveExecutor.execute {
                    val error = runCatching { downloadHost.write(uri, request.bytes) }.exceptionOrNull()
                    runOnUiThread {
                        if (error == null) {
                            reportSave(request.id, true, "已保存「" + request.fileName + "」")
                        } else {
                            reportSave(request.id, false, "保存失败：" + (error.message ?: "无法写入"))
                        }
                        saving = false
                        launchNextSave()
                    }
                }
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        when (requestCode) {
            REQ_MEDIA -> {
                val request = pendingPermission
                pendingPermission = null
                if (request != null) {
                    if (granted) request.grant(request.resources) else request.deny()
                }
            }
            REQ_GEO -> {
                val callback = pendingGeo
                val origin = pendingGeoOrigin.orEmpty()
                pendingGeo = null
                pendingGeoOrigin = null
                callback?.invoke(origin, granted, false)
            }
        }
    }

    private fun log(message: String, level: Int, source: String = "") {
        if (message.isBlank()) return
        val item = LogItem(
            timeMs = System.currentTimeMillis(),
            level = if (level >= 2) 2 else 1,
            message = message.trim().take(300),
            source = source,
        )
        runOnUiThread {
            logs += item
            if (logs.size > 200) logs.removeAt(0)
            if (panel?.tag == TAG_LOG_PANEL) {
                // 日志面板开着时即时刷新，用户不用关掉再打开
                showLogsPanel()
            } else {
                unseen++
                badge.visibility = View.VISIBLE
            }
        }
    }

    /** 右上角菜单：改需求 / 源码 / 日志 / 刷新 / 返回，与 Compose 运行页共用 [RunMenu] 的定义。 */
    private fun toggleMenuPanel() {
        if (panel?.tag == TAG_MENU_PANEL) {
            closePanel()
            return
        }
        showMenuPanel()
    }

    /**
     * 菜单锚在菜单按钮正下方、右边缘与按钮右边缘对齐：白底卡片、18dp 圆角、图标 + 文案的行式布局，
     * 宽度严格等于内容宽度（靠 WRAP_CONTENT 撑开，不设下限也不铺满）；不使用 Dialog 浮层。
     */
    private fun showMenuPanel() {
        closePanel()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground()
            elevation = dp(6).toFloat()
            setPadding(0, dp(4), 0, dp(4))
            tag = TAG_MENU_PANEL
        }
        RunMenu.actions.forEach { (action, label) ->
            card.addView(menuRow(action, label), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        // 以按钮布局完成后的真实边界为锚点：下沿 + 8dp、右边缘严格重合。
        val anchor = menuAnchor()
        val topMargin = anchor.bottom + dp(8)
        val rightMargin = root.width - anchor.right
        showPanel(
            card,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.END
                this.topMargin = topMargin
                this.rightMargin = rightMargin
            },
        )
    }

    /** 按钮真实边界；布局尚未跑过时退回设计值（24dp 图标在距顶 8dp、距右 8dp）。 */
    private fun menuAnchor(): Rect {
        if (!menuBounds.isEmpty) return Rect(menuBounds)
        val width = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val left = width - dp(8) - dp(24)
        return Rect(left, dp(8), width - dp(8), dp(8) + dp(24))
    }

    /** 点击热区 48dp，锚在图标右上角向左下扩，不改变按钮布局边界。 */
    private fun updateMenuTouchTarget() {
        if (menuBounds.isEmpty) return
        val size = dp(48)
        val hit = Rect(
            menuBounds.right - size,
            menuBounds.top,
            menuBounds.right,
            menuBounds.top + size,
        )
        root.touchDelegate = TouchDelegate(hit, menuButton)
    }

    private fun menuRow(action: RunMenuAction, label: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(46)
            setPadding(dp(16), 0, dp(16), 0)
            tag = "run-menu-" + action.name.lowercase()
            isClickable = true
            setOnClickListener { handleMenuAction(action) }
        }
        row.addView(ImageView(this).apply {
            setImageResource(menuIcon(action))
            setColorFilter(MUTED)
        }, LinearLayout.LayoutParams(dp(18), dp(18)))
        row.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(INK)
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(12) })
        if (action == RunMenuAction.LOGS && unseen > 0) {
            row.addView(
                View(this).apply { background = circleBackground(ERROR_RED) },
                LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                    leftMargin = dp(8)
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
        }
        return row
    }

    private fun handleMenuAction(action: RunMenuAction) {
        when (action) {
            RunMenuAction.REGENERATE -> finishWithAction(ACTION_REGENERATE)
            RunMenuAction.SOURCE -> finishWithAction(ACTION_SOURCE)
            RunMenuAction.LOGS -> showLogsPanel()
            RunMenuAction.RELOAD -> {
                closePanel()
                webView.loadUrl(startUrl)
            }
            RunMenuAction.BACK -> finishWithAction(ACTION_BACK)
        }
    }

    /** 带着菜单动作关页：外层（Compose 导航栈）据此打开改需求页、源码页或模块列表页。 */
    private fun finishWithAction(action: String) {
        if (isFinishing) return
        setResult(RESULT_OK, Intent().putExtra(EXTRA_ACTION, action))
        finish()
    }

    /** 日志同样是页面内展开的卡片：标题 + 条数 + 清空，每条一块浅色圆角条目。 */
    private fun showLogsPanel() {
        unseen = 0
        badge.visibility = View.GONE
        closePanel()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground()
            elevation = dp(6).toFloat()
            setPadding(dp(16), dp(12), dp(8), dp(12))
            tag = TAG_LOG_PANEL
        }
        card.addView(logHeader(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (logs.isEmpty()) {
            card.addView(TextView(this).apply {
                text = "运行正常，没有警告或错误"
                textSize = 12f
                setTextColor(MUTED)
                setPadding(0, dp(10), 0, dp(6))
            })
        } else {
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            logs.asReversed().forEachIndexed { index, item ->
                if (index > 0) {
                    list.addView(View(this), LinearLayout.LayoutParams(MATCH_PARENT, dp(8)))
                }
                list.addView(logEntry(item))
            }
            card.addView(
                CappedScrollView(this, dp(320)).apply {
                    addView(list)
                    setPadding(0, dp(8), dp(8), 0)
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
        }
        val margin = dp(12)
        val width = resources.displayMetrics.widthPixels - margin * 2
        // 日志面板与菜单用同一个锚点：按钮下沿 + 8dp
        val topMargin = menuAnchor().bottom + dp(8)
        showPanel(
            card,
            FrameLayout.LayoutParams(width, WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.END
                this.topMargin = topMargin
                rightMargin = margin
            },
        )
    }

    private fun logHeader(): View {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_run_logs)
            setColorFilter(MUTED)
        }, LinearLayout.LayoutParams(dp(18), dp(18)))
        header.addView(TextView(this).apply {
            text = "运行日志"
            textSize = 16f
            setTextColor(INK)
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(10) })
        if (logs.isNotEmpty()) {
            header.addView(TextView(this).apply {
                text = logs.size.toString() + " 条"
                textSize = 11f
                setTextColor(MUTED)
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(8) })
        }
        header.addView(View(this), LinearLayout.LayoutParams(0, dp(1), 1f))
        if (logs.isNotEmpty()) {
            header.addView(TextView(this).apply {
                text = "清空"
                textSize = 13f
                setTextColor(PRIMARY)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(8), dp(6))
                isClickable = true
                setOnClickListener {
                    logs.clear()
                    unseen = 0
                    badge.visibility = View.GONE
                    showLogsPanel()
                }
            })
        }
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_run_close)
            setColorFilter(MUTED)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "收起日志"
            isClickable = true
            setOnClickListener { closePanel() }
        }, LinearLayout.LayoutParams(dp(34), dp(34)))
        return header
    }

    private fun logEntry(item: LogItem): View {
        val isError = item.level >= 2
        val tint = if (isError) ERROR_RED else WARN_AMBER
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBackground(withAlpha(tint, 0x14), 12)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val meta = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        meta.addView(TextView(this).apply {
            text = if (isError) "错误" else "警告"
            textSize = 11f
            setTextColor(tint)
            setPadding(dp(6), dp(1), dp(6), dp(1))
            background = roundedBackground(withAlpha(tint, 0x24), 6)
        })
        meta.addView(TextView(this).apply {
            text = TIME_FORMAT.format(Date(item.timeMs))
            textSize = 11f
            setTextColor(MUTED)
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(8) })
        if (item.source.isNotBlank()) {
            meta.addView(TextView(this).apply {
                text = item.source
                textSize = 11f
                setTextColor(MUTED)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
        }
        column.addView(meta, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(TextView(this).apply {
            text = item.message
            textSize = 12f
            setTextColor(INK)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        return column
    }

    /** 先铺一层 32% 黑遮罩，再放面板；点遮罩即收起当前面板。 */
    private fun showPanel(view: View, params: FrameLayout.LayoutParams) {
        closePanel()
        val scrim = View(this).apply {
            setBackgroundColor(Color.argb(82, 0, 0, 0))
            isClickable = true
            tag = TAG_SCRIM
            setOnClickListener { closePanel() }
        }
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(view, params)
        panelScrim = scrim
        panel = view
    }

    private fun closePanel() {
        panel?.let { root.removeView(it) }
        panel = null
        panelScrim?.let { root.removeView(it) }
        panelScrim = null
    }

    private fun menuIcon(action: RunMenuAction): Int = when (action) {
        RunMenuAction.REGENERATE -> R.drawable.ic_run_refresh
        RunMenuAction.SOURCE -> R.drawable.ic_run_code
        RunMenuAction.LOGS -> R.drawable.ic_run_logs
        RunMenuAction.RELOAD -> R.drawable.ic_run_reload
        RunMenuAction.BACK -> R.drawable.ic_run_back
    }

    private fun cardBackground(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(18).toFloat()
        setColor(Color.WHITE)
        setStroke(dp(1), Color.argb(20, 20, 24, 31))
    }

    private fun roundedBackground(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

    private fun circleBackground(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    override fun onBackPressed() {
        goBack()
    }

    private fun goBack() {
        if (this::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            setResult(RESULT_OK)
            // 与 Activity.onBackPressed() 的默认收尾一致（本页没有 Fragment / ActionBar 需要处理）
            finishAfterTransition()
        }
    }

    private fun failBack(reason: String) {
        if (isFinishing) return
        setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_FAILED, reason))
        finish()
    }

    override fun onResume() {
        super.onResume()
        if (this::webView.isInitialized) webView.onResume()
    }

    override fun onPause() {
        mediaRuntime?.pauseAll()
        if (this::webView.isInitialized) webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        mediaRuntime?.release()
        mediaRuntime = null
        // 排队中的保存请求必须逐个回失败：页面已经关了，不能让模块的 Promise 永远挂起
        val abandoned = saveQueue.drain().toMutableList()
        pendingSave?.let { abandoned.add(it) }
        pendingSave = null
        saving = false
        if (this::webView.isInitialized) {
            abandoned.forEach { runCatching { reportSave(it.id, false, "页面已关闭，未保存") } }
        }
        saveExecutor.shutdownNow()
        if (this::webView.isInitialized) {
            runCatching { webView.removeJavascriptInterface(TtsBridge.JS_INTERFACE) }
            runCatching { webView.removeJavascriptInterface(MediaBridge.JS_INTERFACE) }
            WebViewThread.markDestroyed(webView)
            runCatching { webView.stopLoading() }
            runCatching { webView.destroy() }
        }
        if (this::aiHost.isInitialized) aiHost.shutdown()
        super.onDestroy()
    }
}

private const val REQ_FILE = 1001
private const val REQ_SAVE = 1002
private const val REQ_MEDIA = 1003
private const val REQ_GEO = 1004

/** 就地展开面板的标签，测试与「再点一次收起」都靠它识别当前展开的是哪个面板。 */
private const val TAG_MENU_PANEL = "run-menu-panel"
private const val TAG_LOG_PANEL = "run-log-panel"
private const val TAG_SCRIM = "run-panel-scrim"

/** 与 Theme.kt 的浅色配色保持一致，菜单/日志卡片不另起一套颜色。 */
private val INK = Color.rgb(0x14, 0x18, 0x1F)
private val MUTED = Color.rgb(0x4B, 0x54, 0x64)
private val PRIMARY = Color.rgb(0x2F, 0x5D, 0xA8)
private val WARN_AMBER = Color.rgb(0xE0, 0x8A, 0x00)
private val ERROR_RED = Color.rgb(0xB3, 0x26, 0x1E)
private val TIME_FORMAT = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

/** 运行日志的一条：与 Compose 运行页的 RuntimeLogEntry 展示字段一致。 */
private data class LogItem(
    val timeMs: Long,
    val level: Int,
    val message: String,
    val source: String,
)

/** 日志列表最多长到 [maxHeightPx]，条目少时按内容收窄，不留下大片空白。 */
private class CappedScrollView(context: Context, private val maxHeightPx: Int) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            widthMeasureSpec,
            MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST),
        )
    }
}
