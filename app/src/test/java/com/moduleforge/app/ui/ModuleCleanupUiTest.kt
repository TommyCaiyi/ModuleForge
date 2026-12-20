package com.moduleforge.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleUsage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 清理入口与清理页：入口在列表顶部、按未用时长分组、未知记录单独标注、全选与批量删除。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class ModuleCleanupUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun module(
        id: String,
        daysAgo: Long? = null,
        untracked: Boolean = false,
    ): Module = Module(
        id = id,
        name = id,
        description = "",
        requirement = "",
        createdAt = NOW,
        updatedAt = NOW,
        lastUsedAt = daysAgo?.let { NOW - it * ModuleUsage.DAY_MS },
        usageUntracked = untracked,
    )

    private val modules = listOf(
        module("d120", 120),
        module("d90", 90),
        module("d30", 30),
        module("d7", 7),
        module("never"),
        module("legacy", untracked = true),
        module("recent", 1),
    )

    @Test
    fun `cleanup entry sits on module list top bar`() {
        var opened = 0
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
                    onOpenCleanup = { opened++ },
                )
            }
        }

        composeRule.onNodeWithContentDescription("更多").assertExists().performClick()
        composeRule.onNodeWithText("清理模块").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `cleanup groups unused modules and keeps unknown records separate`() {
        setCleanup()

        composeRule.onNodeWithText("90 天以上未使用").assertIsDisplayed()
        composeRule.onNodeWithText("30–90 天未使用").assertIsDisplayed()
        composeRule.onNodeWithText("7–30 天未使用").assertIsDisplayed()
        composeRule.onNodeWithText("从未使用").assertIsDisplayed()
        composeRule.onNodeWithText("使用记录未知").assertIsDisplayed()
        // 两组各 2 个 / 1 个的情况：至少 90+ 组的数量展示正确
        composeRule.onNodeWithText("2 个").assertIsDisplayed()
        // 旧数据明确标注，不能冒充「从未使用」
        composeRule.onNodeWithText("使用记录未知（升级前或导入）", substring = true).assertIsDisplayed()
        // 最近用过的模块不列入清理范围
        composeRule.onNodeWithText("另有 1 个魔方最近 7 天内用过，未列入清理范围。").assertIsDisplayed()
    }

    @Test
    fun `single item can be toggled`() {
        setCleanup()

        composeRule.onNodeWithText("已选 0 个").assertIsDisplayed()
        composeRule.onNodeWithTag("cleanup-item-d30").performClick()
        composeRule.onNodeWithText("已选 1 个").assertIsDisplayed()
        composeRule.onNodeWithTag("cleanup-item-d30").performClick()
        composeRule.onNodeWithText("已选 0 个").assertIsDisplayed()
    }

    @Test
    fun `select all then batch delete asks for confirmation`() {
        var deleted: List<String>? = null
        setCleanup(onDelete = { deleted = it })

        composeRule.onNodeWithTag("cleanup-select-all").performClick()
        // 6 个清理候选（90+ 两个、30–90、7–30、从未使用、记录未知），最近用过的那个不在内
        composeRule.onNodeWithText("删除选中（6）").assertIsDisplayed()

        composeRule.onNodeWithTag("cleanup-delete-button").performClick()
        composeRule.onNodeWithText("确定删除选中的 6 个魔方吗？", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("cleanup-confirm-delete").performClick()

        assertEquals(
            setOf("d120", "d90", "d30", "d7", "never", "legacy"),
            deleted.orEmpty().toSet(),
        )
    }

    private fun setCleanup(onDelete: (List<String>) -> Unit = {}) {
        composeRule.setContent {
            ModuleForgeTheme {
                ModuleCleanupScreen(
                    modules = modules,
                    onBack = {},
                    onDelete = onDelete,
                    now = NOW,
                )
            }
        }
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
