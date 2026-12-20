package com.moduleforge.app.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.moduleforge.app.llm.GenerationProgress
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 首页「猜你想做」卡片：展示、整行填入输入框与手动换一批。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class HomeRecommendationUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `card shows suggestions and fills the input when picked`() {
        var picked: String? = null
        setHome(
            recommendations = RecommendationUi(
                items = listOf("想记录今天喝了几次水", "想让自己下午更提神"),
                fromAi = true,
            ),
            onPickRecommendation = { picked = it },
        )

        composeRule.onNodeWithTag("wish-recommendation-card").assertExists()
        composeRule.onNodeWithText("猜你想做").assertExists()
        // 标题旁的信息小字已按反馈删除，只保留标题与换一批
        composeRule.onNodeWithText("根据你的愿望与当下时间").assertDoesNotExist()
        composeRule.onAllNodesWithTag("wish-recommendation-item").assertCountEquals(2)

        composeRule.onAllNodesWithTag("wish-recommendation-item")[0].performClick()
        assertEquals("想记录今天喝了几次水", picked)
    }

    @Test
    fun `items have no generate button and only fill the input`() {
        var picked: String? = null
        setHome(
            recommendations = RecommendationUi(items = listOf("想提醒自己多喝水"), fromAi = true),
            onPickRecommendation = { picked = it },
        )

        composeRule.onAllNodesWithTag("wish-recommendation-generate").assertCountEquals(0)
        composeRule.onNodeWithText("生成").assertDoesNotExist()
        composeRule.onAllNodesWithTag("wish-recommendation-item")[0].performClick()

        assertEquals("想提醒自己多喝水", picked)
    }

    @Test
    fun `refresh button asks for a new batch`() {
        var refreshed = 0
        setHome(
            recommendations = RecommendationUi(items = listOf("做一个喝水提醒"), fromAi = true),
            onRefreshRecommendations = { refreshed++ },
        )

        composeRule.onNodeWithTag("wish-recommendation-refresh").performClick()

        assertEquals(1, refreshed)
    }

    @Test
    fun `local fallback is labelled and explains why`() {
        setHome(
            recommendations = RecommendationUi(
                items = listOf("想找点适合冬天的热饮"),
                fromAi = false,
                notice = "还没有愿望记录，先按当前时段给你几条本地建议。",
            ),
        )

        composeRule.onNodeWithText("本地建议").assertExists()
        composeRule.onNodeWithText("还没有愿望记录，先按当前时段给你几条本地建议。").assertExists()
        composeRule.onNodeWithText("想找点适合冬天的热饮").assertExists()
    }

    @Test
    fun `loading shows only skeleton rows and hides previous items`() {
        composeRule.mainClock.autoAdvance = false
        setHome(
            recommendations = RecommendationUi(
                items = listOf("旧的模型推荐"),
                loading = true,
                fromAi = true,
                skeletonCount = 3,
            ),
        )
        composeRule.mainClock.advanceTimeBy(200)

        composeRule.onAllNodesWithTag("wish-recommendation-skeleton").assertCountEquals(3)
        composeRule.onNodeWithText("旧的模型推荐").assertDoesNotExist()
        composeRule.onNodeWithText("本地建议").assertDoesNotExist()
        composeRule.onNodeWithText("正在结合你的习惯想一想…").assertExists()
    }

    @Test
    fun `spinner and refresh button share one slot and never show together`() {
        composeRule.mainClock.autoAdvance = false
        val loading = mutableStateOf(true)
        composeRule.setContent {
            ModuleForgeTheme {
                HomeScreen(
                    requirement = "",
                    onRequirementChange = {},
                    images = emptyList(),
                    onAddImages = {},
                    onRemoveImage = {},
                    genState = GenState.Idle,
                    progress = GenerationProgress(),
                    hasApiKey = true,
                    onGenerate = {},
                    onCancel = {},
                    onOpenSettings = {},
                    onOpenList = {},
                    recommendations = RecommendationUi(
                        items = if (loading.value) emptyList() else listOf("做一个喝水提醒"),
                        loading = loading.value,
                        fromAi = true,
                        skeletonCount = 3,
                    ),
                    onRefreshRecommendations = {},
                    onPickRecommendation = {},
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(200)

        val loadingBounds = composeRule
            .onNodeWithTag("wish-recommendation-actions")
            .getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("wish-recommendation-loading").assertExists()
        composeRule.onNodeWithTag("wish-recommendation-refresh").assertDoesNotExist()

        loading.value = false
        composeRule.mainClock.advanceTimeBy(200)

        val idleBounds = composeRule
            .onNodeWithTag("wish-recommendation-actions")
            .getUnclippedBoundsInRoot()
        assertEquals(
            "加载前后槽位高度必须一致",
            (loadingBounds.bottom - loadingBounds.top).value,
            (idleBounds.bottom - idleBounds.top).value,
            0.01f,
        )
        composeRule.onNodeWithTag("wish-recommendation-refresh").assertExists()
        composeRule.onNodeWithTag("wish-recommendation-loading").assertDoesNotExist()
    }

    @Test
    fun `empty recommendations render no card`() {
        setHome()

        composeRule.onNodeWithTag("wish-recommendation-card").assertDoesNotExist()
    }

    private fun setHome(
        recommendations: RecommendationUi = RecommendationUi(),
        onRefreshRecommendations: () -> Unit = {},
        onPickRecommendation: (String) -> Unit = {},
    ) {
        composeRule.setContent {
            ModuleForgeTheme {
                HomeScreen(
                    requirement = "",
                    onRequirementChange = {},
                    images = emptyList(),
                    onAddImages = {},
                    onRemoveImage = {},
                    genState = GenState.Idle,
                    progress = GenerationProgress(),
                    hasApiKey = true,
                    onGenerate = {},
                    onCancel = {},
                    onOpenSettings = {},
                    onOpenList = {},
                    recommendations = recommendations,
                    onRefreshRecommendations = onRefreshRecommendations,
                    onPickRecommendation = onPickRecommendation,
                )
            }
        }
    }
}
