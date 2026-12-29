package com.moduleforge.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.moduleforge.app.data.CachedRecommendation
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleBundle
import com.moduleforge.app.data.ModuleEmoji
import com.moduleforge.app.data.ModuleLimits
import com.moduleforge.app.data.ModuleRepository
import com.moduleforge.app.data.ModuleTransfer
import com.moduleforge.app.data.RecommendationCache
import com.moduleforge.app.data.SettingsStore
import com.moduleforge.app.data.WishHistoryStore
import com.moduleforge.app.data.WishOutcome
import com.moduleforge.app.llm.ConnectionReport
import com.moduleforge.app.llm.GenerationException
import com.moduleforge.app.llm.GenerationProgress
import com.moduleforge.app.llm.ImageInputException
import com.moduleforge.app.llm.ImagePreparer
import com.moduleforge.app.llm.LocalWishTemplates
import com.moduleforge.app.llm.MatchCandidate
import com.moduleforge.app.llm.MatchOutcome
import com.moduleforge.app.llm.MatchProgress
import com.moduleforge.app.llm.ModuleCandidate
import com.moduleforge.app.llm.ModuleGenerator
import com.moduleforge.app.llm.PreviousHtmlPolicy
import com.moduleforge.app.llm.WishAdvisor
import com.moduleforge.app.llm.WishContext
import com.moduleforge.app.web.ModuleScopedStorage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException

/** 首页推荐的最小自动刷新间隔：10 分钟。 */
private const val RECOMMENDATION_MIN_INTERVAL_MS = 10 * 60 * 1000L

sealed interface GenState {
    data object Idle : GenState
    data object Running : GenState
    data class Success(val moduleId: String, val notice: String? = null) : GenState
    data class Error(val message: String) : GenState
}

/** 首页许愿前的匹配状态：进行中、命中现成模块、或匹配没做成（可重试/直接生成）。 */
sealed interface MatchState {
    data object Idle : MatchState
    data object Running : MatchState
    /** [wish] 是本次提交给匹配的原始愿望文本，点开命中模块时原样复制到剪贴板。 */
    data class Hit(
        val moduleId: String,
        val moduleName: String,
        val reason: String,
        val wish: String,
    ) : MatchState
    data class Failed(val message: String) : MatchState

    /** 部分命中：卡片绑定 [candidates] 中的第 [index] 个，三个动作都作用于它。 */
    data class Partial(
        val candidates: List<MatchCandidate>,
        val index: Int = 0,
        val wish: String,
        val imageUris: List<Uri> = emptyList(),
    ) : MatchState {
        val current: MatchCandidate get() = candidates[index.coerceIn(0, candidates.lastIndex)]
    }
}

/** 导入结果：单模块 HTML 文件，或一次导入整份合集。 */
sealed interface ImportOutcome {
    data class Single(val module: Module) : ImportOutcome
    data class Bundle(val added: Int, val renamed: Int) : ImportOutcome
}

/** 整库导出结果：写出的模块数，以及因为没有页面源码被跳过的数量。 */
data class BundleExportResult(
    val count: Int,
    val skipped: Int,
)

/** 首页「猜你想做」卡片的展示状态；loading 时 items 为空，由 skeletonCount 决定骨架条目数。 */
data class RecommendationUi(
    val items: List<String> = emptyList(),
    val loading: Boolean = false,
    val fromAi: Boolean = false,
    val notice: String? = null,
    val skeletonCount: Int = 0,
)

class AppViewModel(
    app: Application,
    generator: ModuleGenerator,
    private val advisor: WishAdvisor = WishAdvisor(),
    private val nowProvider: () -> LocalDateTime = { LocalDateTime.now() },
    /** 磁盘 IO 调度器；测试注入 Unconfined 让启动加载与写盘同步完成。 */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : AndroidViewModel(app) {

    /** ViewModelProvider 需要一个 (Application) 构造器来做反射创建，缺了它冷启动就会直接崩。 */
    constructor(app: Application) : this(app, ModuleGenerator())

    /** 测试用：指定磁盘 IO 调度器（例如 Unconfined，让启动加载与写盘同步完成）。 */
    internal constructor(app: Application, io: CoroutineDispatcher) :
        this(app, ModuleGenerator(), io = io)

    private val generator: ModuleGenerator = generator
    private val repo = ModuleRepository(app)
    private val settingsStore = SettingsStore.get(app)
    private val wishHistory = WishHistoryStore(app)
    private val recommendationCache = RecommendationCache(app)
    private var recommendationJob: Job? = null
    /** 当前是否停留在首页；保证「一次进入只请求一次」，重组或旋转不会重复触发。 */
    private var homeEntryActive = false
    private var activeWishEntryId: String? = null

    /** 索引损坏/恢复或写入失败时的可见提示，展示一次后由 UI 清空。 */
    private val _storageNotice = MutableStateFlow<String?>(null)
    val storageNotice: StateFlow<String?> = _storageNotice

    /** 加密存储不可用时设置页要明确显示的原因；可用时为 null。 */
    val settingsStorageWarning: String? = settingsStore.storageWarning

    private val _modules = MutableStateFlow<List<Module>>(emptyList())
    val modules: StateFlow<List<Module>> = _modules

    /** 启动加载中：列表页显示加载态，而不是先闪一下「还没有魔方」。 */
    private val _loading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _loading

    /**
     * 索引写入的串行化闸门。
     *
     * 所有改索引的动作（改名 / 记录使用时间 / 删除 / 导入 / 保存源码 / 拖排序）都在持有它时
     * 「读当前列表 → 算新列表 → 写盘 → 更新 StateFlow」，避免两个协程各算一份列表后互相覆盖。
     */
    private val indexMutex = Mutex()

    /** 启动加载任务（IO 线程）；任何写操作都先等它结束，保证不会用空列表覆盖磁盘索引。 */
    private lateinit var loadJob: Job

    /** 启动读索引失败：此时禁止写索引，避免把空库覆盖到磁盘上。 */
    @Volatile
    private var loadFailed = false

    private val _settings = MutableStateFlow(settingsStore.settings)
    val settings: StateFlow<LlmSettings> = _settings

    private val _genState = MutableStateFlow<GenState>(GenState.Idle)
    val genState: StateFlow<GenState> = _genState

    private val _genProgress = MutableStateFlow(GenerationProgress())
    val genProgress: StateFlow<GenerationProgress> = _genProgress

    private val _matchState = MutableStateFlow<MatchState>(MatchState.Idle)
    val matchState: StateFlow<MatchState> = _matchState

    private val _matchProgress = MutableStateFlow(MatchProgress())
    val matchProgress: StateFlow<MatchProgress> = _matchProgress

    private val _recommendations = MutableStateFlow(RecommendationUi())
    val recommendations: StateFlow<RecommendationUi> = _recommendations

    /** 首页「跳过匹配，直接生成」勾选项：只存在内存里，不落盘，进程重启后回到未勾选。 */
    private val _skipMatching = MutableStateFlow(false)
    val skipMatching: StateFlow<Boolean> = _skipMatching

    private var genJob: Job? = null
    private var matchJob: Job? = null

    init {
        // 进程重启后先把上次成功的推荐读出来：首帧就有内容，不闪空白也不闪骨架
        recommendationCache.load()
            ?.takeIf { it.fromAi && it.suggestions.isNotEmpty() }
            ?.let { cached ->
                _recommendations.value = RecommendationUi(
                    items = cached.suggestions,
                    loading = false,
                    fromAi = true,
                )
            }
        // 启动加载放到 IO：索引损坏时 rebuildFromDisk 会逐个读模块 HTML，主线程读会直接卡启动。
        loadJob = viewModelScope.launch(io) {
            val loaded = try {
                repo.loadAll()
            } catch (e: Exception) {
                // 读不出来时绝不能静默当成空库：后续任何一次写入都会把空列表落盘
                loadFailed = true
                _modules.value = emptyList()
                _loading.value = false
                _storageNotice.value = "读取模块索引失败：${e.message ?: "存储不可用"}。" +
                    "为保护已有数据，本次不会写入索引，请重启 App 后再试。"
                return@launch
            }
            indexMutex.withLock { _modules.value = loaded }
            // 启动时的索引恢复结果要让用户看到，而不是静默变成空库
            _storageNotice.value = indexIssueMessage(repo.lastIndexIssue)
            _loading.value = false
        }
    }

    /** 供测试与内部写操作等待首次加载完成。 */
    suspend fun awaitInitialLoad() {
        loadJob.join()
    }

    fun clearStorageNotice() {
        _storageNotice.value = null
    }

    private fun indexIssueMessage(issue: ModuleRepository.IndexIssue?): String? = when (issue) {
        is ModuleRepository.IndexIssue.RecoveredFromBackup ->
            "模块索引损坏，已用上一份备份恢复；最近一次的排序或改名可能没有保存。"

        is ModuleRepository.IndexIssue.RebuiltFromDisk ->
            "模块索引损坏，已按磁盘上的模块恢复 ${issue.count} 个魔方；原索引文件已保留为 index.json.corrupt- 开头的备份。"

        is ModuleRepository.IndexIssue.Unavailable ->
            "模块索引损坏，原文件已隔离保存；磁盘上也没有可恢复的模块。"

        null -> null
    }

    // ------------------------------------------------------------ settings

    fun saveSettings(newSettings: LlmSettings) {
        settingsStore.settings = newSettings
        _settings.value = settingsStore.settings
    }

    suspend fun testConnection(candidate: LlmSettings): Result<ConnectionReport> = runCatching {
        generator.testConnection(candidate)
    }

    // ------------------------------------------------------------ 愿望推荐

    /**
     * 每次进入首页调用一次：按持久化的 `lastAttemptAt` 判断，10 分钟内直接复用推荐不发请求，
     * 满 10 分钟才自动请求。`lastAttemptAt` 落盘，进程重启后同样生效；
     * 同一次停留内的重组、旋转不会重复触发。
     */
    fun ensureRecommendations() {
        if (homeEntryActive) return
        homeEntryActive = true
        val cached = lastAiRecommendation()
        val lastAttempt = recommendationCache.lastAttemptAt()
        val nowMs = nowMillis()
        val withinWindow = lastAttempt > 0 && nowMs - lastAttempt < RECOMMENDATION_MIN_INTERVAL_MS
        if (withinWindow) {
            // 直接复用：优先上次成功的模型推荐，其次当前展示的条目，最后才是本地模板；不闪骨架
            val items = cached ?: _recommendations.value.items.ifEmpty {
                LocalWishTemplates.forContext(WishContext.from(nowProvider()))
            }
            _recommendations.value = RecommendationUi(
                items = items,
                loading = false,
                fromAi = cached != null,
                notice = if (cached == null) "推荐暂时不可用，先按当前时段给你几条本地建议。" else null,
            )
            return
        }
        refreshRecommendations()
    }

    /** 离开首页时调用：允许下一次进入重新请求，并取消还没完成的推荐请求。 */
    fun onHomeLeft() {
        homeEntryActive = false
        recommendationJob?.cancel()
        recommendationJob = null
    }

    /** 用户主动换一批，或每次进入首页时重新生成；失败时保留上一次的模型推荐，不退回本地模板。 */
    fun refreshRecommendations() {
        if (recommendationJob?.isActive == true) return
        val context = WishContext.from(nowProvider())
        val history = wishHistory.loadAll()
        val local = LocalWishTemplates.forContext(context)
        val currentSettings = _settings.value
        val lastAi = lastAiRecommendation()
        if (!currentSettings.isConfigured) {
            _recommendations.value = RecommendationUi(
                items = lastAi ?: local,
                loading = false,
                fromAi = lastAi != null,
                notice = if (lastAi != null) {
                    "未配置 API Key，暂时无法刷新，保留上一次的推荐。"
                } else {
                    "未配置 API Key，先按当前时段给你几条本地建议。"
                },
            )
            return
        }
        if (history.isEmpty()) {
            _recommendations.value = RecommendationUi(
                items = lastAi ?: local,
                loading = false,
                fromAi = lastAi != null,
                notice = if (lastAi != null) {
                    "还没有愿望记录，暂时无法刷新，保留上一次的推荐。"
                } else {
                    "还没有愿望记录，先按当前时段给你几条本地建议。"
                },
            )
            return
        }
        // 只有真正要发请求时才记时间：手动换一批不受 10 分钟限制，但同样会刷新节流起点
        recommendationCache.markAttempt(nowMillis())
        // 加载中只展示骨架，旧条目先清空；失败时再用 lastAi 恢复
        _recommendations.value = RecommendationUi(
            items = emptyList(),
            loading = true,
            fromAi = false,
            skeletonCount = (lastAi?.size ?: 3).coerceIn(1, 3),
        )
        recommendationJob = viewModelScope.launch {
            val result = advisor.recommend(currentSettings, history, context)
            if (result.fromAi && result.suggestions.isNotEmpty()) {
                val items = result.suggestions.take(3)
                recommendationCache.save(
                    CachedRecommendation(
                        suggestions = items,
                        createdAt = System.currentTimeMillis(),
                        dayKey = context.dayKey,
                        slotKey = context.slotKey,
                        fromAi = true,
                        notice = result.notice,
                    )
                )
                _recommendations.value = RecommendationUi(
                    items = items,
                    loading = false,
                    fromAi = true,
                    notice = result.notice,
                )
            } else if (lastAi != null) {
                // 刷新失败：恢复上一次的模型推荐，只给出失败提示；失败结果不写缓存
                _recommendations.value = RecommendationUi(
                    items = lastAi,
                    loading = false,
                    fromAi = true,
                    notice = "刷新失败，先保留上一次的推荐。",
                )
            } else {
                // 从未成功拿到模型推荐，才允许展示本地兜底
                _recommendations.value = RecommendationUi(
                    items = result.suggestions.ifEmpty { local },
                    loading = false,
                    fromAi = false,
                    notice = result.notice ?: "推荐暂时不可用，先按当前时段给你几条本地建议。",
                )
            }
        }
    }

    /** 当前时间（毫秒），与 [nowProvider] 共用同一个时钟，便于测试推进时间。 */
    private fun nowMillis(): Long =
        nowProvider().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** 当前已展示或已缓存的最后一次模型推荐；本地兜底不算。 */
    private fun lastAiRecommendation(): List<String>? {
        val current = _recommendations.value
        if (current.fromAi && current.items.isNotEmpty()) return current.items
        return recommendationCache.load()
            ?.takeIf { it.fromAi && it.suggestions.isNotEmpty() }
            ?.suggestions
    }

    private fun beginWishEntry(requirement: String): String? = runCatching {
        wishHistory.append(requirement.trim(), System.currentTimeMillis(), WishOutcome.PENDING).id
    }.getOrNull()

    private fun finishWishEntry(outcome: WishOutcome) {
        val id = activeWishEntryId ?: return
        activeWishEntryId = null
        runCatching { wishHistory.updateOutcome(id, outcome) }
    }

    // ------------------------------------------------------------ modules

    fun moduleById(id: String): Module? = _modules.value.firstOrNull { it.id == id }

    fun readHtml(id: String): String = repo.readHtml(id)

    fun moduleDir(id: String): java.io.File = repo.moduleDir(id)

    /** 重命名模块、编辑说明与图标；名称为空时忽略（UI 侧已拦截）。 */
    suspend fun renameModule(
        id: String,
        name: String,
        description: String,
        emoji: String = ModuleEmoji.DEFAULT,
    ) {
        val cleaned = name.trim().take(ModuleLimits.NAME_LENGTH)
        if (cleaned.isBlank()) return
        val now = System.currentTimeMillis()
        persist { list ->
            list.map {
                if (it.id == id) {
                    it.copy(
                        name = cleaned,
                        description = description.trim().take(ModuleLimits.DESCRIPTION_LENGTH),
                        emoji = ModuleEmoji.sanitize(emoji),
                        updatedAt = now,
                    )
                } else {
                    it
                }
            }
        }
    }

    /** 拖动过程中的实时换位，只在内存中调整，松手后再落盘。 */
    fun moveModule(from: Int, to: Int) {
        val list = _modules.value.toMutableList()
        if (from !in list.indices || to !in list.indices || from == to) return
        list.add(to, list.removeAt(from))
        _modules.value = list
    }

    /** 拖动结束后持久化当前顺序。 */
    suspend fun persistOrder() {
        loadJob.join()
        ensureWritable()
        // 顺序已经是内存里的最新排列，只需要写盘（不再覆盖内存）
        indexMutex.withLock { writeIndexLocked(_modules.value) }
    }

    suspend fun deleteModule(id: String) {
        deleteModules(listOf(id))
    }

    /**
     * 批量删除：模块目录 + 按 id 存的 KV / 渲染缓存全部清掉。
     *
     * 次序：**先写索引、再删目录**。反过来的话，索引写失败会留下「目录已经没了、索引还在」
     * 的半完成状态（列表里点开会是空白页）。写索引失败时这里直接抛出，磁盘保持原样。
     */
    suspend fun deleteModules(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val targets = ids.toSet()
        persist { list -> list.filterNot { it.id in targets } }
        withContext(io) {
            targets.forEach { id ->
                repo.deleteModule(id)
                // 模块 id 会随合集导出/导入原样往返：KV 与渲染兼容缓存不按 id 一起清掉，
                // 删除后用同一个 id 重新导入就会读回上一次的旧数据
                ModuleScopedStorage.clear(getApplication(), id)
            }
        }
    }

    /** 打开 / 运行模块时记录最后使用时间，并立刻落盘（清理页按它分组）。 */
    suspend fun markModuleUsed(id: String) {
        val now = System.currentTimeMillis()
        persist { list ->
            list.map {
                if (it.id == id) it.copy(lastUsedAt = now, usageUntracked = false) else it
            }
        }
    }

    suspend fun saveHtml(id: String, html: String) {
        withContext(io) { repo.writeHtml(id, html) }
        val now = System.currentTimeMillis()
        persist { list ->
            list.map { if (it.id == id) it.copy(updatedAt = now) else it }
        }
    }

    // ------------------------------------------------------------ 导入 / 导出（SAF）

    /**
     * 把单个模块导出成与「导出全部」同一套结构的 JSON（`modules` 里只有一条）。
     *
     * 导出索引字段（id / 名称 / 需求 / 图标 / 创建与更新时间 / 最后使用时间 / 使用记录状态）
     * 与完整原文源码，导入时按同一套合并策略还原，不会丢字段。
     */
    suspend fun exportModuleTo(uri: Uri, moduleId: String): Result<Unit> = withContext(io) {
        runCatching {
            loadJob.join()
            val module = moduleById(moduleId) ?: throw IllegalStateException("模块不存在，可能已被删除。")
            val html = repo.readHtml(moduleId)
            if (html.isBlank()) throw IllegalStateException("模块内容为空，无法导出。")
            val content = ModuleBundle.build(listOf(module to html))
            val resolver = getApplication<Application>().contentResolver
            val stream = resolver.openOutputStream(uri, "wt")
                ?: throw IllegalStateException("无法写入所选文件，请换个位置重试。")
            stream.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        }
    }

    /** 从 SAF 选中的文件导入：App 导出的 .json（单条或整库）走合并逻辑，普通 .html 按单模块导入。 */
    suspend fun importFrom(uri: Uri): Result<ImportOutcome> = withContext(io) {
        runCatching {
            loadJob.join()
            val resolver = getApplication<Application>().contentResolver
            val bytes = ModuleTransfer.readBytes(resolver, uri, ModuleBundle.MAX_BUNDLE_BYTES)
            if (ModuleBundle.isBundle(bytes)) {
                importBundle(ModuleBundle.parse(bytes))
            } else {
                ImportOutcome.Single(
                    importSingle(bytes, ModuleTransfer.displayName(resolver, uri))
                )
            }
        }
    }

    /**
     * 一次性导出全部模块到单个合集文件。
     *
     * 没有页面源码的空模块会被跳过（导出后也打不开），返回值里带上跳过数量。
     */
    suspend fun exportAllTo(uri: Uri): Result<BundleExportResult> = withContext(io) {
        runCatching {
            loadJob.join()
            val all = _modules.value
            if (all.isEmpty()) throw IllegalStateException("还没有魔方可以导出。")
            val entries = all.mapNotNull { module ->
                repo.readHtml(module.id).takeIf { it.isNotBlank() }?.let { module to it }
            }
            if (entries.isEmpty()) throw IllegalStateException("模块内容为空，无法导出。")
            val content = ModuleBundle.build(entries)
            val resolver = getApplication<Application>().contentResolver
            val stream = resolver.openOutputStream(uri, "wt")
                ?: throw IllegalStateException("无法写入所选文件，请换个位置重试。")
            stream.use { it.write(content.toByteArray(Charsets.UTF_8)) }
            BundleExportResult(count = entries.size, skipped = all.size - entries.size)
        }
    }

    private suspend fun importSingle(bytes: ByteArray, fileName: String?): Module {
        val prepared = ModuleTransfer.prepareImport(bytes, fileName)
        val now = System.currentTimeMillis()
        val id = repo.newId()
        repo.writeHtml(id, prepared.html)
        var created: Module? = null
        try {
            persist { list ->
                val module = Module(
                    id = id,
                    name = ModuleTransfer.uniqueName(prepared.name, list.map { it.name }.toSet()),
                    description = "",
                    requirement = "",
                    createdAt = now,
                    updatedAt = now,
                    usesAI = prepared.html.contains("native.ai"),
                    emoji = ModuleEmoji.DEFAULT,
                    // 外部导入的模块没有可信的使用记录，清理页里单独标注，不冒充「从未使用」
                    usageUntracked = true,
                )
                created = module
                listOf(module) + list
            }
        } catch (e: Exception) {
            // 索引没写成：把刚写下的目录删掉，不留孤儿
            runCatching { repo.deleteModule(id) }
            throw e
        }
        return created ?: throw IllegalStateException("导入失败，请重试。")
    }

    /**
     * 合并合集：先算好全部 id / 名称，再逐个写文件，最后一次性落索引。
     *
     * 任何一步失败都把已写入的模块目录删掉、索引恢复成导入前的原文，界面上只会看到一次失败提示，
     * 不会留下「一半导入」的模块库。索引写入是原子的（见 [ModuleRepository.saveAll]），
     * 因此恢复原文只是把内存里的列表与磁盘对齐，不会产生半截 JSON。
     */
    private suspend fun importBundle(entries: List<ModuleBundle.Entry>): ImportOutcome {
        loadJob.join()
        val snapshot = repo.readIndexRaw()
        val written = mutableListOf<String>()
        var outcome: ImportOutcome? = null
        try {
            indexMutex.withLock {
                val current = _modules.value
                val plan = ModuleBundle.planMerge(current, entries, repo::newId)
                plan.html.forEach { (id, html) ->
                    repo.writeHtml(id, html)
                    written.add(id)
                }
                commitIndexLocked(plan.modules, current)
                outcome = ImportOutcome.Bundle(added = plan.added, renamed = plan.renamed)
            }
        } catch (e: Exception) {
            runCatching {
                withContext(io) { written.forEach { repo.deleteModule(it) } }
            }
            runCatching {
                indexMutex.withLock {
                    repo.restoreIndexRaw(snapshot)
                    _modules.value = repo.loadAll()
                }
            }
            throw e
        }
        return outcome ?: throw IllegalStateException("导入失败，请重试。")
    }

    /** 索引写入统一走这里：IO 线程 + 失败可见提示，状态只在写成功后更新。 */
    private suspend fun persist(transform: (List<Module>) -> List<Module>): Boolean {
        loadJob.join()
        ensureWritable()
        return indexMutex.withLock {
            val current = _modules.value
            val next = transform(current)
            if (next == current) return@withLock false
            commitIndexLocked(next, current)
            true
        }
    }

    /** 启动读索引失败时禁止写入：否则会把「读不出来的库」当成空库覆盖掉。 */
    private fun ensureWritable() {
        if (loadFailed) {
            throw IllegalStateException("模块索引读取失败，已停止写入以保护已有数据，请重启 App")
        }
    }

    /** 必须持有 [indexMutex] 时调用：写盘成功后才更新内存态。 */
    private suspend fun writeIndexLocked(list: List<Module>) {
        try {
            withContext(io) { repo.saveAll(list) }
        } catch (e: Exception) {
            _storageNotice.value = "保存失败：${e.message ?: "存储空间不可写"}，本次改动没有写入磁盘。"
            throw e
        }
    }

    /**
     * 写盘并更新内存态。
     *
     * 拖拽排序只在内存里换位（[moveModule]），不受 [indexMutex] 保护：如果写盘期间用户正在拖动，
     * 这里不能把内存顺序直接覆盖回快照的顺序，否则松手后 `persistOrder` 会把被抹掉的顺序落盘。
     * 内容和顺序分开处理：内容以刚写入的为准，顺序保留内存里的最新排列。
     */
    private suspend fun commitIndexLocked(list: List<Module>, snapshot: List<Module>) {
        writeIndexLocked(list)
        val memory = _modules.value
        _modules.value = if (memory == snapshot) list else mergeOrder(memory, list)
    }

    private fun mergeOrder(memory: List<Module>, persisted: List<Module>): List<Module> {
        val byId = persisted.associateBy { it.id }
        val reordered = memory.mapNotNull { byId[it.id] }
        // 数量对不上说明不只是顺序变化（有增删），以写盘结果为准
        return if (reordered.size == persisted.size) reordered else persisted
    }

    // ------------------------------------------------------------ generation

    fun resetGenState() {
        genJob?.cancel()
        genJob = null
        matchJob?.cancel()
        matchJob = null
        _genState.value = GenState.Idle
        _genProgress.value = GenerationProgress()
        _matchState.value = MatchState.Idle
        _matchProgress.value = MatchProgress()
    }

    /** 用户主动取消生成：中止请求并回到可编辑状态。 */
    fun cancelGeneration() {
        genJob?.cancel()
        genJob = null
        _genState.value = GenState.Idle
        _genProgress.value = GenerationProgress()
    }

    // ------------------------------------------------------------ 许愿前的匹配

    /**
     * 首页许愿入口：先看现有模块里有没有能直接满足的。
     *
     * - 勾选了「跳过匹配，直接生成」：不做匹配，直接走原有生成流程；
     * - 模块库为空 / 没配置 Key：匹配没有意义，直接走原有生成流程；
     * - 命中：停在 [MatchState.Hit]，等用户打开现成模块（不会再自动生成）；
     * - 未命中：自动按原有流程生成；
     * - 匹配失败（网络、解析、超时）：停在 [MatchState.Failed]，提示用户重试，不卡住。
     */
    fun startWish(requirement: String, imageUris: List<Uri> = emptyList()) {
        if (_genState.value is GenState.Running) return
        if (_matchState.value is MatchState.Running) return
        // 每次首页提交都先记入愿望历史，结果（成功/命中/失败）确定后再更新
        activeWishEntryId = beginWishEntry(requirement)
        val candidates = matchCandidates()
        val currentSettings = _settings.value
        if (_skipMatching.value || candidates.isEmpty() || !currentSettings.isConfigured) {
            _matchState.value = MatchState.Idle
            generate(requirement, null, imageUris, activeWishEntryId)
            return
        }
        launchMatch(requirement, imageUris, candidates, currentSettings)
    }

    /** 勾选状态只影响下一次点击，不会打断已经在进行的匹配请求。 */
    fun setSkipMatching(enabled: Boolean) {
        _skipMatching.value = enabled
    }

    /** 匹配失败后点「重试匹配」：按按钮语义重新匹配，不受勾选项影响。 */
    fun retryMatching(requirement: String, imageUris: List<Uri> = emptyList()) {
        if (_genState.value is GenState.Running) return
        if (_matchState.value is MatchState.Running) return
        val candidates = matchCandidates()
        val currentSettings = _settings.value
        if (candidates.isEmpty() || !currentSettings.isConfigured) {
            // 没有可匹配的对象时重试没有意义，按原流程生成（沿用既有提示）
            startWish(requirement, imageUris)
            return
        }
        // 上一次匹配已经记为失败时，重试算一次新的提交
        if (activeWishEntryId == null) activeWishEntryId = beginWishEntry(requirement)
        launchMatch(requirement, imageUris, candidates, currentSettings)
    }

    private fun matchCandidates(): List<ModuleCandidate> = _modules.value.map {
        ModuleCandidate(id = it.id, name = it.name, description = it.description)
    }

    /** 部分命中：换下一个候选，三个动作仍绑定新的当前候选。 */
    fun switchMatchCandidate() {
        val state = _matchState.value as? MatchState.Partial ?: return
        _matchState.value = state.copy(
            index = PartialMatchPolicy.nextIndex(state.index, state.candidates.size),
        )
    }

    /** 部分命中：融合新需求改造当前候选。描述与 HTML 在这一次请求里一起返回、一起落盘。 */
    fun redoWithMatchCandidate() {
        val state = _matchState.value as? MatchState.Partial ?: return
        val candidate = state.current
        generate(
            state.wish,
            candidate.moduleId,
            state.imageUris,
            activeWishEntryId,
            fusionMode = true,
        )
    }

    /** 部分命中：忽略现有模块，直接生成新魔方。 */
    fun createFromMatchCandidate() {
        val state = _matchState.value as? MatchState.Partial ?: return
        generate(state.wish, null, state.imageUris, activeWishEntryId)
    }

    /**
     * 部分命中：直接打开当前候选。未满足的需求不落成模块待办（模块表没有该字段，成本高），
     * 而是让这次许愿保持「进行中」，下次在许愿历史里还能看到原文接着做。
     */
    fun markMatchOpened() {
        if (_matchState.value !is MatchState.Partial) return
        finishWishEntry(WishOutcome.PENDING)
        _matchState.value = MatchState.Idle
    }

    /** 取消匹配并回到可编辑状态（不生成）。 */
    fun cancelMatching() {
        matchJob?.cancel()
        matchJob = null
        _matchProgress.value = MatchProgress()
        _matchState.value = MatchState.Idle
    }

    /** 用户改写了愿望：旧的命中/失败提示已经过期，直接收起。 */
    fun clearMatchNotice() {
        if (_matchState.value !is MatchState.Running) _matchState.value = MatchState.Idle
    }

    private fun launchMatch(
        requirement: String,
        imageUris: List<Uri>,
        candidates: List<ModuleCandidate>,
        currentSettings: LlmSettings,
    ) {
        matchJob?.cancel()
        _genState.value = GenState.Idle
        _genProgress.value = GenerationProgress()
        _matchProgress.value = MatchProgress()
        _matchState.value = MatchState.Running
        matchJob = viewModelScope.launch {
            try {
                val outcome = generator.matchExistingModule(
                    settings = currentSettings,
                    requirement = requirement,
                    modules = candidates,
                    onProgress = { progress -> _matchProgress.value = progress },
                )
                when (outcome) {
                    is MatchOutcome.Hit -> {
                        _matchState.value = MatchState.Hit(
                            moduleId = outcome.moduleId,
                            moduleName = outcome.moduleName,
                            reason = outcome.reason,
                            wish = requirement,
                        )
                        finishWishEntry(WishOutcome.MATCHED)
                    }

                    is MatchOutcome.Partial -> {
                        // 部分覆盖：停在卡片等用户三选一，许愿记录保持「进行中」以便下次看到
                        _matchState.value = MatchState.Partial(
                            candidates = outcome.candidates,
                            index = 0,
                            wish = requirement,
                            imageUris = imageUris,
                        )
                    }

                    MatchOutcome.None -> {
                        _matchState.value = MatchState.Idle
                        generate(requirement, null, imageUris, activeWishEntryId)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 用户已经取消时不要再把状态改回失败
                ensureActive()
                _matchState.value = MatchState.Failed(matchFailureMessage(e))
                finishWishEntry(WishOutcome.FAILED)
            } finally {
                _matchProgress.value = MatchProgress()
            }
        }
    }

    private fun matchFailureMessage(e: Exception): String {
        val reason = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
        return "暂时无法判断有没有现成的魔方：$reason"
    }

    /**
     * @param targetId 为空时新建模块；否则在该模块基础上按新需求重新生成。
     * @param imageUris 用户附加的参考图片，会在发送前统一压缩编码。
     * @param wishEntryId 首页这次提交对应的历史记录 id；非首页入口（改需求）为空。
     */
    fun generate(
        requirement: String,
        targetId: String?,
        imageUris: List<Uri> = emptyList(),
        wishEntryId: String? = null,
        /** 仅「部分命中 → 融合改造」为 true：同一次请求要求模型给出概括整体能力的新描述。 */
        fusionMode: Boolean = false,
    ) {
        if (_genState.value is GenState.Running) return
        if (wishEntryId != null) activeWishEntryId = wishEntryId
        // 开始生成后，之前的命中/失败提示不再有效
        _matchState.value = MatchState.Idle
        val currentSettings = _settings.value
        val previousHtml = targetId?.let { repo.readHtml(it) }?.takeIf { it.isNotBlank() }
        // 旧源码偏大或被截断时必须让用户看见，不能静默处理
        val previousNotice = previousHtml?.let { PreviousHtmlPolicy.prepare(it).notice }
        _genState.value = GenState.Running
        _genProgress.value = GenerationProgress(previousNotice = previousNotice)

        genJob = viewModelScope.launch {
            try {
                val images = if (imageUris.isEmpty()) {
                    emptyList()
                } else {
                    withContext(Dispatchers.IO) {
                        ImagePreparer(getApplication()).prepareAll(imageUris)
                    }
                }
                val generated = generator.generateStream(
                    settings = currentSettings,
                    requirement = requirement,
                    previousHtml = previousHtml,
                    previousUsesAi = targetId?.let { id -> _modules.value.firstOrNull { it.id == id }?.usesAI },
                    previousEmoji = targetId?.let { id -> _modules.value.firstOrNull { it.id == id }?.emoji },
                    images = images,
                    fusionDescription = fusionMode,
                    onProgress = { progress ->
                        _genProgress.value = progress.copy(previousNotice = previousNotice)
                    },
                )
                // 模型没给有效 emoji 时沿用原图标，避免每次重生成都换图标
                val previousEmoji = targetId?.let { id -> _modules.value.firstOrNull { it.id == id }?.emoji }
                val emoji = if (targetId != null && generated.emoji == ModuleEmoji.DEFAULT && !previousEmoji.isNullOrBlank()) {
                    previousEmoji
                } else {
                    generated.emoji
                }
                // 普通重新生成只更新内容：名称与说明沿用用户当前设置；
                // 融合改造例外——用这次同一份输出里的 description（概括旧能力 + 新需求）覆盖
                val existing = targetId?.let { id -> _modules.value.firstOrNull { it.id == id } }
                val freshDescription = generated.description.trim()
                val useFreshDescription = fusionMode && freshDescription.isNotBlank()
                val descriptionNotice =
                    if (fusionMode && !useFreshDescription) "模型未返回新的模块描述，已保留原描述" else null
                val savedId = saveGenerated(
                    targetId = targetId,
                    requirement = requirement,
                    name = existing?.name ?: generated.name,
                    description = if (useFreshDescription) {
                        freshDescription
                    } else {
                        existing?.description ?: generated.description
                    },
                    html = generated.html,
                    usesAI = generated.usesAI,
                    emoji = emoji,
                )
                _genProgress.value = GenerationProgress()
                val notice = listOfNotNull(generated.searchNotice, previousNotice, descriptionNotice)
                    .joinToString(" ")
                    .ifBlank { null }
                _genState.value = GenState.Success(savedId, notice)
                finishWishEntry(WishOutcome.SUCCESS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImageInputException) {
                _genProgress.value = GenerationProgress()
                _genState.value = GenState.Error("图片处理失败：${e.message ?: "无法处理所选图片"}")
                finishWishEntry(WishOutcome.FAILED)
            } catch (e: GenerationException) {
                _genProgress.value = GenerationProgress()
                _genState.value = GenState.Error(e.message ?: "生成失败，请重试。")
                finishWishEntry(WishOutcome.FAILED)
            } catch (e: Exception) {
                _genProgress.value = GenerationProgress()
                _genState.value = GenState.Error("生成失败：${e.message ?: "未知错误"}，请重试。")
                finishWishEntry(WishOutcome.FAILED)
            }
        }
    }

    private suspend fun saveGenerated(
        targetId: String?,
        requirement: String,
        name: String,
        description: String,
        html: String,
        usesAI: Boolean,
        emoji: String,
    ): String {
        val now = System.currentTimeMillis()
        val existing = targetId?.let { id -> _modules.value.firstOrNull { it.id == id } }
        val module = if (existing != null) {
            existing.copy(
                name = name,
                description = description,
                requirement = requirement,
                updatedAt = now,
                usesAI = usesAI,
                emoji = ModuleEmoji.sanitize(emoji),
            )
        } else {
            Module(
                id = repo.newId(),
                name = name,
                description = description,
                requirement = requirement,
                createdAt = now,
                updatedAt = now,
                usesAI = usesAI,
                emoji = ModuleEmoji.sanitize(emoji),
            )
        }
        withContext(io) { repo.writeHtml(module.id, html) }
        try {
            persist { list ->
                if (list.any { it.id == module.id }) {
                    // 重新生成只更新内容，不改变它在列表中的位置
                    list.map { if (it.id == module.id) module else it }
                } else {
                    listOf(module) + list
                }
            }
        } catch (e: Exception) {
            if (existing == null) runCatching { repo.deleteModule(module.id) }
            throw e
        }
        return module.id
    }
}
