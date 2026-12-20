package com.moduleforge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.moduleforge.app.BuildConfig
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.llm.ConnectionReport
import kotlinx.coroutines.launch

private val SettingsPagePadding = 16.dp

private enum class TestTone { OK, ERROR }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: LlmSettings,
    onSave: (LlmSettings) -> Unit,
    onTest: suspend (LlmSettings) -> Result<ConnectionReport>,
    onBack: () -> Unit,
    /** 加密存储不可用时的明确提示（来自 SettingsStore）；可用时为 null。 */
    storageWarning: String? = null,
) {
    var baseUrl by rememberSaveable(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var model by rememberSaveable(settings.model) { mutableStateOf(settings.model) }
    // API Key 是敏感信息：只放在内存里，不进 SavedState（否则会随 Bundle 落进系统状态文件）
    var apiKey by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var keyVisible by rememberSaveable { mutableStateOf(false) }

    var testing by remember { mutableStateOf(false) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    var testTone by remember { mutableStateOf<TestTone?>(null) }

    val scope = rememberCoroutineScope()
    val current = LlmSettings(baseUrl = baseUrl, model = model, apiKey = apiKey)

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = { Text("设置", style = MaterialTheme.typography.titleLarge) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        // 先量出可视高度，再据此给底部版权行留出「贴底」的补白：
        // 内容不满一屏时补白把版权行推到底部，内容超出一屏时补白归零、版权行随内容一起滚动。
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            val viewportHeight = maxHeight
            val density = LocalDensity.current
            var contentHeight by remember { mutableStateOf(0.dp) }
            var footerHeight by remember { mutableStateOf(0.dp) }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = SettingsPagePadding, vertical = SettingsPagePadding / 2),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { contentHeight = with(density) { it.height.toDp() } },
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("云端大模型", style = MaterialTheme.typography.titleMedium)
                    storageWarning?.let { warning ->
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings-storage-warning"),
                        ) {
                            Text(
                                text = warning,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Base URL（OpenAI 兼容接口）") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                        ),
                    )

                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text("模型名（必须支持图片多模态输入）") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    )

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API Key") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        visualTransformation = if (keyVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        trailingIcon = {
                            IconButton(onClick = { keyVisible = !keyVisible }) {
                                Icon(
                                    imageVector = if (keyVisible) {
                                        Icons.Filled.VisibilityOff
                                    } else {
                                        Icons.Filled.Visibility
                                    },
                                    contentDescription = if (keyVisible) "隐藏" else "显示",
                                )
                            }
                        },
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = {
                                baseUrl = LlmSettings.DEFAULT_BASE_URL
                                model = LlmSettings.DEFAULT_MODEL
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("恢复默认地址") }
                        Button(
                            onClick = {
                                onSave(current)
                                scope.launch {
                                    testing = true
                                    testMessage = null
                                    testTone = null
                                    val result = onTest(current)
                                    testing = false
                                    result.onSuccess { report ->
                                        // 文本与图片两步都通过才会走到这里
                                        testTone = TestTone.OK
                                        testMessage = report.message
                                    }.onFailure {
                                        testTone = TestTone.ERROR
                                        testMessage = it.message ?: "连接失败"
                                    }
                                }
                            },
                            enabled = !testing,
                            modifier = Modifier.weight(1f),
                        ) {
                            if (testing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text("保存并测试")
                        }
                    }

                    testMessage?.let { message ->
                        val tone = testTone
                        Surface(
                            color = when (tone) {
                                TestTone.OK -> MaterialTheme.colorScheme.primaryContainer
                                else -> MaterialTheme.colorScheme.errorContainer
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings-test-result"),
                        ) {
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    Button(
                        onClick = {
                            onSave(current)
                            onBack()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("保存设置") }
                }

                // 内容不满一屏：补白把版权行推到底部；内容超出一屏：补白归零，版权行随内容滚动
                val bottomGap =
                    viewportHeight - SettingsPagePadding - contentHeight - footerHeight
                Spacer(Modifier.height(if (bottomGap < 12.dp) 12.dp else bottomGap))

                Text(
                    text = "版本 ${BuildConfig.VERSION_NAME}　© 2026 愿望魔方",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .onSizeChanged { footerHeight = with(density) { it.height.toDp() } }
                        .testTag("settings-footer"),
                )
            }
        }
    }
}
