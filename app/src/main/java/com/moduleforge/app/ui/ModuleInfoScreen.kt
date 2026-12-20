package com.moduleforge.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moduleforge.app.data.Module

private val EMOJI_OPTIONS = listOf(
    "🧩", "🧰", "✅", "📝", "🖼️", "📅", "📄", "💰", "💪", "🍅", "🎯", "🎵",
)

private const val NAME_LIMIT = 40
private const val DESCRIPTION_LIMIT = 200

/**
 * 编辑模块名称与说明。名称必填且限长，说明可留空。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleInfoScreen(
    module: Module,
    onBack: () -> Unit,
    onSave: (name: String, description: String, emoji: String) -> Unit,
) {
    var name by remember(module.id) { mutableStateOf(module.name) }
    var description by remember(module.id) { mutableStateOf(module.description) }
    var emoji by remember(module.id) { mutableStateOf(module.emoji) }
    val emojiOptions = remember(module.id, module.emoji) {
        (listOf(module.emoji) + EMOJI_OPTIONS).distinct()
    }

    val trimmedName = name.trim()
    val nameError = when {
        trimmedName.isEmpty() -> "名称不能为空"
        trimmedName.length > NAME_LIMIT -> "名称最多 $NAME_LIMIT 个字"
        else -> null
    }
    val descriptionError =
        if (description.trim().length > DESCRIPTION_LIMIT) "说明最多 $DESCRIPTION_LIMIT 个字" else null
    val canSave = nameError == null && descriptionError == null

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("编辑模块信息") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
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
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = emoji, style = MaterialTheme.typography.headlineMedium)
                Column {
                    Text("模块图标", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "点选下方图标，不选则沿用当前图标",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                emojiOptions.forEach { option ->
                    val selected = option == emoji
                    Surface(
                        onClick = { emoji = option },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        border = if (selected) {
                            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                        } else {
                            null
                        },
                        modifier = Modifier
                            .size(44.dp)
                            .semantics { contentDescription = "图标 $option" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(text = option, style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(NAME_LIMIT * 2) },
                label = { Text("名称") },
                singleLine = true,
                isError = nameError != null,
                supportingText = { Text(nameError ?: "${trimmedName.length}/$NAME_LIMIT") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it.take(DESCRIPTION_LIMIT * 2) },
                label = { Text("说明（可留空）") },
                minLines = 3,
                maxLines = 6,
                isError = descriptionError != null,
                supportingText = {
                    Text(descriptionError ?: "${description.trim().length}/$DESCRIPTION_LIMIT")
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { onSave(trimmedName, description.trim(), emoji) },
                enabled = canSave,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("保存")
            }
        }
    }
}
