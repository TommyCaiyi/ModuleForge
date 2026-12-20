package com.moduleforge.app.ui

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.moduleforge.app.BuildConfig
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.llm.ConnectionReport
import com.moduleforge.app.llm.GenerationException
import org.junit.Assert.assertTrue
import java.io.File
import kotlin.math.abs
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 设置页：删掉两段说明、标题加限定语、连接测试收紧为「两步都过才算成功」、底部版本与版权。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class SettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setSettings(
        onTest: suspend (LlmSettings) -> Result<ConnectionReport> = {
            Result.success(ConnectionReport("连接成功（model=qwen-vl-plus），文本回复：「正常」"))
        },
    ) {
        composeRule.setContent {
            ModuleForgeTheme {
                SettingsScreen(
                    settings = LlmSettings(
                        baseUrl = "https://example.com/v1",
                        model = "qwen-vl-plus",
                        apiKey = "sk-test-key",
                    ),
                    onSave = {},
                    onTest = onTest,
                    onBack = {},
                )
            }
        }
    }

    private fun exists(text: String): Boolean =
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `removed explanation blocks no longer show`() {
        setSettings()

        // 「云端大模型」标题下那段说明
        composeRule.onNodeWithText("默认使用阿里云百炼", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("多模态图片输入需要视觉模型", substring = true).assertDoesNotExist()
        // 底部带锁图标那块（含紧随其后的发送说明）
        composeRule.onNodeWithText("EncryptedSharedPreferences", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("生成请求会直接把需求发送到", substring = true).assertDoesNotExist()
        // 标题本身还在
        composeRule.onNodeWithText("云端大模型").assertExists()
    }

    @Test
    fun `field labels carry the tightened qualifiers`() {
        setSettings()

        composeRule.onNodeWithText("Base URL（OpenAI 兼容接口）", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("模型名（必须支持图片多模态输入）", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("API Key", useUnmergedTree = true).assertExists()
        // 输入内容与按钮保持原样
        composeRule.onNodeWithText("https://example.com/v1").assertExists()
        composeRule.onNodeWithText("qwen-vl-plus").assertExists()
        composeRule.onNodeWithText("恢复默认地址").assertExists()
        composeRule.onNodeWithText("保存并测试").assertExists()
        composeRule.onNodeWithText("保存设置").assertExists()
    }

    @Test
    fun `footer shows version from BuildConfig and copyright`() {
        setSettings()

        composeRule.onNodeWithTag("settings-footer")
            .assertExists()
            .assert(hasText("版本 ${BuildConfig.VERSION_NAME}", substring = true))
            .assert(hasText("© 2026 愿望魔方", substring = true))
    }

    @Test
    fun `footer is truly centred horizontally`() {
        setSettings()

        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val footer = composeRule.onNodeWithTag("settings-footer").getUnclippedBoundsInRoot()
        val leftGap = footer.left.value - root.left.value
        val rightGap = root.right.value - footer.right.value

        assertTrue("左右留白应近似相等：left=$leftGap right=$rightGap", abs(leftGap - rightGap) <= 1f)
        // 不能被拉满整行（那就成了靠 padding 的假居中）
        val footerWidth = footer.right.value - footer.left.value
        val rootWidth = root.right.value - root.left.value
        assertTrue("版权行应贴合文字宽度而不是撑满：$footerWidth / $rootWidth", footerWidth < rootWidth * 0.9f)
        assertTrue("版权行不应贴着左边缘：left=$leftGap", leftGap > rootWidth / 4f)
    }

    @Test
    fun `footer hugs the page bottom when content is short`() {
        setSettings()

        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val footer = composeRule.onNodeWithTag("settings-footer").getUnclippedBoundsInRoot()
        val bottomGap = root.bottom.value - footer.bottom.value

        assertTrue("内容不满一屏时应贴近页面底部，实际 gap=$bottomGap", bottomGap in 0f..24f)
        // 内容区仍然在上方，没有被版权行遮住
        val saveButton = composeRule.onNodeWithText("保存设置").getUnclippedBoundsInRoot()
        assertTrue("版权行应在「保存设置」下方", footer.top.value >= saveButton.bottom.value)
    }

    @Test
    fun `settings source never hardcodes the version string`() {
        val screenSource = File("src/main/java/com/moduleforge/app/ui/SettingsScreen.kt")
        assertTrue("找不到设置页源码：${screenSource.absolutePath}", screenSource.isFile)
        assertTrue(
            "设置页应从 BuildConfig 读版本号",
            screenSource.readText().contains("BuildConfig.VERSION_NAME"),
        )

        // 整个 main 源码里不允许出现写死的 1.2.3x 版本串（注释里的历史版本号不算字符串）
        val mainDir = File("src/main")
        val offenders = mainDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { f ->
                Regex("\"[^\"\\n]*1\\.2\\.3\\d[^\"\\n]*\"").findAll(f.readText())
                    .map { "${f.path} -> ${it.value}" }
                    .asSequence()
            }
            .toList()
        assertTrue("源码里不应写死版本号：$offenders", offenders.isEmpty())
    }

    @Test
    fun `image rejection shows an error result with the image reason`() {
        setSettings(
            onTest = {
                Result.failure(
                    GenerationException("图片多模态测试未通过：该模型不支持图片多模态输入。"),
                )
            },
        )

        composeRule.onNodeWithText("保存并测试").performClick()
        composeRule.waitUntil(5_000L) { exists("图片多模态测试未通过") }

        composeRule.onNodeWithTag("settings-test-result").assertExists()
        composeRule.onNodeWithText("该模型不支持图片多模态输入", substring = true).assertExists()
    }

    @Test
    fun `both steps passing shows a success result`() {
        setSettings(
            onTest = {
                Result.success(
                    ConnectionReport("连接成功（model=qwen-vl-plus），文本回复：「正常」\n图片多模态测试通过：图片输入可用。"),
                )
            },
        )

        composeRule.onNodeWithText("保存并测试").performClick()
        composeRule.waitUntil(5_000L) { exists("图片多模态测试通过") }

        composeRule.onNodeWithTag("settings-test-result").assertExists()
        composeRule.onNodeWithText("连接成功", substring = true).assertExists()
    }
}
