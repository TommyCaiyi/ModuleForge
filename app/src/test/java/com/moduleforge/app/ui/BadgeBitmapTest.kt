package com.moduleforge.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * 用 Robolectric NATIVE 图形模式把角标区域真正画成位图，再按像素找红点与图标字形，
 * 避免「断言自己假设的常量」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BadgeBitmapTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `native bitmap shows dot on glyph corner`() {
        rule.setContent {
            ModuleForgeTheme {
                Box(Modifier.size(96.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Box(Modifier.size(48.dp).testTag("button")) {
                        RunMenuIcon(showDot = true)
                    }
                }
            }
        }
        rule.waitForIdle()

        val content = rule.activity.findViewById<ViewGroup>(android.R.id.content)
        val view: View = content.getChildAt(0)
        assertTrue("compose view not laid out: ${view.width}x${view.height}", view.width > 0)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)
        view.draw(canvas)

        var redL = Int.MAX_VALUE
        var redT = Int.MAX_VALUE
        var redR = -1
        var redB = -1
        var darkL = Int.MAX_VALUE
        var darkT = Int.MAX_VALUE
        var darkR = -1
        var darkB = -1
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val p = bitmap.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (r > 120 && r > g + 50 && r > b + 50) {
                    redL = min(redL, x); redT = min(redT, y)
                    redR = max(redR, x); redB = max(redB, y)
                } else if (r < 130 && g < 130 && b < 130) {
                    darkL = min(darkL, x); darkT = min(darkT, y)
                    darkR = max(darkR, x); darkB = max(darkB, y)
                }
            }
        }
        assertTrue("red dot not found", redR > redL)
        assertTrue("icon glyph not found", darkR > darkL)

        val scale = rule.activity.resources.displayMetrics.density
        val left = max(0, min(redL, darkL) - (8 * scale).toInt())
        val top = max(0, min(redT, darkT) - (8 * scale).toInt())
        val right = min(bitmap.width, max(redR, darkR) + (8 * scale).toInt())
        val bottom = min(bitmap.height, max(redB, darkB) + (8 * scale).toInt())
        val crop = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)

        val dir = File("build/verification/badge").apply { mkdirs() }
        FileOutputStream(File(dir, "badge-native.png")).use {
            crop.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val big = Bitmap.createScaledBitmap(crop, crop.width * 4, crop.height * 4, false)
        FileOutputStream(File(dir, "badge-native-4x.png")).use {
            big.compress(Bitmap.CompressFormat.PNG, 100, it)
        }

        val overlapX = min(redR, darkR) + 1 - max(redL, darkL)
        val overlapY = min(redB, darkB) + 1 - max(redT, darkT)
        val metrics = "density=$scale\n" +
            "dot px=($redL,$redT)-($redR,$redB) ${(redR - redL + 1) / scale}dp\n" +
            "glyph px=($darkL,$darkT)-($darkR,$darkB)\n" +
            "overlap=${overlapX}x${overlapY}px = ${overlapX / scale}dp x ${overlapY / scale}dp\n" +
            "crop=${crop.width}x${crop.height}"
        println(metrics)
        File(dir, "badge-native-metrics.txt").writeText(metrics)
        assertTrue("dot does not overlap glyph horizontally: $metrics", overlapX >= 2 * scale)
        assertTrue("dot does not overlap glyph vertically: $metrics", overlapY >= 2 * scale)
    }
}
