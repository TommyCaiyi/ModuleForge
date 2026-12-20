package com.moduleforge.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「像素判定 → 换策略 → 重载 → 再判定」链路的纯逻辑单测。 */
class RenderSessionTest {

    private fun stats(uniform: Boolean, flat: Boolean): PixelStats = PixelStats(
        width = 100,
        height = 100,
        sampled = 100,
        dominantColor = 0xFFF2E6D8.toInt(),
        dominantRatio = if (uniform) 1f else 0.5f,
        offRatio = if (uniform) 0f else 0.5f,
        flatRatio = if (flat) 1f else 0.1f,
        transparentRatio = 0f,
        colorBuckets = if (uniform) 1 else 8,
        tolerance = PixelScan.DEFAULT_TOLERANCE,
        uniformOffRatio = PixelScan.DEFAULT_UNIFORM_OFF_RATIO,
        flatThreshold = PixelScan.DEFAULT_FLAT_THRESHOLD,
    )

    @Test
    fun `uniform frame advances one strategy per observation`() {
        val session = RenderSession("m1", RenderStrategy.NATIVE)
        val first = session.observe(hasCanvas = true, full = stats(uniform = true, flat = true), center = null)
        assertEquals(RenderDecision.Retry(RenderStrategy.RENDERER_ARGS), first)
        assertEquals(RenderStrategy.RENDERER_ARGS, session.strategy)
        assertEquals(1, session.reloads)

        session.observe(true, stats(uniform = true, flat = true), null)
        assertEquals(RenderStrategy.TONE_MAPPING, session.strategy)
        session.observe(true, stats(uniform = true, flat = true), null)
        assertEquals(RenderStrategy.SMALL_BUFFER, session.strategy)
        assertEquals(3, session.reloads)

        val last = session.observe(true, stats(uniform = true, flat = true), null)
        assertTrue(last is RenderDecision.GiveUp)
        assertEquals("最多重载 3 次", 3, session.reloads)
    }

    @Test
    fun `content stops the loop and reports the working strategy`() {
        val session = RenderSession("m2", RenderStrategy.RENDERER_ARGS)
        val decision = session.observe(true, stats(uniform = false, flat = false), null)
        assertEquals(RenderDecision.Pass(RenderStrategy.RENDERER_ARGS), decision)
        assertEquals(0, session.reloads)
    }

    @Test
    fun `center region alone can flag a broken 3d viewport`() {
        val session = RenderSession("m3", RenderStrategy.NATIVE)
        val decision = session.observe(
            hasCanvas = true,
            full = stats(uniform = false, flat = false),
            center = stats(uniform = true, flat = true),
        )
        assertTrue(decision is RenderDecision.Retry)
    }

    @Test
    fun `page without canvas is not retried`() {
        val session = RenderSession("m4", RenderStrategy.NATIVE)
        val decision = session.observe(false, stats(uniform = true, flat = true), null)
        assertEquals(RenderDecision.Skipped, decision)
        assertEquals(0, session.reloads)
    }

    @Test
    fun `capture failure is unknown instead of a page failure`() {
        val session = RenderSession("m5", RenderStrategy.NATIVE)
        assertTrue(session.observe(true, null, null) is RenderDecision.Unknown)
        val transparent = PixelStats(
            width = 10,
            height = 10,
            sampled = 100,
            dominantColor = 0,
            dominantRatio = 0f,
            offRatio = 1f,
            flatRatio = 1f,
            transparentRatio = 1f,
            colorBuckets = 0,
            tolerance = 12,
            uniformOffRatio = 0.02f,
            flatThreshold = 0.985f,
        )
        assertTrue(session.observe(true, transparent, null) is RenderDecision.Unknown)
        assertEquals(0, session.reloads)
    }

    @Test
    fun `remembered strategy is the starting point`() {
        val session = RenderSession("m6", RenderStrategy.SMALL_BUFFER)
        assertTrue(session.observe(true, stats(uniform = true, flat = true), null) is RenderDecision.Retry)
        assertEquals(RenderStrategy.WEBGL1, session.strategy)
        assertEquals(1, session.reloads)
    }

    @Test
    fun `history keeps every verdict for the user`() {
        val session = RenderSession("m7", RenderStrategy.NATIVE)
        session.observe(true, stats(uniform = true, flat = true), null)
        session.observe(true, stats(uniform = false, flat = false), null)
        assertEquals(2, session.attempts.size)
        assertEquals("无画面", session.attempts[0].verdict)
        assertEquals("有画面", session.attempts[1].verdict)
        assertTrue(session.historyText().contains("S1"))
    }
}
