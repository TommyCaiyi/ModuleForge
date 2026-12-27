package com.moduleforge.app.acceptance

import kotlinx.coroutines.Dispatchers
import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleRepository
import com.moduleforge.app.data.WishEntry
import com.moduleforge.app.llm.RecommendationResult
import com.moduleforge.app.llm.WishAdvisor
import com.moduleforge.app.llm.WishContext
import com.moduleforge.app.ui.AppViewModel
import com.moduleforge.app.ui.ModuleForgeApp
import com.moduleforge.app.ui.ModuleForgeTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime

/**
 * 独立验收补充：进程重建的深层页面、API Key 不进入 SavedState、推荐骨架数量。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class AcceptanceUiStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clear() {
        File(app.filesDir, "modules").deleteRecursively()
        File(app.filesDir, "wish").deleteRecursively()
    }

    @Test
    fun `cleanup page survives process recreation`() {
        seedModule("m1", "番茄钟")
        val tester = StateRestorationTester(composeRule)
        tester.setContent {
            ModuleForgeTheme { ModuleForgeApp(AppViewModel(app, Dispatchers.Unconfined)) }
        }

        composeRule.onNodeWithContentDescription("模块列表").performClick()
        composeRule.onNodeWithTag("more-entry").performClick()
        composeRule.onNodeWithTag("menu-cleanup").performClick()
        composeRule.onNodeWithText("清理模块").assertExists()

        tester.emulateSavedInstanceStateRestore()

        composeRule.onNodeWithText("清理模块").assertExists()
        composeRule.onNodeWithTag("cleanup-screen").assertExists()
    }

    @Test
    fun `api key typed in settings is not restored from saved state`() {
        val tester = StateRestorationTester(composeRule)
        tester.setContent {
            ModuleForgeTheme {
                com.moduleforge.app.ui.SettingsScreen(
                    settings = LlmSettings(
                        baseUrl = "https://example.com/v1",
                        model = "deepseek-v4.1-flash",
                        apiKey = "sk-original",
                    ),
                    onSave = {},
                    onTest = { Result.failure(IllegalStateException("not used")) },
                    onBack = {},
                )
            }
        }

        val fields = composeRule.onAllNodes(hasSetTextAction())
        assertEquals("设置页应有 Base URL / 模型名 / API Key 三个输入框", 3, fields.fetchSemanticsNodes().size)
        fields[2].performTextReplacement("sk-typed-secret")
        val typed = composeRule.onAllNodes(hasSetTextAction())[2].fetchSemanticsNode()
            .config[SemanticsProperties.EditableText].text
        assertEquals("输入后应接受 15 个字符", 15, typed.length)

        tester.emulateSavedInstanceStateRestore()

        val nodes = composeRule.onAllNodesWithText("sk-typed-secret", substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue("API Key 不允许随 SavedState 落盘恢复，重建后应回到初始值", nodes.isEmpty())
        val restored = composeRule.onAllNodes(hasSetTextAction())[2].fetchSemanticsNode()
            .config[SemanticsProperties.EditableText].text
        assertEquals(
            "重建后应回到传入设置值的长度（11 个字符的掩码），而不是输入过的 15 个字符",
            11,
            restored.length,
        )
        assertTrue("掩码应全部为圆点：$restored", restored.all { it == '•' })
    }

    @Test
    fun `skeleton count follows previous ai batch size`() {
        seedModule("m1", "番茄钟")
        File(app.filesDir, "wish").deleteRecursively()
        com.moduleforge.app.data.WishHistoryStore(app).append("做一个喝水提醒", at = 1L)
        val advisor = FakeAdvisor()
        var clock = LocalDateTime.of(2026, 12, 17, 14, 32)
        val vm = AppViewModel(
            app,
            com.moduleforge.app.llm.ModuleGenerator(),
            advisor,
            io = Dispatchers.Unconfined,
            nowProvider = { clock },
        )
        vm.saveSettings(LlmSettings(apiKey = "sk-test"))

        // 第一次进入：拿到 2 条模型推荐
        advisor.result = RecommendationResult(listOf("想记录今天的花销", "想提醒自己喝水"), fromAi = true)
        vm.ensureRecommendations()
        awaitUntil { vm.recommendations.value.items.size == 2 }

        // 离开再进入：超过 10 分钟才自动刷新；加载中的骨架数量应等于上一次的条目数，而不是固定 3
        vm.onHomeLeft()
        clock = clock.plusMinutes(11)
        val gate = CompletableDeferred<Unit>()
        advisor.gate = gate
        vm.ensureRecommendations()
        awaitUntil { vm.recommendations.value.loading }

        assertEquals(2, vm.recommendations.value.skeletonCount)
        assertTrue("加载中先清空旧条目", vm.recommendations.value.items.isEmpty())

        gate.complete(Unit)
        awaitUntil { !vm.recommendations.value.loading && vm.recommendations.value.items.size == 2 }
    }

    private fun seedModule(id: String, name: String) {
        val repo = ModuleRepository(app)
        repo.writeHtml(id, "<html><head><title>$name</title></head><body>x</body></html>")
        repo.saveAll(
            repo.loadAll() + Module(id, name, "", "", 1L, 1L, usageUntracked = false)
        )
    }

    private fun awaitUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(5)
        }
        assertTrue("等待条件超时", condition())
    }

    private class FakeAdvisor : WishAdvisor() {
        var result = RecommendationResult(listOf("做一个测试愿望"), fromAi = true)
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun recommend(
            settings: LlmSettings,
            history: List<WishEntry>,
            context: WishContext,
        ): RecommendationResult {
            gate?.await()
            return result
        }
    }
}
