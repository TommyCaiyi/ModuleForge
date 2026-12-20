package com.moduleforge.app.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.coroutines.CoroutineContext

/**
 * 进程重建（Activity 被回收后恢复）时，返回栈和需求草稿都从 SavedState 还原，
 * 不能掉回首页、也不能把用户已经敲进去的内容清空。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class SavedStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()

    @Before
    fun clearStorage() {
        File(app.filesDir, "modules").deleteRecursively()
    }

    @Test
    fun `back stack and requirement draft survive recreation`() {
        val tester = StateRestorationTester(composeRule)
        tester.setContent {
            ModuleForgeTheme { ModuleForgeApp(AppViewModel(app, Dispatchers.Unconfined)) }
        }

        composeRule.onNodeWithTag("wish-input").performTextInput("记账小工具")
        composeRule.onNodeWithContentDescription("模块列表").performClick()
        composeRule.onNodeWithText("还没有魔方").assertExists()

        // 模拟进程被回收后重建
        tester.emulateSavedInstanceStateRestore()

        // 仍停在模块列表，而不是掉回首页
        composeRule.onNodeWithText("还没有魔方").assertExists()
        composeRule.onNodeWithContentDescription("返回").performClick()
        // 草稿原样还在
        composeRule.onNodeWithTag("wish-input").assertTextContains("记账小工具", substring = true)
    }

    @Test
    fun `settings page survives recreation`() {
        val tester = StateRestorationTester(composeRule)
        tester.setContent {
            ModuleForgeTheme { ModuleForgeApp(AppViewModel(app, Dispatchers.Unconfined)) }
        }

        composeRule.onNodeWithContentDescription("设置").performClick()
        composeRule.onNodeWithText("云端大模型").assertExists()

        tester.emulateSavedInstanceStateRestore()

        composeRule.onNodeWithText("云端大模型").assertExists()
        composeRule.onNodeWithTag("settings-footer").assertExists()
    }

    /**
     * M5 回归：启动读索引改到 IO 之后，进程重建恢复到「运行页」时 `modules` 首帧是空的。
     * 旧实现据此判定「模块已被删除」并立刻 `pop()`，等于把刚恢复的页面又弹回去。
     *
     * 这里用可控调度器模拟真实异步（不是 Unconfined），先让加载挂着，验证页面不被弹回，
     * 再放行加载，验证页面仍在且内容正确。
     */
    @Test
    fun `restore into the run page survives a pending index load`() {
        seedModule("m-run", "异步模块")
        val dispatcher = QueuedDispatcher()
        var vm by mutableStateOf(AppViewModel(app, dispatcher))
        val tester = StateRestorationTester(composeRule)
        tester.setContent {
            ModuleForgeTheme { ModuleForgeApp(vm) }
        }

        // 第一段：加载完成 → 进入模块列表 → 打开模块
        dispatcher.runPending()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("模块列表").performClick()
        // 卡片可点区域覆盖整张卡，但底部还有操作按钮：点在标题区，确保触发的「打开」而不是某个按钮
        composeRule.onNodeWithTag("module-card-m-run").performTouchInput {
            click(percentOffset(0.5f, 0.15f))
        }
        composeRule.waitForIdle()
        // 停在运行页（裸页正在启动的占位），而不是列表或别的页面
        composeRule.onNodeWithTag("module-run-placeholder").assertExists()

        // 模拟进程被回收：换成新的 ViewModel，索引还没读出来
        vm = AppViewModel(app, dispatcher)
        tester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        // 加载期必须留在运行页的加载占位，而不是被 pop 回列表
        composeRule.onNodeWithTag("module-loading-placeholder").assertExists()

        // 放行加载：仍停在运行页，内容正确
        dispatcher.runPending()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("module-loading-placeholder").assertCountEquals(0)
        // 运行页（裸页占位或回退页）才有的菜单入口，用来确认没有被弹回列表
        // 停在运行页（裸页正在启动的占位），而不是列表或别的页面
        composeRule.onNodeWithTag("module-run-placeholder").assertExists()
        composeRule.onAllNodesWithText("还没有魔方").assertCountEquals(0)
    }

    @Test
    fun `restore into the source editor survives a pending index load`() {
        seedModule("m-edit", "源码模块")
        val dispatcher = QueuedDispatcher()
        var vm by mutableStateOf(AppViewModel(app, dispatcher))
        val tester = StateRestorationTester(composeRule)
        tester.setContent {
            ModuleForgeTheme { ModuleForgeApp(vm) }
        }

        dispatcher.runPending()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("模块列表").performClick()
        composeRule.onNodeWithText("源码").performClick()
        composeRule.onNodeWithText("编辑源码").assertExists()

        vm = AppViewModel(app, dispatcher)
        tester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("module-loading-placeholder").assertExists()

        dispatcher.runPending()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("编辑源码").assertExists()
        composeRule.onNodeWithText("还没有魔方").assertDoesNotExist()
    }

    private fun seedModule(id: String, name: String) {
        val root = File(app.filesDir, "modules").apply { mkdirs() }
        File(root, id).apply { mkdirs() }
        File(File(root, id), "index.html").writeText("<html><body>$name</body></html>")
        val now = System.currentTimeMillis()
        File(root, "index.json").writeText(
            JSONArray().put(
                JSONObject()
                    .put("id", id)
                    .put("name", name)
                    .put("description", "")
                    .put("requirement", "测试需求")
                    .put("createdAt", now)
                    .put("updatedAt", now)
            ).toString()
        )
    }
}

/**
 * 可控调度器：把任务排队，测试决定何时放行。
 *
 * 用来复现「加载还没完成」的真实时序；`Dispatchers.Unconfined` 会让加载在构造期同步完成，
 * 恰好把「首帧列表为空就 pop」的问题掩盖掉。
 */
private class QueuedDispatcher : CoroutineDispatcher() {
    private val tasks = java.util.concurrent.LinkedBlockingQueue<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        tasks.add(block)
    }

    fun runPending() {
        while (true) {
            val task = tasks.poll() ?: return
            task.run()
        }
    }
}
