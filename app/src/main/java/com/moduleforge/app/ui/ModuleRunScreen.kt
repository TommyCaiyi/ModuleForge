package com.moduleforge.app.ui

import android.graphics.Color
import android.view.View
import android.webkit.WebChromeClient
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import androidx.compose.ui.viewinterop.AndroidView
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.SettingsStore
import com.moduleforge.app.web.AiHost
import android.app.Activity
import android.content.Intent
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.moduleforge.app.web.DownloadHost
import com.moduleforge.app.web.FileChooserHost
import com.moduleforge.app.web.MediaBridge
import com.moduleforge.app.web.MediaPermissions
import com.moduleforge.app.web.ModuleMediaRuntime
import com.moduleforge.app.web.SaveQueue
import com.moduleforge.app.web.TtsBridge
import com.moduleforge.app.web.PermissionGate
import com.moduleforge.app.web.SaveRequest
import com.moduleforge.app.web.RuntimeLog
import com.moduleforge.app.web.RuntimeLogEntry
import androidx.compose.runtime.mutableStateListOf
import com.moduleforge.app.web.NativeGlProbe
import com.moduleforge.app.web.NativeGlProbeScript
import com.moduleforge.app.web.WebViewThread
import com.moduleforge.app.web.WebNetworkPolicy
import com.moduleforge.app.web.HostLoopFix
import com.moduleforge.app.web.PageHide
import com.moduleforge.app.web.AnimAdvance
import com.moduleforge.app.web.AnimAdvanceCheck
import com.moduleforge.app.web.AnimSample
import com.moduleforge.app.web.RevealPlan
import com.moduleforge.app.web.RevealScript
import com.moduleforge.app.web.UnsealGuard
import com.moduleforge.app.web.RenderCompatStore
import com.moduleforge.app.web.RenderDecision
import com.moduleforge.app.web.RenderEvidence
import com.moduleforge.app.web.RenderSession
import com.moduleforge.app.web.RenderStrategy
import com.moduleforge.app.web.ScreenCapture
import java.io.File
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private val WarnColor = androidx.compose.ui.graphics.Color(0xFFE08A00)

private const val ASSET_HOST = WebNetworkPolicy.ASSET_HOST
private const val START_URL = "https://$ASSET_HOST/module/index.html"

internal enum class JsDialogKind { ALERT, CONFIRM, PROMPT }

/** 运行页顶栏下方的就地展开面板：同一时刻只展开一个。 */
private enum class RunPanel { NONE, MENU, LOGS }

internal data class JsDialogRequest(
    val message: String,
    val kind: JsDialogKind = JsDialogKind.ALERT,
    val defaultValue: String = "",
    val onResult: (Boolean, String?) -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleRunScreen(
    module: Module,
    moduleDir: File,
    onBack: () -> Unit,
    onEditSource: () -> Unit,
    onRegenerate: () -> Unit,
    onOpenList: () -> Unit,
) {
    var reloadKey by remember(module.id) { mutableIntStateOf(0) }
    val context = LocalContext.current
    val aiHost = remember(module.id) {
        // 与设置页/默认链路共用进程级单例：加密存储不可用时 Key 仍在内存里可见
        AiHost(context.applicationContext) { SettingsStore.get(context).settings }
    }
    DisposableEffect(module.id) { onDispose { aiHost.shutdown() } }
    var logs by remember(module.id) { mutableStateOf<List<RuntimeLogEntry>?>(null) }
    var panel by remember(module.id) { mutableStateOf(RunPanel.NONE) }
    // 菜单按钮在根布局里的真实位置：菜单面板据此锚定（下沿 +8dp、右边缘对齐），
    // 不再写死 magin，顶栏高度/字体缩放变化时也不会跑偏。
    var menuAnchor by remember(module.id) { mutableStateOf(Rect.Zero) }
    var overlayWidthPx by remember(module.id) { mutableIntStateOf(0) }
    val density = LocalDensity.current
    var errorCount by remember(module.id) { mutableIntStateOf(0) }
    var seenErrors by remember(module.id) { mutableIntStateOf(0) }
    val unseenErrors = (errorCount - seenErrors).coerceAtLeast(0)
    var webViewRef by remember(module.id) { mutableStateOf<WebView?>(null) }
    var mediaRuntime by remember(module.id) { mutableStateOf<ModuleMediaRuntime?>(null) }
    // 运行页退出/切后台：停止音视频与 TTS，避免页面销毁后还在出声
    DisposableEffect(module.id) {
        onDispose {
            mediaRuntime?.release()
            mediaRuntime = null
        }
    }
    val lifecycleOwner = androidx.compose.ui.platform.LocalView.current
        .findViewTreeLifecycleOwner()
    DisposableEffect(lifecycleOwner, module.id) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                mediaRuntime?.pauseAll()
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }
    val consoleEvents = remember(module.id) { mutableStateListOf<String>() }
    val sizeEvents = remember(module.id) { mutableStateListOf<String>() }
    var webViewInfo by remember(module.id) { mutableStateOf("未取得") }
    var pageSettled by remember(module.id) { mutableIntStateOf(0) }
    var pageCommitted by remember(module.id) { mutableStateOf(false) }
    var lastConsoleError by remember(module.id) { mutableStateOf("") }
    var crashDetail by remember(module.id) { mutableStateOf("") }
    var layerTypeNote by remember(module.id) { mutableStateOf("none") }
    var evidence by remember(module.id) { mutableStateOf<RenderEvidence?>(null) }
    var pureEvidence by remember(module.id) { mutableStateOf<RenderEvidence?>(null) }
    var pureMode by remember(module.id) { mutableStateOf(false) }
    var capturing by remember(module.id) { mutableStateOf(false) }
    val compatStore = remember { RenderCompatStore(context.applicationContext) }
    val renderSession = remember(module.id) {
        RenderSession(module.id, compatStore.strategyOf(module.id))
    }
    var jsDialog by remember(module.id) { mutableStateOf<JsDialogRequest?>(null) }
    val startUrl = remember(module.id, reloadKey) {
        val stamp = File(moduleDir, "index.html").lastModified()
        "$START_URL?v=$stamp"
    }
    var hasContent by remember(module.id) {
        mutableStateOf(File(moduleDir, "index.html").let { it.exists() && it.length() > 0 })
    }
    // 页面源码里出现 canvas 才值得多等几轮 three.js 的 CDN 加载
    val canvasHint = remember(module.id) {
        runCatching {
            File(moduleDir, "index.html").readText().contains("canvas", ignoreCase = true)
        }.getOrDefault(true)
    }

    // ---- WebView 的文件选择 / 拍照 / 摄像头 / 定位 ----
    val fileChooserHost = remember { FileChooserHost(context) }
    var pendingChooser by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    val chooserLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingChooser
        pendingChooser = null
        val uris = fileChooserHost.resultUris(result.resultCode, result.data, pendingCameraUri)
        pendingCameraUri = null
        callback?.onReceiveValue(uris)
    }
    var pendingPermission by remember { mutableStateOf<((Map<String, Boolean>) -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val callback = pendingPermission
        pendingPermission = null
        callback?.invoke(grants)
    }
    val permissionGate = remember {
        PermissionGate(
            isGranted = { permission ->
                ContextCompat.checkSelfPermission(context, permission) ==
                    PackageManager.PERMISSION_GRANTED
            },
            request = { permissions, callback ->
                pendingPermission = callback
                permissionLauncher.launch(permissions)
            },
        )
    }

    fun showFileChooser(
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams,
    ): Boolean {
        // 上一次没走完就先取消，避免页面一直等待
        pendingChooser?.onReceiveValue(null)
        val request = runCatching { fileChooserHost.build(params) }.getOrNull()
        if (request == null) {
            callback.onReceiveValue(null)
            return false
        }
        pendingChooser = callback
        pendingCameraUri = request.cameraUri
        return try {
            chooserLauncher.launch(request.intent)
            true
        } catch (e: Exception) {
            pendingChooser = null
            pendingCameraUri = null
            callback.onReceiveValue(null)
            Toast.makeText(context, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun handleWebPermission(request: PermissionRequest) {
        val needed = MediaPermissions.androidPermissionsFor(request.resources)
        if (needed.isEmpty()) {
            request.grant(request.resources)
            return
        }
        permissionGate.require(needed) { granted ->
            if (granted) request.grant(request.resources) else request.deny()
        }
    }

    fun handleGeolocation(origin: String, callback: GeolocationPermissions.Callback) {
        permissionGate.require(MediaPermissions.locationPermissions()) { granted ->
            callback.invoke(origin, granted, false)
        }
    }

    // ---- 下载 / 保存 ----
    val downloadHost = remember { DownloadHost(context, moduleDir, ASSET_HOST) }
    val scope = rememberCoroutineScope()
    // 多个并发保存请求进队列，按顺序逐个弹对话框；写文件在 IO 线程
    val saveQueue = remember { SaveQueue() }
    var pendingSave by remember { mutableStateOf<SaveRequest?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun reportSave(id: String, ok: Boolean, message: String) {
        val webView = webViewRef ?: return
        WebViewThread.evaluate(
            webView,
            "window.__mfSaveDone && window.__mfSaveDone(${JSONObject.quote(id)}, $ok, ${JSONObject.quote(message)})",
        )
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
    // 声明顺序要求：启动器要能推动队列，队列推进又要用到启动器，这里用可变引用解开循环
    lateinit var launchNextSave: () -> Unit
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val request = pendingSave
        pendingSave = null
        val uri = result.data?.data
        if (request == null) {
            saving = false
            launchNextSave()
            return@rememberLauncherForActivityResult
        }
        if (result.resultCode != Activity.RESULT_OK || uri == null) {
            reportSave(request.id, false, "已取消")
            saving = false
            launchNextSave()
            return@rememberLauncherForActivityResult
        }
        // 写文件搬到 IO 线程：大文件不再卡住主线程
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { downloadHost.write(uri, request.bytes) }
            }
            outcome.fold(
                onSuccess = { reportSave(request.id, true, "已保存「${request.fileName}」") },
                onFailure = { reportSave(request.id, false, "保存失败：${it.message ?: "无法写入"}") },
            )
            saving = false
            launchNextSave()
        }
    }

    launchNextSave = {
        if (!saving) {
            val next = saveQueue.take()
            if (next != null) {
                saving = true
                pendingSave = next
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = next.mime.ifBlank { "application/octet-stream" }
                    putExtra(Intent.EXTRA_TITLE, next.fileName)
                }
                try {
                    saveLauncher.launch(intent)
                } catch (e: Exception) {
                    saving = false
                    pendingSave = null
                    reportSave(next.id, false, "无法打开保存对话框")
                    launchNextSave()
                }
            }
        }
    }

    fun launchSave(request: SaveRequest) {
        if (!saveQueue.add(request)) {
            reportSave(request.id, false, "同时保存的文件太多，请稍后重试")
            return
        }
        launchNextSave()
    }

    // 页面销毁时排队中的保存请求要逐个回失败：否则模块的 Promise 永远等不到结果
    DisposableEffect(module.id) {
        onDispose {
            saveQueue.drain().forEach { runCatching { reportSave(it.id, false, "页面已关闭，未保存") } }
            pendingSave?.let { runCatching { reportSave(it.id, false, "页面已关闭，未保存") } }
            pendingSave = null
            saving = false
        }
    }

    fun handleDownload(url: String, disposition: String?, mime: String) {
        val id = "dl_" + System.currentTimeMillis()
        when {
            url.startsWith("data:", ignoreCase = true) -> {
                val decoded = downloadHost.decodeDataUrl(url)
                if (decoded == null) {
                    reportSave(id, false, "文件数据无法解析")
                    return
                }
                val name = downloadHost.fileNameFromDisposition(disposition)
                launchSave(
                    SaveRequest(
                        id = id,
                        fileName = downloadHost.sanitizeName(name, mime = decoded.first),
                        mime = decoded.first,
                        bytes = decoded.second,
                    )
                )
            }
            url.startsWith("blob:", ignoreCase = true) -> {
                val webView = webViewRef
                if (webView == null) {
                    Toast.makeText(context, "下载失败：页面已关闭", Toast.LENGTH_SHORT).show()
                } else {
                    WebViewThread.evaluate(
                        webView,
                        "window.__mfDownloadBlob && window.__mfDownloadBlob(${JSONObject.quote(id)}, ${JSONObject.quote(url)})",
                    )
                }
            }
            downloadHost.isExternalRemote(url) -> {
                Toast.makeText(context, "模块内暂不支持下载外链文件", Toast.LENGTH_LONG).show()
                webViewRef?.let {
                    WebViewThread.evaluate(
                        it,
                        "window.__mfDownloadError && window.__mfDownloadError(${JSONObject.quote(id)}, '模块内暂不支持下载外链文件')",
                    )
                }
            }
            else -> {
                val local = downloadHost.resolveAsset(url)
                if (local == null) {
                    Toast.makeText(context, "下载失败：无法读取该文件", Toast.LENGTH_LONG).show()
                } else {
                    launchSave(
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

    fun openLogs() {
        // 先打开面板（有旧内容就沿用），再向页面拉取最新日志；页面没响应也不至于什么都看不到
        seenErrors = errorCount
        if (logs == null) logs = emptyList()
        panel = RunPanel.LOGS
        val webView = webViewRef ?: return
        WebViewThread.evaluate(webView, "JSON.stringify(window.__mfLogs || [])") { value ->
            logs = RuntimeLog.parse(value)
            seenErrors = errorCount
        }
    }

    fun clearLogs() {
        webViewRef?.let { WebViewThread.evaluate(it, "window.__mfClearLogs && window.__mfClearLogs()") }
        logs = emptyList()
        errorCount = 0
        seenErrors = 0
    }

    LaunchedEffect(module.id) {
        while (true) {
            delay(1000)
            val webView = webViewRef ?: continue
            WebViewThread.evaluate(
                webView,
                "(function(){var l=window.__mfLogs||[];var e=0;for(var i=0;i<l.length;i++){if(l[i].l===2)e++;}return JSON.stringify({e:e});})()",
            ) { value ->
                errorCount = RuntimeLog.countErrors(value)
            }
        }
    }

    suspend fun probePage(webView: WebView): NativeGlProbe? = withTimeoutOrNull(3000) {
        suspendCancellableCoroutine { continuation ->
            var resumed = false
            WebViewThread.evaluate(webView, NativeGlProbeScript.SCRIPT) { raw ->
                if (!resumed) {
                    resumed = true
                    continuation.resume(NativeGlProbeScript.parse(raw))
                }
            }
            continuation.invokeOnCancellation { resumed = true }
        }
    }

    /** 执行一段 JS 并等它返回（解封步骤要拿到「改了哪些元素」才知道是谁生效）。 */
    suspend fun awaitJs(webView: WebView, script: String): String? = withTimeoutOrNull(2500) {
        suspendCancellableCoroutine { continuation ->
            var resumed = false
            WebViewThread.evaluate(webView, script) { raw ->
                if (!resumed) {
                    resumed = true
                    continuation.resume(raw)
                }
            }
            continuation.invokeOnCancellation {
                resumed = true
            }
        }
    }

    /** 等页面真的建出有尺寸的 canvas，避免把「正在加载 three.js」误判成画面异常。 */
    suspend fun awaitCanvas(webView: WebView, rounds: Int): NativeGlProbe? {
        var last: NativeGlProbe? = null
        var blanks = 0
        for (round in 0 until rounds) {
            val probe = probePage(webView)
            if (probe == null) {
                blanks++
                if (blanks >= 2) break
            } else {
                blanks = 0
                last = probe
                if (probe.canvases.any { it.cssW > 0 && it.cssH > 0 && it.bufferW > 0 }) return probe
            }
            if (round < rounds - 1) delay(700)
        }
        return last
    }

    /** PixelCopy + 软件层 draw 两张一起拿，用于自证「抓到的到底是不是页面」。 */
    suspend fun captureShots(
        webView: WebView,
    ): Pair<ScreenCapture.Shot?, ScreenCapture.Shot?>? = withTimeoutOrNull(15000) {
        suspendCancellableCoroutine { continuation ->
            var resumed = false
            ScreenCapture.captureAll(webView) { pixelCopy, draw ->
                if (!resumed) {
                    resumed = true
                    continuation.resume(pixelCopy to draw)
                }
            }
            continuation.invokeOnCancellation { resumed = true }
        }
    }

    suspend fun captureSet(
        webView: WebView,
        captured: MutableList<ScreenCapture.Measured>,
    ): CaptureSet {
        val pair = captureShots(webView)
        // 统计、缩略图、缩略图统计都从同一张位图出：这是「图与数字同源」的硬约束
        val pc = pair?.first?.let { ScreenCapture.measure(it) }
        val draw = pair?.second?.let { ScreenCapture.measure(it) }
        listOfNotNull(pc, draw).forEach { captured += it }
        return CaptureSet(pc = pc, draw = draw)
    }

    /**
     * 一次完整取证：控制台自检 → 原生探针（DOM / 9 宫格命中 / rAF 心跳 / three 线路）
     * → PixelCopy + 软件层 draw 双拍 → 像素判定 → （必要时）宿主侧渲染循环修复 → 纯模式自动对照。
     *
     * 判定顺序很关键：先确认「抓屏可信」，再谈页面是否同色。
     * 若 PixelCopy 整片同色但软件层 draw 能看到内容，直接判「抓屏可疑」，不再换策略重载 ——
     * 否则会拿一个无效的像素结论去改渲染参数。
     */
    suspend fun diagnose(reason: String) {
        if (capturing) return
        capturing = true
        val captured = mutableListOf<ScreenCapture.Measured>()
        try {
            val webView = webViewRef ?: return
            val probe = awaitCanvas(webView, if (canvasHint) 16 else 2)
            delay(1800)

            var shots = captureSet(webView, captured)

            val hasCanvas = probe?.canvases?.isNotEmpty() == true
            var captureSuspect = hasCanvas &&
                shots.pc?.full?.noPicture == true &&
                shots.draw?.full?.let { !it.noPicture } == true

            // 先按「真的没画出来」处理前，再给页面一帧时间复测，降低误判
            if (hasCanvas && !captureSuspect &&
                (shots.pc?.full?.noPicture == true || shots.pc?.center?.noPicture == true)
            ) {
                delay(1500)
                shots = captureSet(webView, captured)
                captureSuspect = hasCanvas &&
                    shots.pc?.full?.noPicture == true &&
                    shots.draw?.full?.let { !it.noPicture } == true
            }

            // 宿主侧修复：只在宿主管得着的场景动手
            //  1) 页面自报不可见；2) rAF 一次都没跑；3) 画布内部有内容但屏幕同色（合成/层问题）
            // 页面帧=0 或 render=0 属于页面逻辑问题，宿主不插手。
            var loop = probe?.loop
            var probeNow = probe
            var fixActions: List<String> = emptyList()
            val canvasBlankOnScreen = (probe?.canvasPixels?.hasContent == true) &&
                (shots.pc?.full?.noPicture == true)
            if (loop != null && (loop.neverRan || !loop.visible || canvasBlankOnScreen) && !captureSuspect) {
                val actions = HostLoopFix.apply(webView, loop.rafFrames, loop.visibility)
                if (actions.isNotEmpty()) {
                    delay(700)
                    probeNow = probePage(webView) ?: probe
                    loop = probeNow?.loop ?: loop
                    shots = captureSet(webView, captured)
                    fixActions = actions + ("修复后 rAF=" + loop.rafFrames)
                }
            }

            // 无条件解封：页面就绪后对每个模块都跑一遍，不再等「判定异常」。
            // 断画面时逐步跑（每步复测，记录是谁生效）；正常画面一次跑完，只验证没被改坏。
            var unsealLines = mutableListOf<String>()
            var unsealScreen = ""
            var unsealWinner = -1
            var animAdvance: AnimAdvance? = null
            var unsealPre = shots.pc?.full
            if (!captureSuspect && hasCanvas) {
                // 动画时间轴：500ms 前后各读一次 currentTime，判断机器有没有「移除动画」
                val t0raw = awaitJs(webView, RevealScript.ANIM_SAMPLE)
                val t0 = AnimSample.parse(t0raw)
                if (t0 != null) {
                    delay(500)
                    val t1 = AnimSample.parse(awaitJs(webView, RevealScript.ANIM_SAMPLE)) ?: emptyList()
                    animAdvance = AnimAdvanceCheck.evaluate(t0, t1, true)
                } else {
                    animAdvance = AnimAdvanceCheck.evaluate(emptyList(), emptyList(), false)
                }

                val brokenAtStart = unsealPre?.noPicture == true
                if (brokenAtStart) {
                    for (step in RevealPlan.Step.entries) {
                        val raw = awaitJs(webView, RevealScript.build(step.index))
                        val text = RevealScript.parse(raw)
                        unsealLines += "第 ${step.index + 1} 步 " + step.title + "：" + text
                        delay(350)
                        val again = captureSet(webView, captured)
                        val stats = again.pc?.full
                        if (stats != null && !stats.noPicture) {
                            shots = again
                            unsealWinner = step.index
                            unsealScreen = RevealPlan.verdict(step, unsealPre, stats)
                            break
                        }
                        unsealPre = stats ?: unsealPre
                    }
                    if (unsealWinner < 0) {
                        val last = shots.pc?.full
                        unsealScreen = RevealPlan.verdict(null, unsealPre, last)
                    }
                } else {
                    val before = shots.pc?.full
                    val steps = RevealScript.parseAll(awaitJs(webView, RevealScript.buildAll()))
                    steps.forEach { (idx, text) ->
                        val step = RevealPlan.Step.of(idx)
                        unsealLines += "第 " + (idx + 1) + " 步 " +
                            (step?.title ?: "?") + "：" + text
                    }
                    delay(350)
                    val again = captureSet(webView, captured)
                    val stats = again.pc?.full
                    if (stats != null && !stats.noPicture) shots = again
                    unsealScreen = UnsealGuard.compare(before, stats)
                    if (unsealScreen.isBlank()) unsealScreen = "解封前后画面一致"
                }
            }
            val hideReason = if (probe?.chain?.isNotEmpty() == true) {
                PageHide.evaluate(probe.chain, probe.texts)
            } else {
                ""
            }

            val fullStats = shots.pc?.full
            val centerStats = shots.pc?.center
            val pixelsBroken = fullStats != null && !fullStats.blank &&
                (fullStats.noPicture || centerStats?.noPicture == true)

            val decision: RenderDecision = when {
                captureSuspect -> RenderDecision.Unknown("PixelCopy 整片同色，但软件层 draw 有内容")
                pureMode -> when {
                    fullStats == null -> RenderDecision.Unknown("取不到窗口像素")
                    fullStats.blank -> RenderDecision.Unknown("截图全透明（取证通道拿不到画面）")
                    !hasCanvas -> RenderDecision.Skipped
                    pixelsBroken -> RenderDecision.GiveUp("纯模式同样无画面")
                    else -> RenderDecision.Pass(renderSession.strategy)
                }
                else -> renderSession.observe(hasCanvas, fullStats, centerStats)
            }
            // 这两条路径不走策略循环，但「策略历史」不能空着：各记一条判定
            when {
                captureSuspect -> renderSession.note("抓屏可疑", fullStats)
                pureMode -> renderSession.note(
                    if (pixelsBroken) "纯模式：无画面" else "纯模式：有画面",
                    fullStats,
                )
                else -> Unit
            }

            val crashed = crashDetail.isNotBlank()
            val hardware = webView.isHardwareAccelerated
            if (!hardware && consoleEvents.none { it.contains("硬件加速未开启") }) {
                consoleEvents += "取证：WebView 硬件加速未开启（isHardwareAccelerated=false）"
            }
            if (crashed && consoleEvents.none { it.startsWith("取证：渲染进程崩溃") }) {
                consoleEvents += "取证：渲染进程崩溃 $crashDetail"
            }
            if (captureSuspect && consoleEvents.none { it.startsWith("取证：抓屏可疑") }) {
                consoleEvents += "取证：抓屏可疑（PixelCopy 同色、软件层 draw 有内容）"
            }
            val canvas = probeNow?.canvases?.firstOrNull()
            val layerNow = when (webView.layerType) {
                View.LAYER_TYPE_SOFTWARE -> "软件层"
                View.LAYER_TYPE_HARDWARE -> "硬件层"
                else -> "无"
            } + if (layerTypeNote.startsWith("none(")) "（本次已清层）" else ""
            val verdict = when (decision) {
                is RenderDecision.Pass -> "有画面"
                is RenderDecision.Retry -> "无画面→S${decision.strategy.id}"
                is RenderDecision.GiveUp -> if (pureMode) "无画面（纯模式同样）" else "无画面（策略用尽）"
                is RenderDecision.Unknown -> when {
                    captureSuspect -> "抓屏可疑"
                    else -> "取证失败"
                }
                RenderDecision.Skipped -> "无画布"
            }
            val note = buildString {
                if (reason.isNotBlank()) append(reason)
                if (!hardware) {
                    if (isNotEmpty()) append("；")
                    append("硬件加速未开启，WebGL 必然画不出来")
                }
                if (crashed) {
                    if (isNotEmpty()) append("；")
                    append("渲染进程崩溃：").append(crashDetail)
                }
                val compat = probeNow?.compat.orEmpty()
                if (compat.isNotBlank()) {
                    if (isNotEmpty()) append("；")
                    append("兼容层 ").append(compat)
                }
                val snapshot = loop
                if (snapshot != null && snapshot.stalled) {
                    if (isNotEmpty()) append("；")
                    append("渲染循环：").append(snapshot.verdict())
                }
                if (fixActions.isNotEmpty()) {
                    if (isNotEmpty()) append("；")
                    append("宿主修复：").append(fixActions.joinToString(" → "))
                } else if (snapshot != null && snapshot.stalled) {
                    if (isNotEmpty()) append("；")
                    append("宿主修复无从下手，仅取证")
                }
            }
            val record = RenderEvidence(
                strategy = renderSession.strategy,
                decision = verdict,
                passed = decision is RenderDecision.Pass,
                pureMode = pureMode,
                consoleVerified = true,
                hardwareAccelerated = hardware,
                layerType = layerNow,
                crashed = crashed,
                webViewVersion = webViewInfo,
                canvasCss = canvas?.let { "${it.cssW}x${it.cssH}" } ?: "-",
                canvasBuffer = canvas?.let { "${it.bufferW}x${it.bufferH}" } ?: "-",
                canvasPlacement = canvas?.placement().orEmpty(),
                glVendor = canvas?.vendor.orEmpty(),
                glRenderer = canvas?.renderer.orEmpty(),
                captureSource = shots.pc?.source ?: "无",
                captureSize = shots.pc?.rect ?: "-",
                viewport = probeNow?.viewport.orEmpty(),
                sizes = sizeEvents.takeLast(3),
                dom = probeNow?.dom,
                full = fullStats,
                center = centerStats,
                error = lastConsoleError.ifBlank { probeNow?.error.orEmpty() },
                history = renderSession.attempts.toList(),
                note = note,
                console = consoleEvents.takeLast(6),
                mask = probeNow?.mask.orEmpty(),
                loop = loop,
                hits = probeNow?.hits.orEmpty(),
                thumbStats = shots.pc?.thumbStats,
                imageSize = shots.pc?.sizeText.orEmpty(),
                consistency = shots.pc?.consistencyText.orEmpty(),
                fixActions = fixActions,
                render = probeNow?.render,
                canvasPixels = probeNow?.canvasPixels,
                styles = probeNow?.style,
                hideReason = hideReason,
                chain = probeNow?.chain.orEmpty(),
                texts = probeNow?.texts.orEmpty(),
                animTotal = probeNow?.animTotal ?: 0,
                unseal = unsealLines,
                unsealScreen = unsealScreen,
                unsealWinner = unsealWinner,
                animAdvance = animAdvance,
            )
            if (pureMode) {
                pureEvidence = record
            } else {
                evidence = record
            }

            // 交付要求：界面上不出现任何诊断信息，采样结果只静默留着，不弹 Toast、不弹卡片

            when {
                decision is RenderDecision.Pass -> if (!pureMode) {
                    compatStore.remember(module.id, decision.strategy)
                }
                decision is RenderDecision.Retry -> {
                    if (decision.strategy == RenderStrategy.WEBGL1) {
                        WebViewThread.run(webView) {
                            it.setLayerType(View.LAYER_TYPE_NONE, null)
                        }
                        layerTypeNote = "none(已清层)"
                    }
                    WebViewThread.run(webView) { it.reload() }
                }
                else -> Unit
            }
        } finally {
            captured.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            capturing = false
        }
    }

    /**
     * 重新开一轮：新 WebView、清空取证、把 pageSettled/pageCommitted 一起归零。
     *
     * 归零这两个状态是 1.2.19 的关键修复：1.2.18 切纯模式时只 `reloadKey++`，
     * `pageSettled` 还是旧页面的非 0 值，于是「12 秒未完成加载就取证」的兜底永远不会触发 ——
     * 真机上纯模式页面没回 onPageFinished，卡片就一直卡在「待纯模式对照」。
     */
    fun restart(pure: Boolean) {
        evidence = null
        pureEvidence = null
        pureMode = pure
        crashDetail = ""
        lastConsoleError = ""
        layerTypeNote = "none"
        pageSettled = 0
        pageCommitted = false
        renderSession.reset(compatStore.strategyOf(module.id))
        reloadKey++
    }

    LaunchedEffect(pageSettled) {
        if (pageSettled == 0) return@LaunchedEffect
        diagnose("")
    }

    // 页面迟迟不触发 onPageFinished 时也要取证，否则用户什么信号都拿不到
    LaunchedEffect(module.id, reloadKey) {
        delay(12000)
        if (pageSettled == 0 && pageCommitted) diagnose("页面未在 12 秒内完成加载")
    }


    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) wv.goBack() else onBack()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { overlayWidthPx = it.width },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
        TopAppBar(
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
            },
            title = {
                Column {
                    Text(
                        text = module.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "本地运行 · 可加载 HTTPS 资源",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            actions = {},
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
            ),
        )

        // WebView 精确铺满「顶栏以下、系统栏以内」的可见区域：
        // 这样页面里的 100vh 与 position:fixed;bottom:0 的锚点就是用户真正看到的底部。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                    )
                )
                // 注意：不要再拿 displayMetrics.heightPixels 当「可用高度」去补底部。
                // edge-to-edge 下窗口本来就覆盖到屏幕底部，displayMetrics 仍是去除导航栏的旧值，
                // 两者相差的 40dp 是导航栏区域，不是溢出；按差值补 padding 会把 WebView 往上缩，
                // 露出窗口背景，形成底部白条。
                .clipToBounds(),
        ) {
            if (!hasContent) {
                Text(
                    "模块内容为空，请重新生成或编辑源码。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                key(reloadKey) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            buildRunWebView(
                                context = ctx,
                                moduleId = module.id,
                                moduleDir = moduleDir,
                                startUrl = startUrl,
                                aiHost = aiHost,
                                onBlocked = {
                                    Toast.makeText(
                                        ctx,
                                        "已拦截页面跳转，模块页面不会被外部链接替换",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                                onDialog = { request -> jsDialog = request },
                                onFileChooser = ::showFileChooser,
                                onWebPermission = ::handleWebPermission,
                                onGeolocation = ::handleGeolocation,
                                onSaveRequest = ::launchSave,
                                onSaveError = { id, message -> reportSave(id, false, message) },
                                onDownload = ::handleDownload,
                                onCreated = { webViewRef = it },
                                onRuntimeCreated = { mediaRuntime = it },
                                onPageSettled = { pageSettled++ },
                                onPageCommitted = { pageCommitted = true },
                                renderSession = renderSession,
                                pureMode = pureMode,
                                onConsole = { level, source, line, message ->
                                    if (consoleEvents.size > 200) consoleEvents.removeAt(0)
                                    consoleEvents += "L$level $source:$line $message"
                                    if (level >= 2) lastConsoleError = message.take(120)
                                },
                                onNativeEvent = { kind, detail ->
                                    if (kind == "size") {
                                        if (sizeEvents.size > 30) sizeEvents.removeAt(0)
                                        sizeEvents += detail
                                    } else {
                                        if (consoleEvents.size > 200) consoleEvents.removeAt(0)
                                        consoleEvents += "$kind：$detail"
                                        if (kind == "render") crashDetail = detail
                                    }
                                },
                                onWebViewInfo = { webViewInfo = it },
                            )
                        },
                        onRelease = { wv ->
                            aiHost.cancelAll()
                            mediaRuntime?.release()
                            mediaRuntime = null
                            WebViewThread.run(wv) { it.stopLoading() }
                            WebViewThread.markDestroyed(wv)
                            WebViewThread.run(wv) { it.loadUrl("about:blank") }
                            wv.removeJavascriptInterface("__mfNativeRaw")
                            wv.removeJavascriptInterface(TtsBridge.JS_INTERFACE)
                            wv.removeJavascriptInterface(MediaBridge.JS_INTERFACE)
                            wv.destroy()
                            if (webViewRef === wv) webViewRef = null
                        },
                    )
                }
            }
        }
        }

        // 面板遮罩先铺，按钮始终留在遮罩之上，点按钮仍能收起
        if (panel != RunPanel.NONE) {
            RunPanelScrim(onDismiss = { panel = RunPanel.NONE })
        }

        // 右上角菜单按钮：24dp 图标贴角（状态栏之下 8dp、距右 8dp），点击热区 48dp。
        // 与裸页同一套锚点规则：面板挂在图标布局边界上，而不是写死内边距。
        val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = statusTop + 8.dp, end = 8.dp)
                .size(48.dp)
                .testTag("run-menu-touch")
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        panel = if (panel == RunPanel.MENU) RunPanel.NONE else RunPanel.MENU
                    },
                ),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(24.dp)
                    .testTag("run-menu-button")
                    .onGloballyPositioned { menuAnchor = it.boundsInRoot() },
            ) {
                RunMenuIcon(showDot = unseenErrors > 0)
            }
        }

        if (panel != RunPanel.NONE) {
            // 按钮布局完成后的真实下沿 + 8dp；右边缘与按钮右边缘严格重合
            val menuTop = if (menuAnchor == Rect.Zero) {
                statusTop + 32.dp
            } else {
                with(density) { (menuAnchor.bottom + 8.dp.toPx()).toDp() }
            }
            val menuEnd = if (menuAnchor == Rect.Zero) {
                8.dp
            } else {
                with(density) { (overlayWidthPx - menuAnchor.right).toDp() }
            }
            when (panel) {
                RunPanel.MENU -> RunMenuPanel(
                    showLogDot = unseenErrors > 0,
                    onAction = { action ->
                        panel = RunPanel.NONE
                        when (action) {
                            RunMenuAction.REGENERATE -> onRegenerate()
                            RunMenuAction.SOURCE -> onEditSource()
                            RunMenuAction.LOGS -> openLogs()
                            RunMenuAction.RELOAD -> restart(pure = false)
                            RunMenuAction.BACK -> onOpenList()
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = menuTop, end = menuEnd)
                        .testTag("run-menu-panel"),
                )

                RunPanel.LOGS -> RunLogPanel(
                    entries = logs.orEmpty(),
                    onClear = ::clearLogs,
                    onClose = { panel = RunPanel.NONE },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        // 日志卡片放在顶栏下方，不盖住标题（顶栏 64dp + 8dp 间隙）
                        .padding(top = statusTop + 72.dp, start = 12.dp, end = 12.dp)
                        .testTag("run-log-panel"),
                )

                RunPanel.NONE -> Unit
            }
        }
    }

    jsDialog?.let { request ->
        JsDialog(
            request = request,
            onConfirm = { text ->
                jsDialog = null
                request.onResult(true, text)
            },
            onCancel = {
                jsDialog = null
                request.onResult(false, null)
            },
        )
    }
}

/**
 * 运行菜单（锚在菜单按钮下方）：白底卡片、18dp 圆角、图标 + 文案的行式布局，
 * 宽度严格等于内容宽度（不设下限、不铺满）；点遮罩或再次点菜单按钮收起。
 */
@Composable
private fun RunMenuPanel(
    showLogDot: Boolean,
    onAction: (RunMenuAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            RunMenu.actions.forEach { (action, label) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .heightIn(min = 46.dp)
                        .clickable { onAction(action) }
                        .padding(horizontal = 16.dp)
                        .testTag("run-menu-" + action.name.lowercase()),
                ) {
                    Icon(
                        imageVector = runMenuIcon(action),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (action == RunMenuAction.LOGS && showLogDot) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.error),
                        )
                    }
                }
            }
        }
    }
}

/** 面板遮罩：32% 黑，铺满整页，点一下就收起当前面板。 */
@Composable
private fun RunPanelScrim(onDismiss: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.32f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .testTag("run-panel-scrim"),
    )
}

@Composable
private fun runMenuIcon(action: RunMenuAction) = when (action) {
    RunMenuAction.REGENERATE -> Icons.Filled.Refresh
    RunMenuAction.SOURCE -> Icons.Filled.Code
    RunMenuAction.LOGS -> Icons.AutoMirrored.Filled.ListAlt
    RunMenuAction.RELOAD -> Icons.Filled.Autorenew
    RunMenuAction.BACK -> Icons.AutoMirrored.Filled.ArrowBack
}

/**
 * 运行日志（就地展开）：卡片里先给标题与条数，每条日志是一块浅色圆角条目，
 * 左边标「错误 / 警告」色标，右边是时间与来源，正文单独一行。
 */
@Composable
private fun RunLogPanel(
    entries: List<RuntimeLogEntry>,
    onClear: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ListAlt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "运行日志",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("run-log-title"),
                )
                if (entries.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${entries.size} 条",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (entries.isNotEmpty()) {
                    TextButton(onClick = onClear, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("清空", style = MaterialTheme.typography.labelLarge)
                    }
                }
                IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "收起日志",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (entries.isEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "运行正常，没有警告或错误",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("run-log-empty"),
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(entries.take(50)) { entry -> RunLogEntryRow(entry) }
                }
            }
        }
    }
}

@Composable
private fun RunLogEntryRow(entry: RuntimeLogEntry) {
    val isError = entry.level >= 2
    val tint = if (isError) MaterialTheme.colorScheme.error else WarnColor
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 10.dp)
            .background(tint.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (isError) "错误" else "警告",
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .background(tint.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = formatLogTime(entry.timeMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (entry.source.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = entry.source + if (entry.line > 0) ":" + entry.line else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = entry.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun JsDialog(
    request: JsDialogRequest,
    onConfirm: (String?) -> Unit,
    onCancel: () -> Unit,
) {
    var text by remember(request) { mutableStateOf(request.defaultValue) }
    AlertDialog(
        onDismissRequest = {
            if (request.kind == JsDialogKind.ALERT) onConfirm(null) else onCancel()
        },
        shape = RoundedCornerShape(20.dp),
        title = { Text("模块提示") },
        text = {
            Column {
                Text(request.message, style = MaterialTheme.typography.bodyMedium)
                if (request.kind == JsDialogKind.PROMPT) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }) {
                Text(if (request.kind == JsDialogKind.ALERT) "知道了" else "确定")
            }
        },
        dismissButton = {
            if (request.kind != JsDialogKind.ALERT) {
                TextButton(onClick = onCancel) { Text("取消") }
            }
        },
    )
}


/**
 * 运行页右上角菜单按钮的图标 + 圆点角标。
 *
 * 菜单字形（Material `Menu`）在 24dp 视口里左右各内缩 3dp、上下各内缩 6dp，
 * 即可见字形为 x∈[3,21]、y∈[6,18]。加上 Red dot 后：圆点 8dp，
 * 圆心落在字形右上角外 1dp（22, 5），与字形右边缘、顶边各重叠 3dp。
 */
@Composable
internal fun RunMenuIcon(
    showDot: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.requiredSize(24.dp)) {
        Icon(
            imageVector = Icons.Filled.Menu,
            contentDescription = "模块菜单",
            modifier = Modifier
                .fillMaxSize()
                .testTag("run-menu-icon"),
        )
        // 可见字形边界：24dp 视口内缩后的 18x12 区域
        Box(
            modifier = Modifier
                .offset(x = 3.dp, y = 6.dp)
                .requiredSize(width = 18.dp, height = 12.dp)
                .testTag("run-menu-glyph"),
        )
        if (showDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = 18.dp, y = 1.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.error)
                    .testTag("run-menu-dot"),
            )
        }
    }
}


/** 一次双拍取证的结果集合（每张都已附上同源统计与缩略图）。 */
private data class CaptureSet(
    val pc: ScreenCapture.Measured?,
    val draw: ScreenCapture.Measured?,
)

/** 日志时间按当前 Locale 现算，避免缓存住启动时的默认值。 */
private fun formatLogTime(millis: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))
