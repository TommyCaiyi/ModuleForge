package com.moduleforge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.moduleforge.app.data.Module
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleListScreen(
    modules: List<Module>,
    onBack: () -> Unit,
    onOpen: (Module) -> Unit,
    onEditSource: (Module) -> Unit,
    onRegenerate: (Module) -> Unit,
    onEditInfo: (Module) -> Unit,
    onDelete: (Module) -> Unit,
    onExport: (Module) -> Unit,
    onExportAll: () -> Unit,
    onImport: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onOrderCommit: () -> Unit,
    onOpenCleanup: () -> Unit = {},
    /** 索引还在后台加载：此时不能把「空列表」当成「还没有魔方」。 */
    loading: Boolean = false,
) {
    var pendingDelete by remember { mutableStateOf<Module?>(null) }
    var topMenuExpanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    // 过滤只影响展示：底层列表顺序始终是用户拖动排序后的结果，清空关键字即恢复
    val display = filterModules(modules, query)

    // 拖动排序状态：dragId 是被按住的那张卡片，dragOffset 是相对它当前槽位的位移
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    // 卡片高度只用于拖动时的换位判断，不需要参与重组，用普通 Map 避免布局阶段的快照写入
    val heights = remember { HashMap<String, Int>() }
    val spacingPx = with(LocalDensity.current) { 12.dp.toPx() }
    val lastDragEndAt = remember { mutableLongStateOf(0L) }
    val haptic = LocalHapticFeedback.current
    val currentModules by rememberUpdatedState(modules)
    val currentQuery by rememberUpdatedState(query)

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Column {
                        Text("愿望魔方", style = MaterialTheme.typography.titleLarge)
                        val subtitle = when {
                            loading && modules.isEmpty() -> "正在加载…"
                            modules.isEmpty() -> "还没有魔方"
                            query.isBlank() -> "共 ${modules.size} 个魔方 · 长按卡片可拖动排序"
                            else -> "找到 ${display.size} 个魔方 · 共 ${modules.size} 个"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    Box {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { topMenuExpanded = true }
                                .testTag("more-entry"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = "更多",
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = topMenuExpanded,
                            onDismissRequest = { topMenuExpanded = false },
                            modifier = Modifier.testTag("more-menu"),
                        ) {
                            DropdownMenuItem(
                                text = { Text("清理模块") },
                                leadingIcon = {
                                    Icon(Icons.Filled.CleaningServices, contentDescription = null)
                                },
                                onClick = {
                                    topMenuExpanded = false
                                    onOpenCleanup()
                                },
                                modifier = Modifier.testTag("menu-cleanup"),
                            )
                            DropdownMenuItem(
                                text = { Text("导入模块") },
                                leadingIcon = {
                                    Icon(Icons.Filled.FileOpen, contentDescription = null)
                                },
                                onClick = {
                                    topMenuExpanded = false
                                    onImport()
                                },
                                modifier = Modifier.testTag("menu-import"),
                            )
                            DropdownMenuItem(
                                text = { Text("导出全部") },
                                leadingIcon = {
                                    Icon(Icons.Filled.SaveAlt, contentDescription = null)
                                },
                                onClick = {
                                    topMenuExpanded = false
                                    onExportAll()
                                },
                                modifier = Modifier.testTag("menu-export-all"),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (modules.isNotEmpty()) {
                ModuleSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            when {
                loading && modules.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }
                modules.isEmpty() -> EmptyState(
                    modifier = Modifier.fillMaxSize(),
                    onGoWish = onBack,
                )
                display.isEmpty() -> NoMatchState(
                    modifier = Modifier.fillMaxSize(),
                    keyword = query.trim(),
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(display, key = { _, module -> module.id }) { _, module ->
                        val isDragging = dragId == module.id
                        Box(
                            modifier = Modifier
                                .zIndex(if (isDragging) 1f else 0f)
                                .graphicsLayer {
                                    translationY = if (isDragging) dragOffset else 0f
                                    shadowElevation = if (isDragging) 16f else 0f
                                }
                                .onGloballyPositioned { coordinates ->
                                    heights[module.id] = coordinates.size.height
                                }
                                .pointerInput(module.id) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            dragId = module.id
                                            dragOffset = 0f
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        onDragEnd = {
                                            dragId = null
                                            dragOffset = 0f
                                            lastDragEndAt.longValue = System.currentTimeMillis()
                                            onOrderCommit()
                                        },
                                        onDragCancel = {
                                            dragId = null
                                            dragOffset = 0f
                                            lastDragEndAt.longValue = System.currentTimeMillis()
                                            onOrderCommit()
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount.y
                                            // 搜索时只在「看得见的卡片」之间换位，再折算回完整列表的下标：
                                            // 隐藏模块之间的相对顺序不受影响，清空关键字后仍然按新顺序展示
                                            val full = currentModules
                                            val list = filterModules(full, currentQuery)
                                            val from = list.indexOfFirst { it.id == module.id }
                                            val myHeight = heights[module.id]
                                            if (from >= 0 && myHeight != null) {
                                                val direction = if (dragOffset > 0f) 1 else -1
                                                val target = from + direction
                                                val targetHeight =
                                                    if (target in list.indices) heights[list[target].id] else null
                                                if (targetHeight != null) {
                                                    val threshold = (myHeight + targetHeight) / 2f + spacingPx
                                                    val crossed = if (direction > 0) {
                                                        dragOffset >= threshold
                                                    } else {
                                                        dragOffset <= -threshold
                                                    }
                                                    if (crossed) {
                                                        val fromFull = full.indexOfFirst { it.id == module.id }
                                                        val targetFull =
                                                            full.indexOfFirst { it.id == list[target].id }
                                                        if (fromFull >= 0 && targetFull >= 0) {
                                                            onMove(fromFull, targetFull)
                                                        }
                                                        dragOffset -= direction * (targetHeight + spacingPx)
                                                    }
                                                }
                                            }
                                        },
                                    )
                                }
                        ) {
                            ModuleCard(
                                module = module,
                                isDragging = isDragging,
                                onOpen = {
                                    // 长按拖动松手后不要顺带触发「打开」
                                    if (System.currentTimeMillis() - lastDragEndAt.longValue > 300) {
                                        onOpen(module)
                                    }
                                },
                                onEditInfo = { onEditInfo(module) },
                                onEditSource = { onEditSource(module) },
                                onRegenerate = { onRegenerate(module) },
                                onDelete = { pendingDelete = module },
                                onExport = { onExport(module) },
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { module ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除模块") },
            text = { Text("确定删除「${module.name}」吗？源码与模块内保存的数据都会被清除，此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(module)
                    pendingDelete = null
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }

}

/** 关键字过滤：匹配模块名或描述，忽略大小写；空关键字返回原列表。 */
internal fun filterModules(modules: List<Module>, keyword: String): List<Module> {
    val key = keyword.trim()
    if (key.isEmpty()) return modules
    return modules.filter {
        it.name.contains(key, ignoreCase = true) || it.description.contains(key, ignoreCase = true)
    }
}

@Composable
private fun ModuleSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.testTag("module-search-field"),
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        textStyle = MaterialTheme.typography.bodyMedium,
        placeholder = {
            Text("搜索模块名或描述", style = MaterialTheme.typography.bodyMedium)
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.testTag("module-search-clear"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "清空搜索",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
    )
}

@Composable
private fun ModuleCard(
    module: Module,
    isDragging: Boolean,
    onOpen: () -> Unit,
    onEditInfo: () -> Unit,
    onEditSource: () -> Unit,
    onRegenerate: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit,
) {
    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isDragging) 8.dp else 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("module-card-${module.id}"),
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(38.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = module.emoji,
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = module.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (module.usesAI) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "AI",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier
                                    .background(
                                        MaterialTheme.colorScheme.primaryContainer,
                                        RoundedCornerShape(6.dp),
                                    )
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Text(
                        text = formatTime(module.updatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (module.description.isNotBlank()) {
                Text(
                    text = module.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 48.dp, end = 12.dp, top = 4.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActionText("编辑", Icons.Filled.Edit, onClick = onEditInfo)
                ActionText("源码", Icons.Filled.Code, onClick = onEditSource)
                ActionText("改需求", Icons.Filled.Refresh, onClick = onRegenerate)
                ActionText("导出", Icons.Filled.FileDownload, onClick = onExport)
                ActionText("删除", Icons.Filled.Delete, onClick = onDelete)
            }
        }
    }
}

@Composable
private fun ActionText(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 6.dp),
        modifier = Modifier.height(32.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(3.dp))
        Text(text, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier, onGoWish: () -> Unit) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Extension,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(56.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text("还没有许过愿望", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "回首页许个愿，例如「一个番茄钟」「记账本」「喝水提醒」，魔方会把它做成可直接运行的小工具。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onGoWish) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("去许愿")
        }
    }
}

@Composable
private fun NoMatchState(modifier: Modifier = Modifier, keyword: String) {
    Column(
        modifier = modifier
            .padding(32.dp)
            .testTag("module-search-empty"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text("没有匹配「$keyword」的魔方", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "换个关键字试试，或清空搜索查看全部魔方。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatTime(millis: Long): String {
    if (millis <= 0L) return ""
    val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    return "更新于 " + fmt.format(Date(millis))
}
