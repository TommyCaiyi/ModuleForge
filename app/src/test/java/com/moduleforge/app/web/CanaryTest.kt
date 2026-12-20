package com.moduleforge.app.web

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 金丝雀判定：红色方块按 CSS 8,8 + 40x40 注入，截图里在不在决定查哪一边。
 *
 * 这里用真实 Bitmap 验证三件事：
 * 1. 正常合成（红块在预期位置）→ 有；
 * 2. 红块被换成米色（模拟「连注入的元素都没上屏」）→ 无；
 * 3. 位置随 density 换算正确（dpr 3.5 的真机上不能按 1 倍算）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CanaryTest {

    private fun frame(width: Int, height: Int, density: Float, red: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFFF2E6D8.toInt())
        if (red) {
            val left = 8f * density
            val top = 8f * density
            val side = 40f * density
            canvas.drawRect(left, top, left + side, top + side, android.graphics.Paint().apply {
                color = Color.RED
            })
        }
        return bitmap
    }

    @Test
    fun `matches and misses are saved as one picture`() {
        val hit = frame(1312, 2483, 3.5f, red = true)
        val miss = frame(1312, 2483, 3.5f, red = false)
        val w = 320
        val h = 200
        val left = Bitmap.createBitmap(hit, 0, 0, w, h)
        val right = Bitmap.createBitmap(miss, 0, 0, w, h)
        val out = Bitmap.createBitmap(w * 2 + 16, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(left, 0f, 0f, null)
        canvas.drawBitmap(right, (w + 16).toFloat(), 0f, null)
        val dir = java.io.File("build/test-artifacts")
        dir.mkdirs()
        java.io.FileOutputStream(java.io.File(dir, "canary-present-vs-missing.png")).use {
            out.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        println("金丝雀对比图已写入 build/test-artifacts/canary-present-vs-missing.png")
    }

    @Test
    fun `canary is found when the compositor puts it on screen`() {
        val bitmap = frame(1312, 2483, 3.5f, red = true)
        val canary = ScreenCapture.canary(bitmap, 3.5f)
        println("canary(red) = ${canary.line()}")
        assertTrue(canary.line(), canary.present)
        assertTrue("预期区域几乎全是红：${canary.line()}", canary.ratio > 0.5f)
        assertTrue(canary.frameRedRatio > 0.0001f)
    }

    @Test
    fun `missing canary means compositing never reached the screen`() {
        val bitmap = frame(1312, 2483, 3.5f, red = false)
        val canary = ScreenCapture.canary(bitmap, 3.5f)
        println("canary(none) = ${canary.line()}")
        assertFalse(canary.line(), canary.present)
        assertTrue(canary.ratio < 0.01f)
    }

    @Test
    fun `wrong scale is caught by the density conversion`() {
        // 按 3.5 倍画、却用 1 倍去采样：预期区域里没有红块，全帧红仍在，判据要能兜住
        val bitmap = frame(1312, 2483, 3.5f, red = true)
        val canary = ScreenCapture.canary(bitmap, 1f)
        println("canary(wrong scale) = ${canary.line()}")
        assertTrue("全帧有红时仍应判有（避免密度不一致导致误判合成问题）", canary.present)
    }
}
