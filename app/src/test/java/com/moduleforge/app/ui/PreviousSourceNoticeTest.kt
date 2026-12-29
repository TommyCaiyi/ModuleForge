package com.moduleforge.app.ui

import kotlinx.coroutines.Dispatchers
import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleRepository
import com.moduleforge.app.llm.GeneratedModule
import com.moduleforge.app.llm.GenerationProgress
import com.moduleforge.app.llm.ImagePayload
import com.moduleforge.app.llm.ModuleGenerator
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * 改需求时旧模块偏大：必须整段发送并给出可见提示，不能静默截断。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class PreviousSourceNoticeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeGenerator : ModuleGenerator() {
        override suspend fun generateStream(
            settings: LlmSettings,
            requirement: String,
            previousHtml: String?,
            previousUsesAi: Boolean?,
            previousEmoji: String?,
            images: List<ImagePayload>,
            fusionDescription: Boolean,
            onProgress: (GenerationProgress) -> Unit,
        ): GeneratedModule = GeneratedModule(
            name = "大模块",
            description = "说明",
            html = "<!DOCTYPE html><html><body>new</body></html>",
        )
    }

    @Test
    fun `running card shows the previous source notice`() {
        composeRule.setContent {
            ModuleForgeTheme {
                GenerateScreen(
                    moduleName = "大模块",
                    requirement = "加一个清零按钮",
                    onRequirementChange = {},
                    images = emptyList(),
                    onAddImages = {},
                    onRemoveImage = {},
                    genState = GenState.Running,
                    progress = GenerationProgress(
                        previousNotice = "旧模块源码较大（120000 字），本次已完整发送、未做截断。",
                    ),
                    hasApiKey = true,
                    onBack = {},
                    onGenerate = {},
                    onCancel = {},
                    onOpenSettings = {},
                )
            }
        }

        composeRule.onNodeWithTag("previous-source-notice").assertExists().assertIsDisplayed()
        composeRule.onNodeWithText("旧模块源码较大", substring = true).assertIsDisplayed()
    }

    @Test
    fun `large previous source ends up as a visible success notice`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "modules").deleteRecursively()
        val repo = ModuleRepository(app)
        val now = System.currentTimeMillis()
        repo.saveAll(listOf(Module("big", "大模块", "说明", "旧需求", now, now)))
        val head = "<!DOCTYPE html><html><head><title>大模块</title></head><body>"
        val tail = "</body></html>"
        repo.writeHtml("big", head + "x".repeat(120_000 - head.length - tail.length) + tail)

        val vm = AppViewModel(app, FakeGenerator(), io = Dispatchers.Unconfined)
        vm.generate("加一个清零按钮", "big")
        val state = awaitGeneration(vm)

        assertTrue("应生成成功", state is GenState.Success)
        val notice = (state as GenState.Success).notice.orEmpty()
        assertTrue("应提示旧源码体积与完整发送", notice.contains("完整发送"))
    }

    /** 落盘在 IO 线程：等 generate 真正结束再断言，避免和调度时序抢跑。 */
    private fun awaitGeneration(vm: AppViewModel): GenState {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            val state = vm.genState.value
            if (state !is GenState.Running) return state
            Thread.sleep(5)
        }
        return vm.genState.value
    }
}
