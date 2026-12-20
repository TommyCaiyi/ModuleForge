package com.moduleforge.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * 运行页菜单按钮的圆点角标：取真实语义树 bounds，断言圆点与可见字形的位置关系。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class RunMenuBadgeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `dot overlaps visible glyph corner by 3dp and is not clipped`() {
        composeRule.setContent {
            ModuleForgeTheme {
                Box(
                    Modifier.size(48.dp).testTag("button"),
                    contentAlignment = Alignment.Center,
                ) {
                    RunMenuIcon(showDot = true)
                }
            }
        }

        val icon = composeRule.onNodeWithTag("run-menu-icon").getUnclippedBoundsInRoot()
        val glyph = composeRule.onNodeWithTag("run-menu-glyph").getUnclippedBoundsInRoot()
        val dot = composeRule.onNodeWithTag("run-menu-dot").getUnclippedBoundsInRoot()
        val dotClipped = composeRule.onNodeWithTag("run-menu-dot").getBoundsInRoot()
        val button = composeRule.onNodeWithTag("button").getUnclippedBoundsInRoot()

        assertNear(24.dp, icon.right - icon.left)
        assertNear(24.dp, icon.bottom - icon.top)
        assertNear(18.dp, glyph.right - glyph.left)
        assertNear(12.dp, glyph.bottom - glyph.top)
        assertNear(3.dp, glyph.left - icon.left)
        assertNear(6.dp, glyph.top - icon.top)

        assertNear(8.dp, dot.right - dot.left)
        assertNear(8.dp, dot.bottom - dot.top)

        val centerX = (dot.left + dot.right) / 2
        val centerY = (dot.top + dot.bottom) / 2
        assertNear(glyph.right + 1.dp, centerX)
        assertNear(glyph.top - 1.dp, centerY)
        assertNear(3.dp, glyph.right - dot.left)
        assertNear(3.dp, dot.bottom - glyph.top)

        assertNear(0.dp, dotClipped.left - dot.left)
        assertNear(0.dp, dotClipped.top - dot.top)
        assertNear(0.dp, dotClipped.right - dot.right)
        assertNear(0.dp, dotClipped.bottom - dot.bottom)

        assertTrue("dot $dot outside button $button", dot.left >= button.left)
        assertTrue("dot $dot outside button $button", dot.top >= button.top)
        assertTrue("dot $dot outside button $button", dot.right <= button.right)
        assertTrue("dot $dot outside button $button", dot.bottom <= button.bottom)
    }

    @Test
    fun `no dot when there is no new error`() {
        composeRule.setContent {
            ModuleForgeTheme { RunMenuIcon(showDot = false) }
        }
        composeRule.onNodeWithTag("run-menu-dot").assertDoesNotExist()
    }

    private fun assertNear(expected: Dp, actual: Dp) {
        assertTrue("expected $expected, actual $actual", abs((expected - actual).value) <= 0.51f)
    }
}
