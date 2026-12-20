package com.moduleforge.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.moduleforge.app.data.Module
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 模块列表的关键字搜索：实时过滤、命中描述、空结果提示、清空恢复。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class ModuleListSearchTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val modules = listOf(
        module("m1", "番茄钟", "25 分钟专注计时"),
        module("m2", "记账本", "记录每天收支"),
        module("m3", "喝水提醒", "每小时提醒喝水"),
    )

    @Test
    fun `filter matches name case insensitively and keeps order`() {
        val list = listOf(
            module("a", "Focus Timer", ""),
            module("b", "记账本", ""),
            module("c", "定时器", "focus 模式"),
        )
        assertEquals(listOf("a", "c"), filterModules(list, "FOCUS").map { it.id })
        assertEquals(listOf("b"), filterModules(list, "记账").map { it.id })
        assertSame(list, filterModules(list, "   "))
    }

    @Test
    fun `search filters by name in real time`() {
        composeRule.setContent {
            ModuleForgeTheme {
                ModuleListScreen(
                    modules = modules,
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
                )
            }
        }

        composeRule.onNodeWithText("搜索模块名或描述").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("更多").assertIsDisplayed()
        composeRule.onNodeWithTag("module-search-field").performTextInput("记账")

        composeRule.onNodeWithTag("module-card-m2").assertExists()
        composeRule.onNodeWithTag("module-card-m1").assertDoesNotExist()
        composeRule.onNodeWithTag("module-card-m3").assertDoesNotExist()
        composeRule.onNodeWithText("找到 1 个魔方 · 共 3 个").assertExists()
    }

    @Test
    fun `search matches description`() {
        composeRule.setContent {
            ModuleForgeTheme {
                ModuleListScreen(
                    modules = modules,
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
                )
            }
        }

        composeRule.onNodeWithTag("module-search-field").performTextInput("专注")
        composeRule.onNodeWithTag("module-card-m1").assertExists()
        composeRule.onNodeWithTag("module-card-m2").assertDoesNotExist()
    }

    @Test
    fun `no match shows hint and clearing restores every card`() {
        composeRule.setContent {
            ModuleForgeTheme {
                ModuleListScreen(
                    modules = modules,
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
                )
            }
        }

        composeRule.onNodeWithTag("module-search-field").performTextInput("不存在的模块")
        composeRule.onNodeWithText("没有匹配「不存在的模块」的魔方").assertExists()
        composeRule.onNodeWithTag("module-card-m1").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("清空搜索").performClick()
        composeRule.onNodeWithTag("module-card-m1").assertExists()
        composeRule.onNodeWithTag("module-card-m2").assertExists()
        composeRule.onNodeWithTag("module-card-m3").assertExists()
        composeRule.onNodeWithText("共 3 个魔方 · 长按卡片可拖动排序").assertExists()
    }

    @Test
    fun `export all button is wired`() {
        var exportedAll = 0
        composeRule.setContent {
            ModuleForgeTheme {
                ModuleListScreen(
                    modules = modules,
                    onBack = {},
                    onOpen = {},
                    onEditSource = {},
                    onRegenerate = {},
                    onEditInfo = {},
                    onDelete = {},
                    onExport = {},
                    onExportAll = { exportedAll++ },
                    onImport = {},
                    onMove = { _, _ -> },
                    onOrderCommit = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("更多").performClick()
        composeRule.onNodeWithText("导出全部").performClick()
        assertTrue(exportedAll == 1)
    }

    private fun module(id: String, name: String, description: String) = Module(
        id = id,
        name = name,
        description = description,
        requirement = "",
        createdAt = 1L,
        updatedAt = 1L,
    )
}
