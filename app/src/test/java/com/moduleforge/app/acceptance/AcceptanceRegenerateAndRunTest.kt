package com.moduleforge.app.acceptance

import kotlinx.coroutines.Dispatchers
import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleRepository
import com.moduleforge.app.llm.GeneratedModule
import com.moduleforge.app.llm.GenerationProgress
import com.moduleforge.app.llm.ImagePayload
import com.moduleforge.app.llm.ModuleGenerator
import com.moduleforge.app.ui.AppViewModel
import com.moduleforge.app.ui.GenState
import com.moduleforge.app.ui.ModuleForgeApp
import com.moduleforge.app.ui.ModuleForgeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * 独立验收补充：改需求（重生成）时旧源码完整进入提示词，名称/说明/图标/顺序不被模型覆盖；
 * 以及运行页在进程重建后仍在原页面。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class AcceptanceRegenerateAndRunTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val root: File get() = File(app.filesDir, "modules")

    @Before
    fun clear() {
        root.deleteRecursively()
        File(app.filesDir, "wish").deleteRecursively()
    }

    @Test
    fun `regenerate sends complete previous html and keeps card info`() {
        val oldHtml = "<!DOCTYPE html><html><body>" + "旧内容".repeat(2_000) + "</body></html>"
        seed("m1", "番茄钟", "25 分钟专注", oldHtml, emoji = "🍅")
        val fake = RecordingGenerator()
        val vm = AppViewModel(app, fake, io = Dispatchers.Unconfined)

        vm.generate("改成 50 分钟，并加上休息提醒", targetId = "m1")
        awaitUntil { vm.genState.value is GenState.Success }

        assertEquals("旧源码必须整份进入提示词", oldHtml, fake.previousHtml)
        val module = vm.modules.value.single()
        assertEquals("重新生成不应改名", "番茄钟", module.name)
        assertEquals("重新生成不应改说明", "25 分钟专注", module.description)
        assertEquals("模型没给新图标时应沿用原图标", "🍅", module.emoji)
        assertEquals("新需求应写入模块", "改成 50 分钟，并加上休息提醒", module.requirement)
        assertEquals("仍应只有一个模块", 1, vm.modules.value.size)
        assertEquals(
            "磁盘上的源码应更新为新内容",
            fake.lastHtml,
            ModuleRepository(app).readHtml("m1"),
        )
    }

    @Test
    fun `run page survives process recreation`() {
        seed("m1", "番茄钟", "25 分钟专注", "<html><body>focus</body></html>", emoji = "🍅")
        val tester = StateRestorationTester(composeRule)
        tester.setContent {
            ModuleForgeTheme { ModuleForgeApp(AppViewModel(app, Dispatchers.Unconfined)) }
        }

        composeRule.onNodeWithContentDescription("模块列表").performClick()
        composeRule.onNodeWithTag("module-card-m1").performTouchInput { click(Offset(24f, 24f)) }
        composeRule.onNodeWithTag("module-run-placeholder").assertExists()

        tester.emulateSavedInstanceStateRestore()

        composeRule.onNodeWithTag("module-run-placeholder").assertExists()
    }

    private fun seed(id: String, name: String, description: String, html: String, emoji: String) {
        val repo = ModuleRepository(app)
        repo.writeHtml(id, html)
        repo.saveAll(
            listOf(
                Module(
                    id = id,
                    name = name,
                    description = description,
                    requirement = "做一个番茄钟",
                    createdAt = 1L,
                    updatedAt = 2L,
                    emoji = emoji,
                    usageUntracked = false,
                )
            )
        )
    }

    private fun awaitUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(5)
        }
        assertTrue("等待生成结束超时", condition())
    }

    private class RecordingGenerator : ModuleGenerator() {
        var previousHtml: String? = null
        var lastHtml: String = "<!DOCTYPE html><html><body>新内容</body></html>"

        override suspend fun generateStream(
            settings: LlmSettings,
            requirement: String,
            previousHtml: String?,
            previousUsesAi: Boolean?,
            previousEmoji: String?,
            images: List<ImagePayload>,
            fusionDescription: Boolean,
            onProgress: (GenerationProgress) -> Unit,
        ): GeneratedModule {
            this.previousHtml = previousHtml
            onProgress(GenerationProgress(contentChars = lastHtml.length))
            return GeneratedModule(
                name = "模型给的新名字",
                description = "模型给的新说明",
                html = lastHtml,
            )
        }
    }
}
