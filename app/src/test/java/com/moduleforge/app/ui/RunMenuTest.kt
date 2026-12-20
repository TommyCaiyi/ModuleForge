package com.moduleforge.app.ui

import android.app.Application
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.Module
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

/**
 * 运行页右上角菜单：菜单项与顺序、页面内展开（不是弹窗）、各项接到既有能力、
 * 「返回」回模块列表页、错误角标。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w375dp-h709dp-560dpi")
class RunMenuTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `menu lists regenerate source logs reload back in order`() {
        assertEquals(
            listOf("改需求", "源码", "日志", "刷新", "返回"),
            RunMenu.actions.map { it.second },
        )
        assertEquals(
            listOf(
                RunMenuAction.REGENERATE,
                RunMenuAction.SOURCE,
                RunMenuAction.LOGS,
                RunMenuAction.RELOAD,
                RunMenuAction.BACK,
            ),
            RunMenu.actions.map { it.first },
        )
        assertEquals(RunMenuAction.LOGS, RunMenu.actionAt(2))
        assertEquals(null, RunMenu.actionAt(5))
    }

    @Test
    fun `compose run screen menu is anchored under the button and closes on scrim`() {
        var source = 0
        var regenerate = 0
        var toList = 0
        val module = Module(
            id = "menu-1",
            name = "番茄钟",
            description = "",
            requirement = "",
            createdAt = 1L,
            updatedAt = 1L,
        )
        val dir = moduleDir("menu-1")

        composeRule.setContent {
            ModuleForgeTheme {
                ModuleRunScreen(
                    module = module,
                    moduleDir = dir,
                    onBack = {},
                    onEditSource = { source++ },
                    onRegenerate = { regenerate++ },
                    onOpenList = { toList++ },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("模块菜单").performClick()
        // 就地展开的卡片面板，而不是下拉浮层/对话框
        composeRule.onNodeWithTag("run-menu-panel").assertIsDisplayed()
        assertNull(ShadowAlertDialog.getLatestAlertDialog())
        composeRule.onNodeWithText("改需求").assertIsDisplayed()
        composeRule.onNodeWithText("源码").assertIsDisplayed()
        composeRule.onNodeWithText("日志").assertIsDisplayed()
        composeRule.onNodeWithText("刷新").assertIsDisplayed()
        composeRule.onNodeWithText("返回").assertIsDisplayed()

        // 按钮贴角（8dp/8dp、24dp 图标、48dp 热区），面板紧贴按钮下沿 8dp、右边缘重合、宽度等于最宽行
        val density = composeRule.density.density
        val root = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        val touch = composeRule.onNodeWithTag("run-menu-touch", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(48f, touch.width / density, 0.5f)
        assertEquals(48f, touch.height / density, 0.5f)
        val button = composeRule.onNodeWithTag("run-menu-button", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(24f, button.width / density, 0.5f)
        assertEquals(24f, button.height / density, 0.5f)
        assertEquals(8f, button.top / density, 0.5f)
        assertEquals(8f, (root.right - button.right) / density, 0.5f)
        val panel = composeRule.onNodeWithTag("run-menu-panel").fetchSemanticsNode().boundsInRoot
        assertEquals(button.right, panel.right, 1f)
        assertEquals(8f, (panel.top - button.bottom) / density, 1.5f)
        val rowWidths = listOf("regenerate", "source", "logs", "reload", "back").map {
            composeRule.onNodeWithTag("run-menu-$it").fetchSemanticsNode().boundsInRoot.width
        }
        assertEquals(rowWidths.max(), panel.width, 1f)
        assertTrue("菜单卡片不应再有宽度下限留下的空白", panel.width / density < 160f)

        // 遮罩盖住整页，点一下收起菜单
        val scrim = composeRule.onNodeWithTag("run-panel-scrim").fetchSemanticsNode().boundsInRoot
        assertEquals(root.width, scrim.width, 1f)
        assertEquals(root.height, scrim.height, 1f)
        composeRule.onNodeWithTag("run-panel-scrim").performClick()
        composeRule.onNodeWithTag("run-menu-panel").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("模块菜单").performClick()
        composeRule.onNodeWithText("改需求").performClick()
        assertEquals(1, regenerate)
        composeRule.onNodeWithTag("run-menu-panel").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("模块菜单").performClick()
        composeRule.onNodeWithText("源码").performClick()
        assertEquals(1, source)

        // 「返回」回模块列表页，不走页面内 pop
        composeRule.onNodeWithContentDescription("模块菜单").performClick()
        composeRule.onNodeWithText("返回").performClick()
        assertEquals(1, toList)
    }

    @Test
    fun `compose run screen logs expand as a card panel`() {
        val module = Module(
            id = "menu-2",
            name = "记账本",
            description = "",
            requirement = "",
            createdAt = 1L,
            updatedAt = 1L,
        )
        composeRule.setContent {
            ModuleForgeTheme {
                ModuleRunScreen(
                    module = module,
                    moduleDir = moduleDir("menu-2"),
                    onBack = {},
                    onEditSource = {},
                    onRegenerate = {},
                    onOpenList = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("模块菜单").performClick()
        composeRule.onNodeWithText("日志").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("run-log-panel").assertIsDisplayed()
        composeRule.onNodeWithText("运行日志").assertExists()
        // 卡片式空态，而不是原始日志输出
        composeRule.onNodeWithText("运行正常，没有警告或错误").assertExists()
        // 菜单已收起，日志不是弹窗
        composeRule.onNodeWithTag("run-menu-panel").assertDoesNotExist()
        assertNull(ShadowAlertDialog.getLatestAlertDialog())

        val webView = findWebView(composeRule.activity.window.decorView as ViewGroup)
        assertNotNull("WebView missing", webView)
        // 打开日志不打断页面：面板与 WebView 同时存在
        composeRule.onNodeWithTag("run-log-panel").assertIsDisplayed()

        // 日志面板同样有整页遮罩，点遮罩关闭日志
        composeRule.onNodeWithTag("run-panel-scrim").assertIsDisplayed()
        composeRule.onNodeWithTag("run-panel-scrim").performClick()
        composeRule.onNodeWithTag("run-log-panel").assertDoesNotExist()
        composeRule.onNodeWithTag("run-panel-scrim").assertDoesNotExist()
    }

    @Test
    fun `bare run page menu is anchored under the button with a scrim`() {
        val activity = launchBare("bare-1")

        findByDescription(activity.window.decorView, "模块菜单")!!.performClick()

        // 不是弹窗：面板在内容视图里，且没有创建任何 Dialog
        assertNull(ShadowAlertDialog.getLatestAlertDialog())
        val panel = activity.window.decorView.findViewWithTag<View>("run-menu-panel")
        assertNotNull("菜单面板未展开", panel)
        assertEquals(
            listOf("改需求", "源码", "日志", "刷新", "返回"),
            panel!!.texts().filter { it in RunMenu.actions.map { action -> action.second } },
        )
        // 强制一次布局再量：Robolectric 不会自动重排动态加入的面板
        layout(activity)
        val decor = activity.window.decorView as ViewGroup
        val density = activity.resources.displayMetrics.density
        assertEquals(0, panel.minimumWidth)
        // 按钮：24dp 图标贴角（距顶 8dp、距右 8dp），点击热区用 TouchDelegate 扩到 48dp
        val menuButton = findByDescription(decor, "模块菜单")!!
        val buttonRect = rectIn(decor, menuButton)
        assertEquals(24f, buttonRect.width() / density, 0.5f)
        assertEquals(24f, buttonRect.height() / density, 0.5f)
        assertEquals(8f, buttonRect.top / density, 0.5f)
        assertEquals(8f, (decor.width - buttonRect.right) / density, 0.5f)
        assertNotNull("按钮点击热区未扩展", (menuButton.parent as View).touchDelegate)
        // 卡片：紧贴按钮下沿 8dp，右边缘与按钮右边缘对齐，宽度等于最宽的一行
        val panelRect = rectIn(decor, panel)
        assertEquals(8f, (panelRect.top - buttonRect.bottom) / density, 0.5f)
        assertEquals(buttonRect.right.toFloat(), panelRect.right.toFloat(), 1f)
        val rowWidths = listOf("regenerate", "source", "logs", "reload", "back").map { name ->
            rectIn(decor, decor.findViewWithTag<View>("run-menu-$name")!!).width()
        }
        assertEquals(rowWidths.max(), panelRect.width())
        assertTrue("菜单卡片不应再有宽度下限留下的空白", panelRect.width() / density < 160f)

        // 遮罩铺满整页，点遮罩收起
        val scrim = activity.window.decorView.findViewWithTag<View>("run-panel-scrim")
        assertNotNull("遮罩缺失", scrim)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, scrim!!.layoutParams.width)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, scrim.layoutParams.height)
        scrim.performClick()
        assertNull(activity.window.decorView.findViewWithTag<View>("run-menu-panel"))
        assertNull(activity.window.decorView.findViewWithTag<View>("run-panel-scrim"))

        // 再点一次菜单按钮同样收起
        findByDescription(activity.window.decorView, "模块菜单")!!.performClick()
        findByDescription(activity.window.decorView, "模块菜单")!!.performClick()
        assertNull(activity.window.decorView.findViewWithTag<View>("run-menu-panel"))
    }

    @Test
    fun `bare run page menu routes regenerate and source to the host`() {
        val activity = launchBare("bare-2")

        findByDescription(activity.window.decorView, "模块菜单")!!.performClick()
        menuRow(activity, "regenerate").performClick()

        assertTrue(activity.isFinishing)
        assertEquals(android.app.Activity.RESULT_OK, shadowOf(activity).resultCode)
        assertEquals(
            BareModuleActivity.ACTION_REGENERATE,
            shadowOf(activity).resultIntent?.getStringExtra(BareModuleActivity.EXTRA_ACTION),
        )

        val second = launchBare("bare-2b")
        findByDescription(second.window.decorView, "模块菜单")!!.performClick()
        menuRow(second, "source").performClick()
        assertEquals(
            BareModuleActivity.ACTION_SOURCE,
            shadowOf(second).resultIntent?.getStringExtra(BareModuleActivity.EXTRA_ACTION),
        )
    }

    @Test
    fun `bare run page logs expand a card panel without leaving`() {
        val activity = launchBare("bare-3")

        findByDescription(activity.window.decorView, "模块菜单")!!.performClick()
        menuRow(activity, "logs").performClick()

        assertFalse(activity.isFinishing)
        assertNull(ShadowAlertDialog.getLatestAlertDialog())
        assertNull(activity.window.decorView.findViewWithTag<View>("run-menu-panel"))
        val logPanel = activity.window.decorView.findViewWithTag<View>("run-log-panel")
        assertNotNull("日志面板未展开", logPanel)
        val texts = logPanel!!.texts()
        assertTrue(texts.toString(), texts.any { it == "运行日志" })
        assertTrue(texts.toString(), texts.any { it.contains("运行正常") })

        // 日志面板也有整页遮罩，点遮罩关闭
        val scrim = activity.window.decorView.findViewWithTag<View>("run-panel-scrim")
        assertNotNull("日志遮罩缺失", scrim)
        scrim!!.performClick()
        assertNull(activity.window.decorView.findViewWithTag<View>("run-log-panel"))
        assertNull(activity.window.decorView.findViewWithTag<View>("run-panel-scrim"))
        assertFalse(activity.isFinishing)
    }

    @Test
    fun `bare run page back item returns to the module list`() {
        val activity = launchBare("bare-4")

        findByDescription(activity.window.decorView, "模块菜单")!!.performClick()
        menuRow(activity, "back").performClick()

        assertTrue(activity.isFinishing)
        assertEquals(
            BareModuleActivity.ACTION_BACK,
            shadowOf(activity).resultIntent?.getStringExtra(BareModuleActivity.EXTRA_ACTION),
        )
    }

    private fun menuRow(activity: BareModuleActivity, action: String): View =
        requireNotNull(
            activity.window.decorView.findViewWithTag<View>("run-menu-" + action)
        ) { "菜单行 $action 不存在" }

    /** 按屏幕尺寸强制测量/布局一次（Robolectric 不会自动对动态加入的 View 重排）。 */
    private fun layout(activity: android.app.Activity) {
        val decor = activity.window.decorView
        val dm = activity.resources.displayMetrics
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, dm.widthPixels, dm.heightPixels)
    }

    /** View 在 root 坐标系里的矩形。 */
    private fun rectIn(root: View, view: View): android.graphics.Rect {
        val rect = android.graphics.Rect()
        view.getDrawingRect(rect)
        val viewPos = IntArray(2).also { view.getLocationInWindow(it) }
        val rootPos = IntArray(2).also { root.getLocationInWindow(it) }
        rect.offset(viewPos[0] - rootPos[0], viewPos[1] - rootPos[1])
        return rect
    }

    private fun launchBare(id: String): BareModuleActivity {
        val dir = moduleDir(id)
        val intent = android.content.Intent(
            ApplicationProvider.getApplicationContext<Application>(),
            BareModuleActivity::class.java,
        )
            .putExtra(BareModuleActivity.EXTRA_DIR, dir.absolutePath)
            .putExtra(BareModuleActivity.EXTRA_MODULE_ID, id)
            .putExtra(BareModuleActivity.EXTRA_TITLE, "测试模块")
        return Robolectric.buildActivity(BareModuleActivity::class.java, intent).setup().get()
    }

    private fun moduleDir(id: String): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        // 裸页只允许打开 filesDir/modules 下的子目录（防止任意路径的 WebView 宿主）
        val dir = File(File(app.filesDir, "modules"), "run-menu/$id").apply { mkdirs() }
        File(dir, "index.html").writeText("<!DOCTYPE html><html><body><h1>$id</h1></body></html>")
        return dir
    }

    private fun findByDescription(view: View, description: String): View? {
        if (view.contentDescription?.toString() == description) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findByDescription(view.getChildAt(i), description)?.let { return it }
            }
        }
        return null
    }

    private fun View.texts(): List<String> {
        val texts = mutableListOf<String>()
        fun walk(node: View) {
            if (node is android.widget.TextView) texts.add(node.text?.toString().orEmpty())
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) walk(node.getChildAt(i))
            }
        }
        walk(this)
        return texts
    }

    private fun findWebView(view: View): android.webkit.WebView? {
        if (view is android.webkit.WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findWebView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }
}
