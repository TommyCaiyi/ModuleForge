package com.moduleforge.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsToggleable
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.llm.GenerationProgress
import com.moduleforge.app.llm.MatchCandidate
import com.moduleforge.app.llm.MatchProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 首页与改需求页共用的输入容器：
 * 输入框、参考图按钮、直接生成开关与发送按钮必须在同一个容器和同一条工具条里。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class HomeMatchUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private companion object {
        /** 当前输入框里的文字（与提交给匹配的愿望可能不同，用来证明复制的是后者）。 */
        const val INPUT_TEXT = "想要一个能帮我专注 25 分钟的工具"

        /** 本次提交给匹配的原始愿望文本。 */
        const val MATCHED_WISH = "帮我盯住 25 分钟的专注时间"
    }

    private val clipboard: ClipboardManager
        get() = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private fun clipboardText(): String? =
        clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

    private fun setClipboard(text: String) {
        clipboard.setPrimaryClip(ClipData.newPlainText("test", text))
    }

    @Test
    fun `home composer groups input attachments toggle and send`() {
        setHome()

        composeRule.onNodeWithTag("wish-composer").assertExists()
        composeRule.onNodeWithTag("wish-input").assertExists()
        composeRule.onNodeWithContentDescription("添加参考图片").assertExists()
        composeRule.onNodeWithTag("skip-match-toggle").assertExists().assertIsToggleable().assertIsOff()
        composeRule.onNodeWithText("直接生成").assertExists()
        composeRule.onNodeWithContentDescription("凝成魔方").assertExists()
    }

    @Test
    fun `toolbar controls live inside the composer bounds`() {
        setHome()

        val composer = composeRule.onNodeWithTag("wish-composer").getUnclippedBoundsInRoot()
        val toggle = composeRule.onNodeWithTag("skip-match-toggle").getUnclippedBoundsInRoot()
        val send = composeRule.onNodeWithContentDescription("凝成魔方").getUnclippedBoundsInRoot()
        val attach = composeRule.onNodeWithContentDescription("添加参考图片").getUnclippedBoundsInRoot()

        listOf(toggle, send, attach).forEach { bounds ->
            assertTrue("工具条控件应在输入容器内：$bounds / $composer", bounds.top >= composer.top)
            assertTrue("工具条控件应在输入容器内：$bounds / $composer", bounds.bottom <= composer.bottom)
        }
        // 附件在左、发送在右，开关在两者之间
        assertTrue(attach.left <= toggle.left)
        assertTrue(toggle.right <= send.left)
    }

    @Test
    fun `toggling directly-generate reports the new value`() {
        val changes = mutableListOf<Boolean>()
        setHome(onSkipMatchingChange = { changes.add(it) })

        composeRule.onNodeWithTag("skip-match-toggle").performClick()

        assertEquals(listOf(true), changes)
    }

    @Test
    fun `checked direct toggle is on and label is clickable`() {
        val changes = mutableListOf<Boolean>()
        setHome(skipMatching = true, onSkipMatchingChange = { changes.add(it) })

        composeRule.onNodeWithTag("skip-match-toggle").assertIsOn()
        composeRule.onNodeWithText("直接生成").performClick()
        assertEquals(listOf(false), changes)
    }

    @Test
    fun `reference images preview inside composer and can be removed`() {
        var removed: Uri? = null
        val uri = Uri.parse("content://test/image-1")
        setHome(images = listOf(uri), onRemoveImage = { removed = it })

        composeRule.onNodeWithContentDescription("移除图片").assertExists().performClick()

        assertEquals(uri, removed)
    }

    @Test
    fun `send button submits the current requirement`() {
        var submitted: String? = null
        setHome(onGenerate = { submitted = it })

        composeRule.onNodeWithContentDescription("凝成魔方").performClick()

        assertEquals("想要一个能帮我专注 25 分钟的工具", submitted)
    }

    @Test
    fun `running card keeps cancel and the composer stays usable`() {
        var cancelled = 0
        setHome(
            matchState = MatchState.Running,
            matchProgress = MatchProgress(elapsedMs = 800, receivedChars = 24),
            onCancelMatch = { cancelled++ },
        )

        composeRule.onNodeWithTag("skip-match-toggle").assertExists().assertIsToggleable()
        composeRule.onNodeWithTag("match-running-card").assertExists()
        composeRule.onNodeWithText("正在看看有没有现成的魔方").assertExists()
        composeRule.onNodeWithText("取消").performClick()
        assertEquals(1, cancelled)
    }

    @Test
    fun `hit card keeps its open action`() {
        var opened: String? = null
        setHome(
            matchState = MatchState.Hit("mod-focus", "番茄钟", "已有 25 分钟专注计时", "想要一个能帮我专注 25 分钟的工具"),
            onOpenModule = { opened = it },
        )
        composeRule.onNodeWithTag("match-hit-card").assertExists()
        composeRule.onNodeWithText("打开这个魔方").performClick()
        assertEquals("mod-focus", opened)
    }

    @Test
    fun `partial card shows coverage diff and switches candidate`() {
        var switched = 0
        var created = 0
        setHome(
            matchState = MatchState.Partial(
                candidates = listOf(
                    MatchCandidate("mod-focus", "番茄钟", "能计时", listOf("专注计时"), listOf("统计报表"), 70),
                    MatchCandidate("mod-ledger", "记账本", "只能记账", listOf("记录收支"), listOf("专注计时"), 30),
                ),
                index = 0,
                wish = "专注计时还要统计",
            ),
            onSwitchMatch = { switched++ },
            onCreateMatch = { created++ },
        )

        composeRule.onNodeWithTag("match-partial-card").assertExists()
        composeRule.onNodeWithTag("match-partial-diff")
            .assertTextContains("已覆盖：专注计时；缺口：统计报表", substring = true)
        composeRule.onNodeWithTag("match-partial-recommendation")
            .assertTextContains("建议融合改造", substring = true)
        composeRule.onNodeWithTag("match-partial-switch").performClick()
        composeRule.onNodeWithTag("match-partial-create").performClick()
        assertEquals(1, switched)
        assertEquals(1, created)
    }

    @Test
    fun `match hit alone does not copy the wish`() {
        setClipboard("原来的剪贴板")
        setHome(
            matchState = MatchState.Hit("mod-focus", "番茄钟", "已有 25 分钟专注计时", MATCHED_WISH),
        )

        composeRule.onNodeWithTag("match-hit-card").assertExists()
        assertEquals("匹配结果出现时不得自动复制", "原来的剪贴板", clipboardText())
    }

    @Test
    fun `opening the matched module copies the submitted wish`() {
        setClipboard("原来的剪贴板")
        setHome(
            matchState = MatchState.Hit("mod-focus", "番茄钟", "已有 25 分钟专注计时", MATCHED_WISH),
        )

        composeRule.onNodeWithText("打开这个魔方").performClick()

        assertEquals("应复制本次提交给匹配的愿望原文", MATCHED_WISH, clipboardText())
    }

    @Test
    fun `direct generation never copies anything`() {
        var submitted: String? = null
        setClipboard("原来的剪贴板")
        setHome(onGenerate = { submitted = it })

        composeRule.onNodeWithContentDescription("凝成魔方").performClick()

        assertEquals(INPUT_TEXT, submitted)
        assertEquals("未命中/直接生成路径不得复制", "原来的剪贴板", clipboardText())
    }

    @Test
    fun `opening still navigates to the module after copying`() {
        var opened: String? = null
        setClipboard("原来的剪贴板")
        setHome(
            matchState = MatchState.Hit("mod-focus", "番茄钟", "已有 25 分钟专注计时", MATCHED_WISH),
            onOpenModule = { opened = it },
        )

        composeRule.onNodeWithText("打开这个魔方").performClick()

        assertEquals("复制后必须仍然进入模块", "mod-focus", opened)
        assertEquals(MATCHED_WISH, clipboardText())
    }

    @Test
    fun `failed card keeps retry`() {
        var retried = 0
        setHome(
            matchState = MatchState.Failed("暂时无法判断有没有现成的魔方：网络请求失败，请检查网络后重试。"),
            onRetryMatch = { retried++ },
        )
        composeRule.onNodeWithTag("match-failed-card").assertExists()
        composeRule.onNodeWithText("重试匹配").performClick()
        assertEquals(1, retried)
    }

    @Test
    fun `redo page reuses the composer without direct-generate toggle`() {
        composeRule.setContent {
            ModuleForgeTheme {
                GenerateScreen(
                    moduleName = "番茄钟",
                    requirement = "把休息时间改成 10 分钟",
                    onRequirementChange = {},
                    images = emptyList(),
                    onAddImages = {},
                    onRemoveImage = {},
                    genState = GenState.Idle,
                    progress = GenerationProgress(),
                    hasApiKey = true,
                    onBack = {},
                    onGenerate = {},
                    onCancel = {},
                    onOpenSettings = {},
                )
            }
        }

        composeRule.onNodeWithTag("wish-composer").assertExists()
        composeRule.onNodeWithContentDescription("修改模块").assertExists()
        composeRule.onNodeWithContentDescription("添加参考图片").assertExists()
        composeRule.onNodeWithTag("skip-match-toggle").assertDoesNotExist()
    }

    private fun setHome(
        matchState: MatchState = MatchState.Idle,
        matchProgress: MatchProgress = MatchProgress(),
        skipMatching: Boolean = false,
        images: List<Uri> = emptyList(),
        onSkipMatchingChange: (Boolean) -> Unit = {},
        onRemoveImage: (Uri) -> Unit = {},
        onGenerate: (String) -> Unit = {},
        onRetryMatch: () -> Unit = {},
        onCancelMatch: () -> Unit = {},
        onDismissMatch: () -> Unit = {},
        onOpenModule: (String) -> Unit = {},
        onRedoMatch: () -> Unit = {},
        onCreateMatch: () -> Unit = {},
        onSwitchMatch: () -> Unit = {},
        onMatchOpened: () -> Unit = {},
    ) {
        composeRule.setContent {
            ModuleForgeTheme {
                HomeScreen(
                    requirement = INPUT_TEXT,
                    onRequirementChange = {},
                    images = images,
                    onAddImages = {},
                    onRemoveImage = onRemoveImage,
                    genState = GenState.Idle,
                    progress = GenerationProgress(),
                    hasApiKey = true,
                    onGenerate = onGenerate,
                    onCancel = {},
                    onOpenSettings = {},
                    onOpenList = {},
                    matchState = matchState,
                    matchProgress = matchProgress,
                    skipMatching = skipMatching,
                    onSkipMatchingChange = onSkipMatchingChange,
                    onRetryMatch = onRetryMatch,
                    onCancelMatch = onCancelMatch,
                    onDismissMatch = onDismissMatch,
                    onOpenModule = onOpenModule,
                    onRedoMatch = onRedoMatch,
                    onCreateMatch = onCreateMatch,
                    onSwitchMatch = onSwitchMatch,
                    onMatchOpened = onMatchOpened,
                )
            }
        }
    }
}
