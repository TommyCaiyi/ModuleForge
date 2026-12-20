package com.moduleforge.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.moduleforge.app.llm.GenerationProgress
import com.moduleforge.app.llm.MatchProgress
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 提交后自动滚动到处理过程/匹配结果：
 * 小屏下点发送后结果区必须进入视口；状态切换继续保持可见；
 * 用户手动上滑后不再被强制拉回，下一次提交再恢复自动滚动。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h420dp-xhdpi")
class HomeAutoScrollTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `submitting scrolls the generation progress card into view on a short screen`() {
        var genState by mutableStateOf<GenState>(GenState.Idle)
        setHome(
            genState = { genState },
            onGenerate = { genState = GenState.Running },
        )

        composeRule.onNodeWithContentDescription("凝成魔方").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("generation-progress-card").assertIsDisplayed()
    }

    @Test
    fun `matching running and hit states are both kept visible`() {
        var matchState by mutableStateOf<MatchState>(MatchState.Idle)
        setHome(
            matchState = { matchState },
            onGenerate = { matchState = MatchState.Running },
        )

        composeRule.onNodeWithContentDescription("凝成魔方").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("match-running-card").assertIsDisplayed()

        composeRule.runOnIdle {
            matchState = MatchState.Hit("mod-focus", "番茄钟", "已有 25 分钟专注计时", "做一个喝水提醒")
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("match-hit-card").assertIsDisplayed()
    }

    @Test
    fun `manual scroll up is respected until the next submit`() {
        var genState by mutableStateOf<GenState>(GenState.Idle)
        setHome(
            genState = { genState },
            onGenerate = { genState = GenState.Running },
        )

        composeRule.onNodeWithContentDescription("凝成魔方").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("generation-progress-card").assertIsDisplayed()

        composeRule.onNodeWithTag("wish-form").performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("wish-input").assertIsDisplayed()

        composeRule.runOnIdle {
            genState = GenState.Error("生成失败：" + "网络连接中断，请检查网络后重试。".repeat(6))
        }
        composeRule.waitForIdle()
        // 仍在顶部：输入容器可见，没有被强行拉到下方结果区
        composeRule.onNodeWithTag("wish-composer").assertIsDisplayed()
        composeRule.onNodeWithTag("wish-input").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("再试一次").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("generation-progress-card").assertIsDisplayed()
    }

    private fun setHome(
        genState: () -> GenState = { GenState.Idle },
        matchState: () -> MatchState = { MatchState.Idle },
        onGenerate: (String) -> Unit,
    ) {
        composeRule.setContent {
            val currentGenState = genState()
            val currentMatchState = matchState()
            ModuleForgeTheme {
                HomeScreen(
                    requirement = "做一个喝水提醒",
                    onRequirementChange = {},
                    images = emptyList(),
                    onAddImages = {},
                    onRemoveImage = {},
                    genState = currentGenState,
                    progress = GenerationProgress(),
                    hasApiKey = true,
                    onGenerate = onGenerate,
                    onCancel = {},
                    onOpenSettings = {},
                    onOpenList = {},
                    matchState = currentMatchState,
                    matchProgress = MatchProgress(),
                )
            }
        }
    }
}
