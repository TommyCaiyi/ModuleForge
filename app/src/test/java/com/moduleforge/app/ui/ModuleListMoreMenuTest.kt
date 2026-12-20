package com.moduleforge.app.ui

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.moduleforge.app.data.Module
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 模块列表顶栏的「更多」菜单：清理 / 导入 / 导出全部都收进下拉菜单。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class ModuleListMoreMenuTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setList(
        onOpenCleanup: () -> Unit = {},
        onImport: () -> Unit = {},
        onExportAll: () -> Unit = {},
    ) {
        composeRule.setContent {
            ModuleForgeTheme {
                ModuleListScreen(
                    modules = listOf(Module("m1", "番茄钟", "25 分钟专注计时", "", 1L, 1L)),
                    onBack = {},
                    onOpen = {},
                    onEditSource = {},
                    onRegenerate = {},
                    onEditInfo = {},
                    onDelete = {},
                    onExport = {},
                    onExportAll = onExportAll,
                    onImport = onImport,
                    onMove = { _, _ -> },
                    onOrderCommit = {},
                    onOpenCleanup = onOpenCleanup,
                )
            }
        }
    }

    @Test
    fun `more entry is a 48dp target hugging the top bar padding`() {
        setList()

        val entry = composeRule.onNodeWithTag("more-entry").getUnclippedBoundsInRoot()
        assertTrue(
            "入口宽度不足 48dp：${entry.right - entry.left}",
            (entry.right - entry.left).value + 0.01f >= 48f,
        )
        assertTrue(
            "入口高度不足 48dp：${entry.bottom - entry.top}",
            (entry.bottom - entry.top).value + 0.01f >= 48f,
        )
        val screenWidth = composeRule.onRoot().getUnclippedBoundsInRoot().right
        assertTrue(
            "右侧留白与顶栏内边距不一致：${screenWidth - entry.right}",
            (screenWidth - entry.right).value <= 4.5f,
        )
    }

    @Test
    fun `entry expands the menu with three labelled items`() {
        setList()

        // 未展开时菜单项不存在
        composeRule.onNodeWithText("清理模块").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("更多").assertExists().performClick()

        composeRule.onNodeWithText("清理模块").assertExists()
        composeRule.onNodeWithText("导入模块").assertExists()
        composeRule.onNodeWithText("导出全部").assertExists()
        composeRule.onNodeWithTag("menu-cleanup").assertExists()
        composeRule.onNodeWithTag("menu-import").assertExists()
        composeRule.onNodeWithTag("menu-export-all").assertExists()
    }

    @Test
    fun `cleanup item runs its action and closes the menu`() {
        var cleanup = 0
        setList(onOpenCleanup = { cleanup++ })

        composeRule.onNodeWithTag("more-entry").performClick()
        composeRule.onNodeWithTag("menu-cleanup").performClick()

        assertEquals(1, cleanup)
        composeRule.onNodeWithText("清理模块").assertDoesNotExist()
    }

    @Test
    fun `import item runs its action and closes the menu`() {
        var imported = 0
        setList(onImport = { imported++ })

        composeRule.onNodeWithTag("more-entry").performClick()
        composeRule.onNodeWithTag("menu-import").performClick()

        assertEquals(1, imported)
        composeRule.onNodeWithText("导入模块").assertDoesNotExist()
    }

    @Test
    fun `export item runs its action and closes the menu`() {
        var exported = 0
        setList(onExportAll = { exported++ })

        composeRule.onNodeWithTag("more-entry").performClick()
        composeRule.onNodeWithTag("menu-export-all").performClick()

        assertEquals(1, exported)
        composeRule.onNodeWithText("导出全部").assertDoesNotExist()
    }
}
