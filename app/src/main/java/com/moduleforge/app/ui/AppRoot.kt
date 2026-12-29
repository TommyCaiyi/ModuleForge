package com.moduleforge.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleBundle
import com.moduleforge.app.llm.ImageLimits
import kotlinx.coroutines.launch

private sealed interface Screen {
    data object Home : Screen
    data object List : Screen
    data object Cleanup : Screen
    data object Settings : Screen
    data class Generate(val moduleId: String) : Screen
    data class Run(val moduleId: String) : Screen
    data class Editor(val moduleId: String) : Screen
    data class Info(val moduleId: String) : Screen
}

/*
 * 返回栈与草稿都写进 SavedState：进程被系统回收后重建，用户仍停在原页面、输入不丢。
 * 序列化成字符串而不是 Parcelable，避免引入额外的 keep 规则。
 */
private fun Screen.encode(): String = when (this) {
    Screen.Home -> "home"
    Screen.List -> "list"
    Screen.Cleanup -> "cleanup"
    Screen.Settings -> "settings"
    is Screen.Generate -> "generate:$moduleId"
    is Screen.Run -> "run:$moduleId"
    is Screen.Editor -> "editor:$moduleId"
    is Screen.Info -> "info:$moduleId"
}

private fun decodeScreen(value: String): Screen? {
    val kind = value.substringBefore(':')
    val arg = value.substringAfter(':', "").takeIf { it.isNotBlank() }
    return when (kind) {
        "home" -> Screen.Home
        "list" -> Screen.List
        "cleanup" -> Screen.Cleanup
        "settings" -> Screen.Settings
        "generate" -> arg?.let { Screen.Generate(it) }
        "run" -> arg?.let { Screen.Run(it) }
        "editor" -> arg?.let { Screen.Editor(it) }
        "info" -> arg?.let { Screen.Info(it) }
        else -> null
    }
}

private val BackStackSaver: Saver<SnapshotStateList<Screen>, ArrayList<String>> = Saver(
    save = { stack -> ArrayList(stack.map { it.encode() }) },
    restore = { saved ->
        val restored = saved.mapNotNull { decodeScreen(it) }
        (restored.ifEmpty { listOf(Screen.Home) }).toMutableStateList()
    },
)

private const val DRAFT_SEPARATOR = "\u0001"
private const val IMAGE_SEPARATOR = "\u0002"

private val DraftsSaver: Saver<SnapshotStateMap<String, String>, ArrayList<String>> = Saver(
    save = { drafts -> ArrayList(drafts.map { it.key + DRAFT_SEPARATOR + it.value }) },
    restore = { saved ->
        mutableStateMapOf<String, String>().apply {
            saved.forEach { entry ->
                val index = entry.indexOf(DRAFT_SEPARATOR)
                if (index >= 0) put(entry.substring(0, index), entry.substring(index + 1))
            }
        }
    },
)

private val ImageDraftsSaver: Saver<SnapshotStateMap<String, List<Uri>>, ArrayList<String>> = Saver(
    save = { drafts ->
        ArrayList(
            drafts.map { (key, uris) ->
                key + DRAFT_SEPARATOR + uris.joinToString(IMAGE_SEPARATOR) { it.toString() }
            }
        )
    },
    restore = { saved ->
        mutableStateMapOf<String, List<Uri>>().apply {
            saved.forEach { entry ->
                val index = entry.indexOf(DRAFT_SEPARATOR)
                if (index >= 0) {
                    val key = entry.substring(0, index)
                    val uris = entry.substring(index + 1)
                        .split(IMAGE_SEPARATOR)
                        .filter { it.isNotBlank() }
                        .mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
                    if (uris.isNotEmpty()) put(key, uris)
                }
            }
        }
    },
)

@Composable
fun ModuleForgeApp(vm: AppViewModel = viewModel()) {
    val modules by vm.modules.collectAsState()
    val loading by vm.isLoading.collectAsState()
    val settings by vm.settings.collectAsState()
    val genState by vm.genState.collectAsState()
    val genProgress by vm.genProgress.collectAsState()
    val matchState by vm.matchState.collectAsState()
    val matchProgress by vm.matchProgress.collectAsState()
    val skipMatching by vm.skipMatching.collectAsState()
    val recommendations by vm.recommendations.collectAsState()
    val storageNotice by vm.storageNotice.collectAsState()
    val context = LocalContext.current
    // 协程可能在不同线程/调度器上恢复，Toast 统一回主线程弹（测试环境下也一样）
    val toastHandler = remember { Handler(Looper.getMainLooper()) }
    fun toast(message: String, long: Boolean = false) {
        toastHandler.post {
            Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        }
    }

    // 索引损坏/恢复或写入失败：只提示一次，不新增界面元素
    LaunchedEffect(storageNotice) {
        val message = storageNotice ?: return@LaunchedEffect
        toast(message, long = true)
        vm.clearStorageNotice()
    }


    val scope = rememberCoroutineScope()
    var pendingExportId by remember { mutableStateOf<String?>(null) }

    // 导出单个模块：系统「保存文件」对话框，产物是与「导出全部」同结构的 JSON
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val moduleId = pendingExportId
        pendingExportId = null
        if (moduleId == null) return@rememberLauncherForActivityResult
        if (uri == null) {
            toast("已取消导出")
            return@rememberLauncherForActivityResult
        }
        val moduleName = vm.moduleById(moduleId)?.name ?: "模块"
        scope.launch {
            vm.exportModuleTo(uri, moduleId)
                .onSuccess {
                    toast("已导出「$moduleName」")
                }
                .onFailure {
                    toast("导出失败：${it.message ?: "未知错误"}", long = true)
                }
        }
    }

    // 导入：系统「打开文件」对话框。合集文件整库合并，普通 .html 仍按单模块导入。
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            toast("已取消导入")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            vm.importFrom(uri)
                .onSuccess { outcome ->
                    val message = when (outcome) {
                        is ImportOutcome.Single -> "已导入「${outcome.module.name}」"
                        is ImportOutcome.Bundle -> buildString {
                            append("已导入 ${outcome.added} 个魔方")
                            if (outcome.renamed > 0) append("，${outcome.renamed} 个重名已自动改名")
                        }
                    }
                    toast(message)
                }
                .onFailure {
                    toast("导入失败：${it.message ?: "无法读取该文件"}", long = true)
                }
        }
    }

    // 一键导出全部模块：同样只走 SAF，格式为带标识的 JSON 合集
    val exportAllLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) {
            toast("已取消导出")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            vm.exportAllTo(uri)
                .onSuccess { result ->
                    val message = buildString {
                        append("已导出 ${result.count} 个魔方")
                        if (result.skipped > 0) append("，${result.skipped} 个空模块已跳过")
                    }
                    toast(message)
                }
                .onFailure {
                    toast("导出失败：${it.message ?: "未知错误"}", long = true)
                }
        }
    }

    val backStack = rememberSaveable(saver = BackStackSaver) { mutableStateListOf<Screen>(Screen.Home) }
    // 各生成页面的需求草稿，跳去设置再返回时不丢失输入；进程重建后同样保留
    val drafts = rememberSaveable(saver = DraftsSaver) { mutableStateMapOf<String, String>() }
    // 各生成页面附加的参考图片（与需求草稿同生命周期）
    val imageDrafts = rememberSaveable(saver = ImageDraftsSaver) {
        mutableStateMapOf<String, List<Uri>>()
    }
    var pendingImageKey by remember { mutableStateOf<String?>(null) }
    val current = backStack.last()

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val key = pendingImageKey
        pendingImageKey = null
        val picked = uris
        if (key == null || picked.isEmpty()) return@rememberLauncherForActivityResult
        // 保持读权限，避免页面重建后缩略图或压缩阶段读不到
        picked.forEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
        val merged = (imageDrafts[key].orEmpty() + picked).distinct()
        imageDrafts[key] = merged.take(ImageLimits.MAX_IMAGES)
        val dropped = merged.size - merged.take(ImageLimits.MAX_IMAGES).size
        if (dropped > 0) {
            toast("最多 ${ImageLimits.MAX_IMAGES} 张图片，已忽略多余的 $dropped 张")
        }
    }

    fun push(screen: Screen) {
        backStack.add(screen)
    }

    fun pop() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }

    // 运行页菜单里的「返回」：回模块列表页，而不是退回来源页
    fun backToList() {
        while (backStack.size > 1 && backStack.last() !is Screen.List) {
            backStack.removeAt(backStack.lastIndex)
        }
        if (backStack.lastOrNull() !is Screen.List) backStack.add(Screen.List)
    }

    // 选图结果写回对应草稿：首页用 "new"，改需求页用模块 id
    fun pickImages(draftKey: String) {
        pendingImageKey = draftKey
        runCatching { imagePicker.launch(arrayOf("image/*")) }
            .onFailure {
                pendingImageKey = null
                toast("无法打开图片选择器")
            }
    }

    // 首页上许愿成功 → 直接打开新魔方；改需求成功 → 打开更新后的魔方
    LaunchedEffect(genState) {
        val state = genState
        if (state is GenState.Success) {
            val fromWish = backStack.lastOrNull() == Screen.Home
            backStack.removeAll { it is Screen.Generate }
            if (backStack.lastOrNull() !is Screen.Run) {
                backStack.add(Screen.Run(state.moduleId))
            }
            vm.resetGenState()
            drafts.clear()
            imageDrafts.clear()
            val done = if (fromWish) "愿望已实现" else "模块已更新"
            val message = if (state.notice.isNullOrBlank()) done else "$done；${state.notice}"
            toast(message, long = !state.notice.isNullOrBlank())
        }
    }

    BackHandler(enabled = current != Screen.Home) { pop() }

    // 进入首页时按 10 分钟节流：不足 10 分钟复用上次的推荐，满 10 分钟才自动请求
    LaunchedEffect(current) {
        if (current == Screen.Home) vm.ensureRecommendations() else vm.onHomeLeft()
    }

    when (val screen = current) {
        Screen.Home -> {
            val draftKey = "new"
            // 离开首页（去列表/设置）时中止未完成的生成，与改需求页的旧行为一致
            DisposableEffect(Unit) {
                onDispose { vm.resetGenState() }
            }
            HomeScreen(
                requirement = drafts[draftKey].orEmpty(),
                onRequirementChange = {
                    drafts[draftKey] = it
                    // 愿望改了，之前的命中/失败提示就过期了
                    vm.clearMatchNotice()
                },
                images = imageDrafts[draftKey].orEmpty(),
                onAddImages = { pickImages(draftKey) },
                onRemoveImage = { uri ->
                    imageDrafts[draftKey] = imageDrafts[draftKey].orEmpty().filterNot { it == uri }
                },
                genState = genState,
                progress = genProgress,
                hasApiKey = settings.isConfigured,
                // 首页提交先判断有没有现成模块，未命中/跳过时才生成
                onGenerate = { text -> vm.startWish(text, imageDrafts[draftKey].orEmpty()) },
                onCancel = { vm.cancelGeneration() },
                onOpenSettings = { push(Screen.Settings) },
                onOpenList = { push(Screen.List) },
                matchState = matchState,
                matchProgress = matchProgress,
                skipMatching = skipMatching,
                onSkipMatchingChange = { vm.setSkipMatching(it) },
                onRetryMatch = {
                    vm.retryMatching(drafts[draftKey].orEmpty(), imageDrafts[draftKey].orEmpty())
                },
                onCancelMatch = { vm.cancelMatching() },
                onDismissMatch = { vm.clearMatchNotice() },
                onOpenModule = { moduleId -> push(Screen.Run(moduleId)) },
                onRedoMatch = { vm.redoWithMatchCandidate() },
                onCreateMatch = { vm.createFromMatchCandidate() },
                onSwitchMatch = { vm.switchMatchCandidate() },
                onMatchOpened = { vm.markMatchOpened() },
                recommendations = recommendations,
                onRefreshRecommendations = { vm.refreshRecommendations() },
                onPickRecommendation = { text ->
                    drafts[draftKey] = text
                    vm.clearMatchNotice()
                },
            )
        }

        Screen.List -> ModuleListScreen(
            modules = modules,
            loading = loading,
            onBack = { pop() },
            onOpen = { module -> push(Screen.Run(module.id)) },
            onEditSource = { module -> push(Screen.Editor(module.id)) },
            onRegenerate = { module ->
                vm.resetGenState()
                push(Screen.Generate(module.id))
            },
            onEditInfo = { module -> push(Screen.Info(module.id)) },
            onMove = { from, to -> vm.moveModule(from, to) },
            onOrderCommit = { scope.launch { runCatching { vm.persistOrder() } } },
            onDelete = { module ->
                scope.launch {
                    runCatching { vm.deleteModule(module.id) }.onSuccess {
                        backStack.removeAll { it is Screen.Run && it.moduleId == module.id }
                        toast("已删除「${module.name}」")
                    }
                }
            },
            onExport = { module ->
                pendingExportId = module.id
                exportLauncher.launch(ModuleBundle.singleFileName(module.name))
            },
            onExportAll = {
                if (modules.isEmpty()) {
                    toast("还没有魔方可以导出")
                } else {
                    exportAllLauncher.launch(ModuleBundle.fileName())
                }
            },
            onImport = { importLauncher.launch(arrayOf("*/*")) },
            onOpenCleanup = { push(Screen.Cleanup) },
        )

        Screen.Cleanup -> ModuleCleanupScreen(
            modules = modules,
            onBack = { pop() },
            onDelete = { ids ->
                scope.launch {
                    runCatching { vm.deleteModules(ids) }.onSuccess {
                        val targets = ids.toSet()
                        // 被删模块如果还在返回栈里（运行页 / 改需求页），一并收掉，避免停留在已删除的模块上
                        backStack.removeAll { screen ->
                            when (screen) {
                                is Screen.Run -> screen.moduleId in targets
                                is Screen.Generate -> screen.moduleId in targets
                                is Screen.Editor -> screen.moduleId in targets
                                is Screen.Info -> screen.moduleId in targets
                                else -> false
                            }
                        }
                        toast("已删除 ${ids.size} 个魔方")
                    }
                }
            },
        )

        Screen.Settings -> SettingsScreen(
            settings = settings,
            onSave = { vm.saveSettings(it) },
            onTest = { vm.testConnection(it) },
            onBack = { pop() },
            storageWarning = vm.settingsStorageWarning,
        )

        is Screen.Generate -> {
            val editing = modules.firstOrNull { it.id == screen.moduleId }
            if (editing == null) {
                // 启动加载还没完成时列表为空：不能据此判定「模块已被删除」而弹回上一页
                if (loading) ModuleLoadingPlaceholder() else LaunchedEffect(screen.moduleId) { pop() }
            } else {
                val draftKey = screen.moduleId
                val requirement = drafts[draftKey] ?: editing.requirement
                val attachedImages = imageDrafts[draftKey].orEmpty()
                DisposableEffect(screen) {
                    onDispose { vm.resetGenState() }
                }
                GenerateScreen(
                    moduleName = editing.name,
                    requirement = requirement,
                    onRequirementChange = { drafts[draftKey] = it },
                    images = attachedImages,
                    onAddImages = { pickImages(draftKey) },
                    onRemoveImage = { uri ->
                        imageDrafts[draftKey] = attachedImages.filterNot { it == uri }
                    },
                    genState = genState,
                    progress = genProgress,
                    hasApiKey = settings.isConfigured,
                    onBack = { pop() },
                    onGenerate = { text -> vm.generate(text, screen.moduleId, attachedImages) },
                    onCancel = { vm.cancelGeneration() },
                    onOpenSettings = { push(Screen.Settings) },
                )
            }
        }

        is Screen.Run -> {
            val module: Module? = modules.firstOrNull { it.id == screen.moduleId }
            if (module == null) {
                // 进程重建会先恢复到运行页、再异步读索引：加载期只显示占位，不能 pop
                if (loading) ModuleLoadingPlaceholder() else LaunchedEffect(screen.moduleId) { pop() }
            } else {
                // 真正打开/运行模块时记录最后使用时间，清理页按它分组（重复进入只刷新同一个字段）
                LaunchedEffect(screen.moduleId) {
                    runCatching { vm.markModuleUsed(screen.moduleId) }
                }
                // 默认入口：独立全屏 Activity + 裸 WebView（最贴近手机浏览器）
                // 只有它启动失败或页面加载失败时，才退回 Compose 运行页
                var bareFailed by remember(screen.moduleId) { mutableStateOf(false) }
                var bareReason by remember(screen.moduleId) { mutableStateOf("") }
                val bareLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    val reason = result.data?.getStringExtra(BareModuleActivity.EXTRA_FAILED).orEmpty()
                    val action = result.data?.getStringExtra(BareModuleActivity.EXTRA_ACTION).orEmpty()
                    when {
                        result.resultCode == android.app.Activity.RESULT_OK -> {
                            // 运行页右上角菜单里的「改需求 / 源码」需要回到 Compose 导航栈
                            when (action) {
                                BareModuleActivity.ACTION_REGENERATE -> {
                                    vm.resetGenState()
                                    push(Screen.Generate(module.id))
                                }

                                BareModuleActivity.ACTION_SOURCE -> push(Screen.Editor(module.id))
                                BareModuleActivity.ACTION_BACK -> backToList()
                                else -> pop()
                            }
                        }

                        reason.isNotBlank() -> {
                            bareFailed = true
                            bareReason = reason
                        }

                        else -> pop()
                    }
                }
                LaunchedEffect(screen.moduleId) {
                    val intent = Intent(context, BareModuleActivity::class.java).apply {
                        putExtra(BareModuleActivity.EXTRA_DIR, vm.moduleDir(module.id).absolutePath)
                        putExtra(BareModuleActivity.EXTRA_MODULE_ID, module.id)
                        putExtra(BareModuleActivity.EXTRA_TITLE, module.name)
                    }
                    runCatching { bareLauncher.launch(intent) }.onFailure {
                        bareFailed = true
                        bareReason = "无法启动模块运行页：" + (it.message ?: it.javaClass.simpleName)
                    }
                }
                if (bareFailed) {
                    ModuleRunScreen(
                        module = module,
                        moduleDir = vm.moduleDir(module.id),
                        onBack = { pop() },
                        onEditSource = { push(Screen.Editor(module.id)) },
                        onRegenerate = {
                            vm.resetGenState()
                            push(Screen.Generate(module.id))
                        },
                        onOpenList = { backToList() },
                    )
                } else {
                    // 裸 WebView 全屏页正在启动：这里只铺一层底色和模块名，不渲染任何诊断内容
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .testTag("module-run-placeholder"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = module.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        is Screen.Info -> {
            val module: Module? = modules.firstOrNull { it.id == screen.moduleId }
            if (module == null) {
                if (loading) ModuleLoadingPlaceholder() else LaunchedEffect(screen.moduleId) { pop() }
            } else {
                ModuleInfoScreen(
                    module = module,
                    onBack = { pop() },
                    onSave = { name, description, emoji ->
                        scope.launch {
                            runCatching { vm.renameModule(module.id, name, description, emoji) }
                                .onSuccess {
                                    toast("已保存「$name」")
                                    pop()
                                }
                        }
                    },
                )
            }
        }

        is Screen.Editor -> {
            val module: Module? = modules.firstOrNull { it.id == screen.moduleId }
            if (module == null) {
                if (loading) {
                    ModuleLoadingPlaceholder()
                } else {
                    LaunchedEffect(screen.moduleId) { pop() }
                }
            } else {
                // 源码只在模块真的就绪后读一次；加载期不读盘，模块出现时再取内容
                var initialHtml by remember(module.id) { mutableStateOf(vm.readHtml(module.id)) }
                EditorScreen(
                    moduleName = module.name,
                    initialHtml = initialHtml,
                    onBack = { pop() },
                    onSave = { html ->
                        scope.launch {
                            runCatching { vm.saveHtml(module.id, html) }.onSuccess {
                                initialHtml = html
                                toast("源码已保存")
                            }
                        }
                    },
                )
            }
        }
    }
}

/**
 * 启动加载期的页面占位。
 *
 * 进程重建可能直接恢复到运行 / 改需求 / 源码 / 信息页，而这些页面依赖模块列表；
 * 列表在 IO 线程读完索引之前是空的，此时要显示占位，而不是把页面当成「模块已删除」弹回。
 */
@Composable
private fun ModuleLoadingPlaceholder() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("module-loading-placeholder"),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(32.dp))
    }
}
