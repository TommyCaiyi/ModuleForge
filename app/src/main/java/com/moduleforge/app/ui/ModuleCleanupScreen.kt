package com.moduleforge.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleUsage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 模块清理页：按「多久没用过」分组，支持单条勾选、全选与批量删除。
 *
 * 分组互不重叠；升级前没有使用记录的旧模块单独成组（[ModuleUsage.Bucket.UNTRACKED]），
 * 不会被算成「从未使用」。最近 7 天用过的模块不列入清理候选，只在页尾给出数量。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleCleanupScreen(
    modules: List<Module>,
    onBack: () -> Unit,
    onDelete: (List<String>) -> Unit,
    now: Long = System.currentTimeMillis(),
) {
    val groups = ModuleUsage.group(modules, now)
    val recent = groups.first { it.bucket == ModuleUsage.Bucket.USED_RECENTLY }
    val cleanupGroups = groups.filter { it.bucket != ModuleUsage.Bucket.USED_RECENTLY && it.modules.isNotEmpty() }
    val candidates = groups
        .filter { it.bucket != ModuleUsage.Bucket.USED_RECENTLY }
        .flatMap { it.modules }

    var selected by remember { mutableStateOf(setOf<String>()) }
    var pendingDelete by remember { mutableStateOf(false) }
    val selectedIds = modules.map { it.id }.filter { it in selected }.toSet()
    val allSelected = candidates.isNotEmpty() && candidates.all { it.id in selected }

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
                        Text("清理模块", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = if (modules.isEmpty()) "还没有魔方" else "按最后使用时间分组 · 共 ${modules.size} 个魔方",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = {
            if (modules.isNotEmpty()) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = {
                                selected = if (allSelected) {
                                    emptySet()
                                } else {
                                    candidates.map { it.id }.toSet()
                                }
                            },
                            modifier = Modifier.testTag("cleanup-select-all"),
                        ) {
                            Text(if (allSelected) "取消全选" else "全选")
                        }
                        Text(
                            text = "已选 ${selectedIds.size} 个",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { pendingDelete = true },
                            enabled = selectedIds.isNotEmpty(),
                            modifier = Modifier.testTag("cleanup-delete-button"),
                        ) {
                            Text("删除选中（${selectedIds.size}）")
                        }
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        if (modules.isEmpty()) {
            CleanupEmptyState(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("cleanup-screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "intro") {
                Text(
                    text = "勾选要清理的魔方后统一删除。删除会清除模块源码与模块内保存的数据，不可撤销；" +
                        "升级前的旧模块没有可信的使用记录，单独归入「使用记录未知」，不会被当成从未使用。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (cleanupGroups.isEmpty()) {
                item(key = "nothing") {
                    Text(
                        text = "没有需要清理的魔方，最近都在用。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            cleanupGroups.forEach { group ->
                item(key = "header-${group.bucket}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = group.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${group.modules.size} 个",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(group.modules.size, key = { group.modules[it].id }) { index ->
                    val module = group.modules[index]
                    CleanupRow(
                        module = module,
                        checked = module.id in selected,
                        onToggle = {
                            selected = if (module.id in selected) {
                                selected - module.id
                            } else {
                                selected + module.id
                            }
                        },
                    )
                }
            }

            if (recent.modules.isNotEmpty()) {
                item(key = "recent") {
                    Text(
                        text = "另有 ${recent.modules.size} 个魔方最近 7 天内用过，未列入清理范围。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (pendingDelete) {
        AlertDialog(
            onDismissRequest = { pendingDelete = false },
            title = { Text("批量删除") },
            text = {
                Text(
                    "确定删除选中的 ${selectedIds.size} 个魔方吗？源码与模块内保存的数据（设置、记录）都会被清除，此操作不可撤销。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val ids = selectedIds.toList()
                        pendingDelete = false
                        selected = emptySet()
                        onDelete(ids)
                    },
                    modifier = Modifier.testTag("cleanup-confirm-delete"),
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun CleanupRow(
    module: Module,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .testTag("cleanup-item-${module.id}")
                .padding(start = 8.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = { onToggle() },
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = module.emoji,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = module.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = usageLabel(module),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 每行的时间说明：有记录就写真实时间，没有记录就明确标注，不做猜测。 */
internal fun usageLabel(module: Module): String = when {
    module.usageUntracked ->
        "使用记录未知（升级前或导入）· 更新于 ${formatDate(module.updatedAt)}"

    module.lastUsedAt == null ->
        "从未打开过 · 创建于 ${formatDate(module.createdAt)}"

    else -> "最后使用 ${formatDate(module.lastUsedAt)}"
}

private fun formatDate(millis: Long): String {
    if (millis <= 0L) return "未知时间"
    return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(millis))
}

@Composable
private fun CleanupEmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.CleaningServices,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(56.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text("还没有魔方", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "回首页许个愿，生成过的魔方和它们的使用时间都会出现在这里。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
