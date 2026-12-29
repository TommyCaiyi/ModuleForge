package com.moduleforge.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moduleforge.app.llm.GenerationProgress
import com.moduleforge.app.llm.MatchProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 许愿页与改需求页共用同一套表单，两份文案分别对应「愿望魔方」与「修改需求」的语境。 */
private enum class GenerateMode { WISH, REDO }

private class GenerateCopy(
    val headline: String?,
    val hint: String?,
    val placeholder: String,
    val primaryAction: String,
    val retryAction: String,
    val runningLabel: String,
    val errorTitle: String,
    val missingKeyHint: String,
)

private val WISH_COPY = GenerateCopy(
    headline = null,
    hint = "说说你想要的东西，或正碰上的麻烦；魔方会自己想办法，把它做成点开就能用的小工具。",
    placeholder = "例如：一个提醒我喝水的魔方",
    primaryAction = "凝成魔方",
    retryAction = "再试一次",
    runningLabel = "正在实现愿望…",
    errorTitle = "愿望没能实现",
    missingKeyHint = "还没配置大模型 Key，许愿前先设置一下。",
)

private val REDO_COPY = GenerateCopy(
    headline = "想怎么改？",
    hint = null,
    placeholder = "写下你要的功能，或你遇到的麻烦",
    primaryAction = "修改模块",
    retryAction = "重新生成",
    runningLabel = "正在生成…",
    errorTitle = "生成失败",
    missingKeyHint = "尚未配置 API Key，生成前请先设置。",
)

/**
 * App 首页：许愿。输入愿望（可附参考图片）后先生成魔方。
 * 提交时会先判断模块库里有没有能直接满足的模块，命中的话提示用户打开现成的；
 * 按钮下方的「跳过匹配，直接生成」勾选项可以跳过这一步，直接生成。
 * 右上角依次是「模块列表」与「大模型配置」入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    requirement: String,
    onRequirementChange: (String) -> Unit,
    images: List<Uri>,
    onAddImages: () -> Unit,
    onRemoveImage: (Uri) -> Unit,
    genState: GenState,
    progress: GenerationProgress,
    hasApiKey: Boolean,
    onGenerate: (String) -> Unit,
    onCancel: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenList: () -> Unit,
    matchState: MatchState = MatchState.Idle,
    matchProgress: MatchProgress = MatchProgress(),
    skipMatching: Boolean = false,
    onSkipMatchingChange: (Boolean) -> Unit = {},
    onRetryMatch: () -> Unit = {},
    onCancelMatch: () -> Unit = {},
    onDismissMatch: () -> Unit = {},
    onOpenModule: (String) -> Unit = {},
    onRedoMatch: () -> Unit = {},
    onCreateMatch: () -> Unit = {},
    onSwitchMatch: () -> Unit = {},
    onMatchOpened: () -> Unit = {},
    recommendations: RecommendationUi = RecommendationUi(),
    onRefreshRecommendations: () -> Unit = {},
    onPickRecommendation: (String) -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text("愿望魔方", style = MaterialTheme.typography.titleLarge)
                },
                actions = {
                    IconButton(onClick = onOpenList) {
                        Icon(Icons.AutoMirrored.Filled.List, contentDescription = "模块列表")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "设置")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        GenerateContent(
            padding = padding,
            copy = WISH_COPY,
            moduleName = null,
            requirement = requirement,
            onRequirementChange = onRequirementChange,
            images = images,
            onAddImages = onAddImages,
            onRemoveImage = onRemoveImage,
            genState = genState,
            progress = progress,
            hasApiKey = hasApiKey,
            onGenerate = onGenerate,
            onCancel = onCancel,
            onOpenSettings = onOpenSettings,
            matchState = matchState,
            matchProgress = matchProgress,
            skipMatching = skipMatching,
            onSkipMatchingChange = onSkipMatchingChange,
            onRetryMatch = onRetryMatch,
            onCancelMatch = onCancelMatch,
            onDismissMatch = onDismissMatch,
            onOpenModule = onOpenModule,
            onRedoMatch = onRedoMatch,
            onCreateMatch = onCreateMatch,
            onSwitchMatch = onSwitchMatch,
            onMatchOpened = onMatchOpened,
            recommendations = recommendations,
            onRefreshRecommendations = onRefreshRecommendations,
            onPickRecommendation = onPickRecommendation,
        )
    }
}

/** 修改已有模块的需求：沿用原有标题、文案与返回行为。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenerateScreen(
    moduleName: String,
    requirement: String,
    onRequirementChange: (String) -> Unit,
    images: List<Uri>,
    onAddImages: () -> Unit,
    onRemoveImage: (Uri) -> Unit,
    genState: GenState,
    progress: GenerationProgress,
    hasApiKey: Boolean,
    onBack: () -> Unit,
    onGenerate: (String) -> Unit,
    onCancel: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(text = "修改需求", style = MaterialTheme.typography.titleLarge)
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        GenerateContent(
            padding = padding,
            copy = REDO_COPY,
            moduleName = moduleName,
            requirement = requirement,
            onRequirementChange = onRequirementChange,
            images = images,
            onAddImages = onAddImages,
            onRemoveImage = onRemoveImage,
            genState = genState,
            progress = progress,
            hasApiKey = hasApiKey,
            onGenerate = onGenerate,
            onCancel = onCancel,
            onOpenSettings = onOpenSettings,
        )
    }
}

@Composable
private fun GenerateContent(
    padding: PaddingValues,
    copy: GenerateCopy,
    moduleName: String?,
    requirement: String,
    onRequirementChange: (String) -> Unit,
    images: List<Uri>,
    onAddImages: () -> Unit,
    onRemoveImage: (Uri) -> Unit,
    genState: GenState,
    progress: GenerationProgress,
    hasApiKey: Boolean,
    onGenerate: (String) -> Unit,
    onCancel: () -> Unit,
    onOpenSettings: () -> Unit,
    matchState: MatchState = MatchState.Idle,
    matchProgress: MatchProgress = MatchProgress(),
    skipMatching: Boolean = false,
    onSkipMatchingChange: (Boolean) -> Unit = {},
    onRetryMatch: () -> Unit = {},
    onCancelMatch: () -> Unit = {},
    onDismissMatch: () -> Unit = {},
    onOpenModule: (String) -> Unit = {},
    onRedoMatch: () -> Unit = {},
    onCreateMatch: () -> Unit = {},
    onSwitchMatch: () -> Unit = {},
    onMatchOpened: () -> Unit = {},
    recommendations: RecommendationUi = RecommendationUi(),
    onRefreshRecommendations: () -> Unit = {},
    onPickRecommendation: (String) -> Unit = {},
) {
    val running = genState is GenState.Running
    val matching = matchState is MatchState.Running
    // 匹配与生成都不会让输入继续变动，避免「匹配的是旧愿望」
    val busy = running || matching
    val error = (genState as? GenState.Error)?.message
    val context = LocalContext.current

    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    // 本次提交是否还允许自动滚动；用户手动上滑查看历史后置为 false，直到下一次提交
    var autoScrollAllowed by remember { mutableStateOf(true) }
    // 结果区与输入容器在滚动内容里的纵坐标（px），由布局回调写入
    val statusTopPx = remember { intArrayOf(0) }
    val composerTopPx = remember { intArrayOf(0) }

    val statusKey = when {
        matching -> "matching"
        running -> "running"
        matchState is MatchState.Hit -> "hit"
        matchState is MatchState.Failed -> "failed"
        error != null -> "error"
        else -> null
    }

    // 状态切换后等新卡片完成一次布局，再把结果区顶部滚到视口顶部附近
    LaunchedEffect(statusKey) {
        if (statusKey == null || !autoScrollAllowed) return@LaunchedEffect
        withFrameNanos { }
        // 等待布局的这一帧里用户可能已经开始上滑，尊重这次手动操作
        if (!autoScrollAllowed) return@LaunchedEffect
        val margin = with(density) { 8.dp.toPx() }
        val target = (statusTopPx[0] - margin).roundToInt().coerceIn(0, scrollState.maxValue)
        scrollState.animateScrollTo(target)
    }

    fun submit(text: String) {
        autoScrollAllowed = true
        onGenerate(text.trim())
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .imePadding()
            // 用户向下拖动（即上滑查看前面的内容）时，本次提交内不再自动拉回结果区
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val draggingDown = event.changes.any { change ->
                            change.pressed &&
                                change.position.y - change.previousPosition.y > 4f
                        }
                        if (draggingDown) autoScrollAllowed = false
                    }
                }
            }
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("wish-form"),
    ) {
        if (moduleName != null) {
            Text(
                text = "当前模块：$moduleName",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
        }

        if (!hasApiKey) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = copy.missingKeyHint,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenSettings) { Text("去设置") }
                }
            }
        }

        if (copy.headline != null) {
            Text(
                text = copy.headline,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        if (copy.headline != null && copy.hint != null) {
            Spacer(Modifier.height(4.dp))
        }
        if (copy.hint != null) {
            Text(
                text = copy.hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        if (moduleName == null &&
            (recommendations.items.isNotEmpty() || recommendations.loading)
        ) {
            RecommendationCard(
                state = recommendations,
                enabled = !busy,
                onRefresh = onRefreshRecommendations,
                onPick = onPickRecommendation,
            )
            Spacer(Modifier.height(12.dp))
        }

        ComposerCard(
            copy = copy,
            requirement = requirement,
            onRequirementChange = onRequirementChange,
            images = images,
            onAddImages = onAddImages,
            onRemoveImage = onRemoveImage,
            enabled = !busy,
            busy = busy,
            isError = error != null,
            showDirectToggle = moduleName == null,
            skipMatching = skipMatching,
            onSkipMatchingChange = onSkipMatchingChange,
            onSubmit = { submit(requirement) },
            onInputFocus = {
                scope.launch {
                    val margin = with(density) { 8.dp.toPx() }
                    val target = (composerTopPx[0] - margin)
                        .roundToInt()
                        .coerceIn(0, scrollState.maxValue)
                    scrollState.animateScrollTo(target)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { composerTopPx[0] = it.positionInParent().y.toInt() },
        )

        // 处理过程与匹配结果都放在这个容器里，提交/状态切换时整体滚到可视区域
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wish-status-area")
                .onGloballyPositioned { coordinates ->
                    statusTopPx[0] = coordinates.positionInParent().y.toInt()
                },
        ) {
            // 匹配状态只出现在许愿页（moduleName == null），改需求页保持原样
            if (moduleName == null) {
                when (matchState) {
                    MatchState.Idle -> Unit
                    MatchState.Running -> {
                        Spacer(Modifier.height(12.dp))
                        MatchRunningCard(
                            progress = matchProgress,
                            onCancel = onCancelMatch,
                        )
                    }

                    is MatchState.Hit -> {
                        Spacer(Modifier.height(12.dp))
                        MatchHitCard(
                            hit = matchState,
                            onOpen = {
                                copyWishToClipboard(context, matchState.wish)
                                onOpenModule(matchState.moduleId)
                            },
                            onDismiss = onDismissMatch,
                        )
                    }

                    is MatchState.Partial -> {
                        Spacer(Modifier.height(12.dp))
                        PartialMatchCard(
                            state = matchState,
                            onOpen = {
                                copyWishToClipboard(context, matchState.wish)
                                onMatchOpened()
                                onOpenModule(matchState.current.moduleId)
                            },
                            onRedo = onRedoMatch,
                            onCreate = onCreateMatch,
                            onSwitch = onSwitchMatch,
                            onDismiss = onDismissMatch,
                        )
                    }

                    is MatchState.Failed -> {
                        Spacer(Modifier.height(12.dp))
                        MatchFailedCard(
                            message = matchState.message,
                            onRetry = {
                                autoScrollAllowed = true
                                onRetryMatch()
                            },
                        )
                    }
                }
            }

            if (running) {
                Spacer(Modifier.height(12.dp))
                GenerationProgressCard(
                    progress = progress,
                    runningLabel = copy.runningLabel,
                    onCancel = onCancel,
                )
            }

            if (error != null && !running) {
                Spacer(Modifier.height(14.dp))
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("generation-error-card"),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(copy.errorTitle, style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        Spacer(Modifier.height(40.dp))
    }
}

/**
 * 首页「猜你想做」推荐卡片：展示 1-3 条愿望短句。
 * 点击整行把愿望填进输入框，右侧「生成」直接发起许愿；右上角可以手动换一批。
 */
@Composable
private fun RecommendationCard(
    state: RecommendationUi,
    enabled: Boolean,
    onRefresh: () -> Unit,
    onPick: (String) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wish-recommendation-card"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Lightbulb,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("猜你想做", style = MaterialTheme.typography.titleSmall)
                if (!state.fromAi && !state.loading) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "本地建议",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                // 转圈与刷新按钮在同一个 32dp 槽位里互斥显示，切换时布局尺寸不变
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("wish-recommendation-actions"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.loading) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(14.dp)
                                .testTag("wish-recommendation-loading"),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        IconButton(
                            onClick = onRefresh,
                            enabled = enabled,
                            modifier = Modifier
                                .size(32.dp)
                                .testTag("wish-recommendation-refresh"),
                        ) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = "换一批",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            if (state.loading) {
                // 加载中只显示空白骨架，不保留旧条目；数量与高度和真实条目一致
                val transition = rememberInfiniteTransition(label = "recommendation-skeleton")
                val alpha by transition.animateFloat(
                    initialValue = 0.25f,
                    targetValue = 0.7f,
                    animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                        animation = androidx.compose.animation.core.tween(650),
                        repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
                    ),
                    label = "recommendation-skeleton-alpha",
                )
                repeat(state.skeletonCount.coerceIn(1, 3)) { index ->
                    RecommendationSkeletonRow(alpha = alpha, index = index)
                }
            } else {
                state.items.forEach { item ->
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clickable(enabled = enabled) { onPick(item) }
                            .testTag("wish-recommendation-item"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = item,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            if (state.loading) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "正在结合你的习惯想一想…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.notice?.let { notice ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = notice,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 与真实条目同高（40dp）的空白骨架，透明度随无限动画脉动。 */
@Composable
private fun RecommendationSkeletonRow(alpha: Float, index: Int) {
    val fraction = when (index % 3) {
        0 -> 0.72f
        1 -> 0.55f
        else -> 0.64f
    }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .testTag("wish-recommendation-skeleton"),
    ) {
        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(20.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha)
                    ),
            )
        }
    }
}

/**
 * 首页与改需求页共用的输入容器：多行输入在上，参考图、直接生成开关与发送按钮
 * 收在容器底部同一条工具条里，避免控件散落在页面上。
 */@Composable
private fun ComposerCard(
    copy: GenerateCopy,
    requirement: String,
    onRequirementChange: (String) -> Unit,
    images: List<Uri>,
    onAddImages: () -> Unit,
    onRemoveImage: (Uri) -> Unit,
    enabled: Boolean,
    busy: Boolean,
    isError: Boolean,
    showDirectToggle: Boolean,
    skipMatching: Boolean,
    onSkipMatchingChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onInputFocus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val canSubmit = enabled && requirement.isNotBlank()
    val sendLabel = if (isError) copy.retryAction else copy.primaryAction

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = colors.surface,
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = colors.outlineVariant.copy(alpha = 0.7f),
        ),
        shadowElevation = 1.dp,
        modifier = modifier.testTag("wish-composer"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            if (images.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    images.forEach { uri ->
                        ImageThumb(uri = uri, removable = enabled) { onRemoveImage(uri) }
                    }
                }
            }

            BasicTextField(
                value = requirement,
                onValueChange = onRequirementChange,
                enabled = enabled,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 200.dp)
                    .onFocusChanged { state -> if (state.isFocused) onInputFocus() }
                    .testTag("wish-input"),
                decorationBox = { innerTextField ->
                    Box(modifier = Modifier.fillMaxWidth()) {
                        if (requirement.isEmpty()) {
                            Text(
                                text = copy.placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                        innerTextField()
                    }
                },
            )

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .border(1.dp, colors.outline.copy(alpha = 0.7f), CircleShape)
                        .clickable(enabled = enabled && images.size < 4) { onAddImages() }
                        .testTag("composer-attach"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = "添加参考图片",
                        modifier = Modifier.size(24.dp),
                    )
                }
                if (showDirectToggle) {
                    Spacer(Modifier.width(10.dp))
                    DirectTogglePill(
                        checked = skipMatching,
                        enabled = enabled,
                        onCheckedChange = onSkipMatchingChange,
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(if (canSubmit) colors.primary else colors.surfaceVariant)
                        .clickable(enabled = canSubmit) { onSubmit() }
                        .testTag("composer-send"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = colors.primary,
                        )
                    } else {
                        Icon(
                            Icons.Filled.ArrowUpward,
                            contentDescription = sendLabel,
                            tint = if (canSubmit) colors.onPrimary else colors.onSurfaceVariant,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 工具条里的「直接生成」开关，胶囊造型与截图里的工具条按钮一致。 */
@Composable
private fun DirectTogglePill(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(shape)
            .background(
                if (checked) colors.primary.copy(alpha = 0.12f) else colors.surfaceVariant.copy(alpha = 0.6f)
            )
            .border(
                width = 1.dp,
                color = if (checked) colors.primary.copy(alpha = 0.5f) else colors.outlineVariant,
                shape = shape,
            )
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .testTag("skip-match-toggle")
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.AutoAwesome,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = if (checked) colors.primary else colors.onSurfaceVariant,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "直接生成",
            style = MaterialTheme.typography.labelLarge,
            color = if (checked) colors.primary else colors.onSurface,
        )
    }
}

@Composable
private fun ImageThumb(
    uri: Uri,
    removable: Boolean,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                    BitmapFactory.decodeStream(stream, null, options)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    Box(modifier = Modifier.size(76.dp)) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxSize(),
        ) {
            val image = bitmap
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = "参考图片",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "图片",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (removable) {
            // 触摸热区 48dp，视觉圆点 20dp：点得中，又不遮住缩略图内容
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(48.dp)
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.TopEnd,
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 2.dp, end = 2.dp)
                        .size(20.dp)
                        .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                        .testTag("image-remove-dot"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "移除图片",
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MatchRunningCard(
    progress: MatchProgress,
    onCancel: () -> Unit,
) {
    var elapsedSec by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = System.currentTimeMillis()
        while (true) {
            elapsedSec = (System.currentTimeMillis() - start) / 1000
            delay(500)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("match-running-card"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "正在看看有没有现成的魔方",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel) { Text("取消") }
            }
            Text(
                text = "对照已有魔方的名字与说明判断，不会只按关键词匹配。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = buildString {
                    append("已用时 ")
                    append(elapsedSec)
                    append("s")
                    if (progress.receivedChars > 0) {
                        append(" · 已收到 ")
                        append(progress.receivedChars)
                        append(" 字")
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 用户点开命中的魔方时，把本次提交的愿望原文放进系统剪贴板，进模块后可直接粘贴。
 * 只在点击时调用；剪贴板服务不可用（极少数定制系统）时静默跳过，不打断进入流程。
 */
private fun copyWishToClipboard(context: Context, wish: String) {
    if (wish.isBlank()) return
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("愿望魔方", wish))
}

@Composable
private fun MatchHitCard(
    hit: MatchState.Hit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("match-hit-card"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "已有魔方能满足这个愿望",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(text = "「${hit.moduleName}」", style = MaterialTheme.typography.titleMedium)
            if (hit.reason.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = hit.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onOpen,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("打开这个魔方")
                }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    }
}

/**
 * 部分命中卡片：说明覆盖了哪些、缺哪些，并把三个动作绑定在当前候选上。
 * 覆盖率 ≥ [PartialMatchPolicy.REDO_THRESHOLD] 时主推荐「融合改造」，否则主推荐「新建」。
 */
@Composable
private fun PartialMatchCard(
    state: MatchState.Partial,
    onOpen: () -> Unit,
    onRedo: () -> Unit,
    onCreate: () -> Unit,
    onSwitch: () -> Unit,
    onDismiss: () -> Unit,
) {
    val candidate = state.current
    val prefersRedo = PartialMatchPolicy.prefersRedo(candidate)
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("match-partial-card"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "已有魔方能覆盖一部分",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (state.candidates.size > 1) {
                    Text(
                        text = "${state.index + 1}/${state.candidates.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(text = "「${candidate.moduleName}」", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                text = PartialMatchPolicy.coverageLine(candidate),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("match-partial-diff"),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = PartialMatchPolicy.recommendation(candidate),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("match-partial-recommendation"),
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (prefersRedo) {
                    Button(
                        onClick = onRedo,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).testTag("match-partial-redo"),
                    ) { Text("融合改造") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = onCreate,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).testTag("match-partial-create"),
                    ) { Text("直接新建") }
                } else {
                    Button(
                        onClick = onCreate,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).testTag("match-partial-create"),
                    ) { Text("直接新建") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = onRedo,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).testTag("match-partial-redo"),
                    ) { Text("融合改造") }
                }
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onOpen, modifier = Modifier.testTag("match-partial-open")) {
                    Text("直接打开")
                }
                if (state.candidates.size > 1) {
                    TextButton(onClick = onSwitch, modifier = Modifier.testTag("match-partial-switch")) {
                        Text("换一个候选")
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("取消") }
            }
            Text(
                text = "直接打开不会处理本次新需求：不生成模块待办，愿望会留在「进行中」历史里。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MatchFailedCard(
    message: String,
    onRetry: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("match-failed-card"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.ErrorOutline,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "暂时没能判断有没有现成的魔方",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(text = message, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onRetry, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("重试匹配")
            }
        }
    }
}

@Composable
private fun GenerationProgressCard(
    progress: GenerationProgress,
    runningLabel: String,
    onCancel: () -> Unit,
) {
    var elapsedSec by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = System.currentTimeMillis()
        while (true) {
            elapsedSec = (System.currentTimeMillis() - start) / 1000
            delay(500)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("generation-progress-card"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(runningLabel, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text("取消") }
            }
            Text(
                text = "${progress.stageLabel} · 已用时 ${elapsedSec}s",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            progress.previousNotice?.let { notice ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = notice,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.testTag("previous-source-notice"),
                )
            }
            Spacer(Modifier.height(8.dp))

            if (progress.reasoningTail.isNotBlank()) {
                Text(
                    text = "思考过程",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                StreamTail(
                    text = progress.reasoningTail,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    maxHeight = 96.dp,
                )
                Spacer(Modifier.height(6.dp))
            }

            if (progress.contentTail.isNotBlank()) {
                Text(
                    text = "输出内容",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                StreamTail(
                    text = progress.contentTail,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxHeight = 132.dp,
                )
            }

            if (progress.contentTail.isBlank() && progress.reasoningTail.isBlank()) {
                Text(
                    text = "正在等待模型返回第一个字符…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            Spacer(Modifier.height(6.dp))
            Text(
                text = "离开本页会自动取消请求；超过 300 秒没有新数据会判定超时。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StreamTail(text: String, color: Color, maxHeight: androidx.compose.ui.unit.Dp) {
    val scrollState = rememberScrollState()
    LaunchedEffect(text) { scrollState.scrollTo(scrollState.maxValue) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .verticalScroll(scrollState),
    ) {
        Text(
            text = text,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
    }
}
