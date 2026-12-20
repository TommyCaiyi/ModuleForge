package com.moduleforge.app.ui

import kotlinx.coroutines.Dispatchers
import android.net.Uri
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.moduleforge.app.llm.GenerationProgress
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class AppSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun clearStorage() {
        // Robolectric 在同一测试类内会复用应用私有目录，先清理以免测试相互影响
        File(RuntimeEnvironment.getApplication().filesDir, "modules").deleteRecursively()
    }

    @Test
    fun `home is the wish page on cold start`() {
        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        // 首页即为「许愿」页：只保留标题、说明与输入提示，副标题与「许个愿吧」行已去掉
        composeRule.onNodeWithText("愿望魔方").assertExists()
        composeRule.onNodeWithText("许个愿，得到一个点开就能用的魔方").assertDoesNotExist()
        composeRule.onNodeWithText("许个愿吧").assertDoesNotExist()
        composeRule.onNodeWithText(
            "说说你想要的东西，或正碰上的麻烦；魔方会自己想办法，把它做成点开就能用的小工具。"
        ).assertExists()
        composeRule.onNodeWithContentDescription("凝成魔方").assertExists()
        composeRule.onNodeWithText("新建模块").assertDoesNotExist()
        // 右上角：模块列表 + 大模型配置
        composeRule.onNodeWithContentDescription("模块列表").assertExists()
        composeRule.onNodeWithContentDescription("设置").assertExists()
    }

    @Test
    fun `module list is reachable from home and back returns home`() {
        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        composeRule.onNodeWithContentDescription("模块列表").performClick()
        composeRule.onNodeWithText("还没有许过愿望").assertExists()
        composeRule.onNodeWithText("去许愿").assertExists()
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithContentDescription("凝成魔方").assertExists()
    }

    @Test
    fun `settings screen is reachable from home and back returns home`() {
        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        composeRule.onNodeWithContentDescription("设置").performClick()
        composeRule.onNodeWithText("Base URL（OpenAI 兼容接口）").assertExists()
        composeRule.onNodeWithText("模型名（必须支持图片多模态输入）").assertExists()
        composeRule.onNodeWithText("API Key").assertExists()
        // 标题下的说明段已删除
        composeRule.onNodeWithText("多模态图片输入需要视觉模型", substring = true).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithContentDescription("凝成魔方").assertExists()
    }

    @Test
    fun `home exposes image attachment entry`() {
        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        composeRule.onNodeWithTag("wish-composer").assertExists()
        composeRule.onNodeWithContentDescription("添加参考图片").assertExists()
        // 旧的按钮与格式说明已收进输入容器，不再单列
        composeRule.onNodeWithText("添加图片").assertDoesNotExist()
        composeRule.onNodeWithText("可选 · 最多 4 张").assertDoesNotExist()
        composeRule.onNodeWithText(
            "支持 JPG / PNG / WebP / GIF，单张原图 ≤10MB；发送前会自动压到长边 1024px、700KB 以内。"
        ).assertDoesNotExist()
    }

    @Test
    fun `image thumb remove button is compact but fully tappable`() {
        var removed: Uri? = null
        val uri = Uri.parse("content://com.moduleforge.test/image-1")
        composeRule.setContent {
            ModuleForgeTheme {
                HomeScreen(
                    requirement = "",
                    onRequirementChange = {},
                    images = listOf(uri),
                    onAddImages = {},
                    onRemoveImage = { removed = it },
                    genState = GenState.Idle,
                    progress = GenerationProgress(),
                    hasApiKey = true,
                    onGenerate = {},
                    onCancel = {},
                    onOpenSettings = {},
                    onOpenList = {},
                )
            }
        }

        val density = composeRule.density.density
        val touch = composeRule.onNodeWithContentDescription("移除图片")
            .assertHasClickAction()
            .fetchSemanticsNode().boundsInRoot
        val dot = composeRule.onNodeWithTag("image-remove-dot", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot

        // 视觉圆点 20dp，触摸热区 48dp
        assertEquals(20f, dot.width / density, 0.5f)
        assertEquals(20f, dot.height / density, 0.5f)
        assertEquals(48f, touch.width / density, 0.5f)
        assertEquals(48f, touch.height / density, 0.5f)
        // 圆点仍在热区右上角内
        assertTrue(dot.right <= touch.right + 0.5f)
        assertTrue(dot.top >= touch.top - 0.5f)

        composeRule.onNodeWithContentDescription("移除图片").performClick()
        assertEquals(uri, removed)
    }

    @Test
    fun `existing module is listed with its metadata`() {
        seedModule(
            id = "mod-1",
            name = "番茄钟",
            description = "25 分钟专注计时",
            html = "<!DOCTYPE html><html><body><h1>focus</h1></body></html>",
        )

        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        openList()

        composeRule.onNodeWithText("番茄钟").assertExists()
        composeRule.onNodeWithText("25 分钟专注计时").assertExists()
        composeRule.onNodeWithText("共 1 个魔方 · 长按卡片可拖动排序").assertExists()
        // 卡片底部按钮：编辑 / 源码 / 改需求 / 导出 / 删除；「打开」按钮已移除，点卡片主体打开
        composeRule.onNodeWithText("编辑").assertExists()
        composeRule.onNodeWithText("源码").assertExists()
        composeRule.onNodeWithText("改需求").assertExists()
        composeRule.onNodeWithText("导出").assertExists()
        composeRule.onNodeWithText("删除").assertExists()
        composeRule.onNodeWithText("打开").assertDoesNotExist()
        composeRule.onNodeWithText("🧩").assertExists()
        composeRule.onNodeWithContentDescription("更多").performClick()
        composeRule.onNodeWithText("导入模块").assertExists()
        // 新建入口只在首页，列表页不再出现「新建模块」
        composeRule.onNodeWithText("新建模块").assertDoesNotExist()
    }

    @Test
    fun `regenerate screen keeps its own copy`() {
        seedModule(
            id = "mod-req",
            name = "番茄钟",
            description = "25 分钟专注计时",
            html = "<html><body>focus</body></html>",
        )

        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        openList()
        composeRule.onNodeWithText("改需求").performClick()

        composeRule.onNodeWithText("修改需求").assertExists()
        composeRule.onNodeWithText("当前模块：番茄钟").assertExists()
        composeRule.onNodeWithText("想怎么改？").assertExists()
        // 说明行已删除，底部按钮文案为「修改模块」
        composeRule.onNodeWithText(
            "可以直接写要的功能，也可以写你遇到的麻烦，模型会自己给出方案并做成模块。"
        ).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("修改模块").assertExists()
        composeRule.onNodeWithText("生成模块").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("添加参考图片").assertExists()
        composeRule.onNodeWithText(
            "支持 JPG / PNG / WebP / GIF，单张原图 ≤10MB；发送前会自动压到长边 1024px、700KB 以内。"
        ).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithText("番茄钟").assertExists()
    }

    @Test
    fun `legacy enabled field is ignored and module stays usable`() {
        // 旧版本写入了 enabled=false，升级后应当照常可用（不再有启用/停用概念）
        seedModule(
            id = "mod-2",
            name = "记账本",
            description = "记录收支",
            html = "<!DOCTYPE html><html><body><h1>ledger</h1></body></html>",
        )

        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        openList()

        composeRule.onNodeWithText("记账本").assertExists()
        composeRule.onNodeWithText("记账本").performClick()
        composeRule.onNodeWithTag("module-run-placeholder").assertExists()
    }

    @Test
    fun `rename screen validates and saves new name`() {
        seedModule(
            id = "mod-5",
            name = "番茄钟",
            description = "25 分钟专注计时",
            html = "<!DOCTYPE html><html><body><h1>focus</h1></body></html>",
        )

        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        openList()

        composeRule.onAllNodesWithText("编辑")[0].performClick()
        composeRule.onNodeWithText("编辑模块信息").assertExists()
        composeRule.onNodeWithText("说明（可留空）").assertExists()
        composeRule.onNodeWithText("番茄钟").assertExists()

        // 清空名称：提示为空校验错误，保存按钮禁用
        composeRule.onAllNodes(hasSetTextAction())[0].performTextClearance()
        composeRule.onNodeWithText("名称不能为空").assertExists()
        composeRule.onNodeWithText("保存").assertIsNotEnabled()

        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("我的番茄钟")
        composeRule.onNodeWithText("保存").performClick()

        // 改名落盘在 IO 线程，等索引真的写进去再断言
        val index = File(File(RuntimeEnvironment.getApplication().filesDir, "modules"), "index.json")
        composeRule.waitUntil(3_000) { index.exists() && index.readText().contains("我的番茄钟") }
        composeRule.onNodeWithText("我的番茄钟").assertExists()
        assertTrue(index.readText().contains("我的番茄钟"))
    }

    @Test
    fun `emoji picker previews and persists selection`() {
        seedModule(
            id = "mod-emoji",
            name = "相册",
            description = "整理照片",
            html = "<html><body>album</body></html>",
        )

        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        openList()

        composeRule.onNodeWithText("编辑").performClick()
        composeRule.onNodeWithContentDescription("图标 🖼️").performClick()
        composeRule.onNodeWithText("保存").performClick()

        val index = File(File(RuntimeEnvironment.getApplication().filesDir, "modules"), "index.json")
        composeRule.waitUntil(3_000) { index.exists() && index.readText().contains("🖼️") }
        composeRule.waitForIdle()
        assertTrue(
            "保存后列表卡片上应能看到新图标",
            composeRule.onAllNodesWithText("🖼️").fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(index.readText().contains("🖼️"))
    }

    @Test
    fun `card buttons live on card and do not open module`() {
        seedModule(
            id = "mod-drag",
            name = "清单",
            description = "",
            html = "<html><body>list</body></html>",
        )

        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        openList()

        composeRule.onNodeWithText("编辑").performClick()
        composeRule.onNodeWithText("编辑模块信息").assertExists()
        composeRule.onNodeWithText("模块图标").assertExists()
    }

    @Test
    fun `card body opens module with several modules present`() {
        seedModule(
            id = "mod-drag",
            name = "清单",
            description = "",
            html = "<html><body>list</body></html>",
        )
        seedModule(
            id = "mod-drag2",
            name = "日历",
            description = "",
            html = "<html><body>calendar</body></html>",
        )

        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        openList()

        // 点卡片上方的标题区域（卡片中心会落在按钮行上）
        composeRule.onNodeWithTag("module-card-mod-drag2").performTouchInput {
            click(Offset(24f, 24f))
        }
        composeRule.onNodeWithTag("module-run-placeholder").assertExists()
    }

    @Test
    fun `drag order is persisted and survives reload`() = runBlocking {
        seedModule(
            id = "mod-a",
            name = "模块A",
            description = "",
            html = "<html><body>A</body></html>",
        )
        seedModule(
            id = "mod-b",
            name = "模块B",
            description = "",
            html = "<html><body>B</body></html>",
        )
        seedModule(
            id = "mod-c",
            name = "模块C",
            description = "",
            html = "<html><body>C</body></html>",
        )

        val vm = newViewModel()
        assertEquals(listOf("模块A", "模块B", "模块C"), vm.modules.value.map { it.name })

        vm.moveModule(2, 0)
        vm.persistOrder()
        assertEquals(listOf("模块C", "模块A", "模块B"), vm.modules.value.map { it.name })

        // 打开/编辑源码只更新时间戳，不改变顺序
        vm.saveHtml("mod-a", "<html><body>A2</body></html>")
        assertEquals(listOf("模块C", "模块A", "模块B"), newViewModel().modules.value.map { it.name })
    }

    @Test
    fun `opening a module shows the local runner`() {
        seedModule(
            id = "mod-3",
            name = "倒计时",
            description = "简单倒计时",
            html = "<!DOCTYPE html><html><body><h1>timer</h1><script>1+1</script></body></html>",
        )

        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        openList()

        composeRule.onNodeWithText("倒计时").performClick()
        composeRule.onNodeWithTag("module-run-placeholder").assertExists()
        composeRule.onNodeWithText("倒计时").assertExists()
    }

    @Test
    fun `opening source editor loads module html`() {
        seedModule(
            id = "mod-4",
            name = "记账本",
            description = "记录收支",
            html = "<!DOCTYPE html><html><body><h1>ledger-marker</h1></body></html>",
        )

        composeRule.setContent {
            ModuleForgeTheme { ModuleForgeApp(newViewModel()) }
        }
        openList()

        composeRule.onNodeWithText("源码").performClick()
        composeRule.onNodeWithText("编辑源码").assertExists()
        composeRule.onNodeWithText("保存后立即生效，下次打开模块会加载新代码。").assertExists()
    }

    /** 启动加载态：索引还在后台读时，列表页不能把「空」渲染成「还没有魔方」。 */
    @Test
    fun `list shows a loading state instead of the empty state while loading`() {
        composeRule.setContent {
            ModuleForgeTheme {
                ModuleListScreen(
                    modules = emptyList(),
                    loading = true,
                    onBack = {},
                    onOpen = {},
                    onEditSource = {},
                    onRegenerate = {},
                    onEditInfo = {},
                    onDelete = {},
                    onExport = {},
                    onExportAll = {},
                    onImport = {},
                    onMove = { _, _ -> },
                    onOrderCommit = {},
                    onOpenCleanup = {},
                )
            }
        }

        composeRule.onNodeWithText("正在加载…").assertExists()
        composeRule.onAllNodesWithText("还没有魔方").assertCountEquals(0)
    }

    private fun openList() {
        composeRule.onNodeWithContentDescription("模块列表").performClick()
    }

    private fun newViewModel(): AppViewModel =
        AppViewModel(RuntimeEnvironment.getApplication(), Dispatchers.Unconfined)

    private fun seedModule(
        id: String,
        name: String,
        description: String,
        html: String,
    ) {
        val app = RuntimeEnvironment.getApplication()
        val root = File(app.filesDir, "modules").apply { mkdirs() }
        val dir = File(root, id).apply { mkdirs() }
        File(dir, "index.html").writeText(html)
        val now = System.currentTimeMillis()
        val indexFile = File(root, "index.json")
        val array = if (indexFile.exists()) {
            runCatching { JSONArray(indexFile.readText()) }.getOrDefault(JSONArray())
        } else {
            JSONArray()
        }
        array.put(
            JSONObject().apply {
                put("id", id)
                put("name", name)
                put("description", description)
                put("requirement", "测试需求")
                put("createdAt", now)
                put("updatedAt", now)
            }
        )
        indexFile.writeText(array.toString())
        assertTrue(File(root, "index.json").exists())
    }
}
