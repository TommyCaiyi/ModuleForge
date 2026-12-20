package com.moduleforge.app.web

import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 像素判定链路的单测。
 *
 * 这里刻意分两类输入：
 * 1. 构造出来的纯色 / 渐变 / 棋盘图 —— 验证算法本身的边界；
 * 2. 真机故障截图（上一版 1.2.15 复现时留下的设备截图）—— 验证这套算法在真实像素上
 *    确实能把「3D 区域只剩一片米色」和「正常渲染」区分开，而不是只对合成图有效。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PixelScanTest {

    private fun solid(width: Int, height: Int, color: Int): IntArray =
        IntArray(width * height) { color }

    private fun analyze(pixels: IntArray, width: Int, height: Int): PixelStats =
        PixelScan.analyze(pixels, width, height)

    @Test
    fun `pure color frame is judged as no picture`() {
        val stats = analyze(solid(240, 420, 0xFFF2E6D8.toInt()), 240, 420)
        assertTrue("整块同色必须判定为无画面", stats.uniform)
        assertTrue(stats.flat)
        assertTrue(stats.noPicture)
        assertEquals(1.0f, stats.dominantRatio, 0.0001f)
        assertEquals(0.0f, stats.offRatio, 0.0001f)
        assertEquals(1.0f, stats.flatRatio, 0.0001f)
        assertEquals("#F2E6D8", stats.hex())
    }

    @Test
    fun `vertical cream gradient is not uniform but still has no content`() {
        // 真实故障页面 #app 用的就是 linear-gradient(180deg,#f7f0e6,#e9dccb)
        val w = 240
        val h = 420
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val t = y.toFloat() / (h - 1)
            val r = lerp(0xF7, 0xE9, t)
            val g = lerp(0xF0, 0xDC, t)
            val b = lerp(0xE6, 0xCB, t)
            val color = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            for (x in 0 until w) pixels[y * w + x] = color
        }
        val stats = analyze(pixels, w, h)
        assertFalse("渐变不是整块同色", stats.uniform)
        assertTrue("渐变同样没有内容，必须靠平坦度抓到", stats.flat)
        assertTrue(stats.noPicture)
    }

    /**
     * 真机卡片上出现的「灰-米-灰」三条竖带。
     *
     * 这一例是 1.2.18 的核心回归：三条带子内部都非常平坦（平坦度 100%），
     * 亮度也几乎一样（#ECEFF5 与 #F2E6D8 的亮度是 238 / 232），
     * 旧算法只看「平坦度」就会报「无画面 100% 同色」，而图上明明有带子。
     */
    @Test
    fun `three vertical bands are content even when every band is flat`() {
        val w = 240
        val h = 420
        val pixels = bands(w, h, 0xFFECEFF5.toInt(), 0xFFF2E6D8.toInt())
        val stats = analyze(pixels, w, h)
        println("bands=${stats.summary()} 剖面=${stats.profileText()} 范围=${stats.profileRange()}")
        assertTrue("灰-米-灰必须是 3 条竖带，实际 ${stats.bandCount}", stats.bandCount >= 3)
        assertTrue("带子之间要有肉眼可见的颜色差，实际 ${stats.bandSpread}", stats.bandSpread >= 10)
        assertFalse("两种颜色不能报「只有一种颜色」", stats.onlyOneColor)
        assertFalse("两种颜色不能报「整块同色」", stats.uniform)
        assertTrue("每条带子内部确实很平坦（这就是旧算法误判的来源）", stats.flat)
        assertFalse("有竖带就必须判为有内容", stats.noPicture)
        assertTrue(stats.hasPicture)
        assertNull("图和数字不能打架", stats.conflicts())
    }

    @Test
    fun `higher windows are content too`() {
        val w = 240
        val h = 420
        val pixels = bands(w, h, 0xFFFFFFFF.toInt(), 0xFFF2E6D8.toInt())
        val stats = analyze(pixels, w, h)
        assertTrue(stats.bandCount >= 3)
        assertFalse(stats.noPicture)
    }

    @Test
    fun `small object on flat background counts as content`() {
        val w = 240
        val h = 420
        val pixels = IntArray(w * h) { 0xFFF2E6D8.toInt() }
        for (y in 160 until 260) {
            for (x in 100 until 140) pixels[y * w + x] = 0xFF224466.toInt()
        }
        val stats = analyze(pixels, w, h)
        println("object=${stats.summary()} 剖面=${stats.profileText()} 范围=${stats.profileRange()}")
        assertFalse("中间有方块就不能判无画面", stats.noPicture)
        assertTrue(stats.bandCount >= 2)
        assertFalse(stats.onlyOneColor)
    }

    @Test
    fun `checkerboard has content`() {        val w = 200
        val h = 200
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dark = ((x / 8) + (y / 8)) % 2 == 0
                pixels[y * w + x] = if (dark) 0xFF202020.toInt() else 0xFFF0F0F0.toInt()
            }
        }
        val stats = analyze(pixels, w, h)
        assertFalse(stats.uniform)
        assertFalse(stats.flat)
        assertFalse(stats.noPicture)
    }

    @Test
    fun `transparent capture is reported as blank instead of page failure`() {
        val stats = analyze(solid(120, 200, 0x00000000), 120, 200)
        assertTrue("全透明说明取证通道没拿到画面", stats.blank)
        assertFalse("全透明不能被当成页面同色去重载", stats.noPicture)
    }

    @Test
    fun `device screenshot of broken bedroom has no picture while healthy one has`() {
        val blank = load("pixels/blank-bedroom.png")
        val live = load("pixels/live-bedroom.png")
        val blankFull = PixelScan.analyze(blank.first, blank.second, blank.third)
        val liveFull = PixelScan.analyze(live.first, live.second, live.third)
        val blankCenter = crop(blank.first, blank.second, blank.third, 0.2f)
            .let { PixelScan.analyze(it.first, it.second, it.third) }
        val liveCenter = crop(live.first, live.second, live.third, 0.2f)
            .let { PixelScan.analyze(it.first, it.second, it.third) }

        println("blank full   = ${blankFull.summary()}")
        println("blank center = ${blankCenter.summary()}")
        println("live  full   = ${liveFull.summary()}")
        println("live  center = ${liveCenter.summary()}")

        assertTrue("故障截图中心区域必须判为无画面", blankCenter.noPicture)
        assertFalse("正常渲染截图中心区域必须判为有画面", liveCenter.noPicture)
        assertFalse(liveFull.noPicture)
    }

    private fun lerp(from: Int, to: Int, t: Float): Int =
        (from + (to - from) * t).toInt().coerceIn(0, 255)

    /** 灰-米-灰三条等宽竖带。 */
    private fun bands(w: Int, h: Int, edge: Int, middle: Int): IntArray {
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                pixels[y * w + x] = if (x < w / 3 || x >= w * 2 / 3) edge else middle
            }
        }
        return pixels
    }

    private fun load(name: String): Triple<IntArray, Int, Int> {
        val stream = javaClass.classLoader!!.getResourceAsStream(name)
            ?: error("缺少测试截图 $name")
        val bitmap = stream.use { BitmapFactory.decodeStream(it) }
            ?: error("截图解码失败 $name")
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()
        return Triple(pixels, width, height)
    }

    private fun crop(
        pixels: IntArray,
        width: Int,
        height: Int,
        inset: Float,
    ): Triple<IntArray, Int, Int> {
        val left = (width * inset).toInt()
        val top = (height * inset).toInt()
        val right = (width * (1f - inset)).toInt()
        val bottom = (height * (1f - inset)).toInt()
        val w = right - left
        val h = bottom - top
        val out = IntArray(w * h)
        for (y in 0 until h) {
            System.arraycopy(pixels, (top + y) * width + left, out, y * w, w)
        }
        return Triple(out, w, h)
    }
}
