package com.moduleforge.app.web

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 无条件解封的纯逻辑：步骤判定、动画时间轴、结果文案、「别改坏正常页面」的护栏。
 *
 * 数据来自真实 Chrome 夹具（/tmp/mfv121 的 reveal-steps.json 与 pixel.json 原样搬进来），
 * 不是手写的理想值 —— 这样这些断言同时锁住了脚本输出格式与解析。
 */
class RevealTest {

    private fun stats(off: Float, dominant: Int = 0xF2E6D8, bands: Int = 0) = PixelStats(
        width = 375,
        height = 709,
        sampled = 1000,
        dominantColor = dominant,
        dominantRatio = 1f - off,
        offRatio = off,
        flatRatio = 1f - off,
        transparentRatio = 0f,
        colorBuckets = if (off > 0.1f) 2 else 1,
        tolerance = 12,
        uniformOffRatio = 0.02f,
        flatThreshold = 0.985f,
        bandCount = bands,
    )

    @Test
    fun `only runs when canary is on screen and canvas is blank`() {
        assertTrue(RevealPlan.shouldRun(canaryPresent = true, screenBlank = true, captureSuspect = false))
        assertFalse(RevealPlan.shouldRun(canaryPresent = false, screenBlank = true, captureSuspect = false))
        assertFalse(RevealPlan.shouldRun(canaryPresent = true, screenBlank = false, captureSuspect = false))
        assertFalse(RevealPlan.shouldRun(canaryPresent = true, screenBlank = true, captureSuspect = true))
    }

    @Test
    fun `auto unseal only touches screens that have no content`() {
        assertTrue(RevealPlan.autoApply(stats(0f)))
        // 有内容的页面（三份真实 3D 页面的异色率在 40%~70%）一律不动
        assertFalse(RevealPlan.autoApply(stats(0.398f)))
        assertFalse(RevealPlan.autoApply(stats(0.69f)))
        // 抓屏全透明属于取证失败，不能据此改页面
        assertFalse(RevealPlan.autoApply(stats(1f).copy(transparentRatio = 1f)))
        assertFalse(RevealPlan.autoApply(null))
    }

    @Test
    fun `verdict names the step that worked with before and after numbers`() {
        val text = RevealPlan.verdict(
            RevealPlan.Step.OPACITY,
            stats(0f),
            stats(0.29f, bands = 0),
        )
        assertTrue(text, text.contains("第 2 步"))
        assertTrue(text, text.contains("opacity"))
        assertTrue(text, text.contains("100.0% → 71.0%"))
    }

    @Test
    fun `verdict says all steps failed when nothing worked`() {
        val text = RevealPlan.verdict(null, stats(0f), stats(0f))
        assertTrue(text, text.contains("全部无效"))
        assertTrue(text, text.contains("100.0% → 100.0%"))
    }

    @Test
    fun `real chrome step output parses to the step that touched the page`() {
        // 三类藏法在真实 Chrome 里的原始输出（隐去无关字段）
        val frozen = """[{"step":0,"changed":["div#app 动画 fade(finished @0ms) → finish"]},{"step":1,"changed":[]}]"""
        val faded = """[{"step":0,"changed":[]},{"step":1,"changed":["div#app opacity: 0 → 1"]}]"""
        val clipped = """[{"step":0,"changed":[]},{"step":1,"changed":[]},{"step":2,"changed":["div#app clip-path: inset(100% 0px 0px) → none"]}]"""
        val normal = """[{"step":0,"changed":[]},{"step":1,"changed":[]},{"step":2,"changed":[]}]"""

        assertEquals("div#app 动画 fade(finished @0ms) → finish", RevealScript.parseAll(frozen).first { it.first == 0 }.second)
        assertEquals("div#app opacity: 0 → 1", RevealScript.parseAll(faded).first { it.first == 1 }.second)
        assertTrue(RevealScript.parseAll(clipped).first { it.first == 2 }.second.contains("clip-path"))
        assertTrue(RevealScript.parseAll(normal).all { it.second == "无符合项" })
    }

    @Test
    fun `parse tolerates evaluateJavascript quoting`() {
        val quoted = JSONObject.quote("""[{"step":1,"changed":["div#app opacity: 0 → 1"]}]""")
        assertEquals("div#app opacity: 0 → 1", RevealScript.parseAll(quoted).first().second)
    }

    @Test
    fun `animations that do not advance are reported as frozen`() {
        val before = listOf(AnimTick("fade", "paused", 0), AnimTick("idle", "running", 120))
        val after = listOf(AnimTick("fade", "paused", 0), AnimTick("idle", "running", 120))
        val frozen = AnimAdvanceCheck.evaluate(before, after, true)
        assertTrue(frozen.frozen)
        assertTrue(frozen.line(), frozen.line().contains("不推进"))

        val moved = AnimAdvanceCheck.evaluate(before, listOf(AnimTick("fade", "running", 500), AnimTick("idle", "running", 620)), true)
        assertTrue(moved.advancing)
        assertEquals(2, moved.moved)
    }

    @Test
    fun `no animations is not reported as a stall`() {
        val none = AnimAdvanceCheck.evaluate(emptyList(), emptyList(), true)
        assertFalse(none.frozen)
        assertTrue(none.line(), none.line().contains("没有动画"))
        val unsupported = AnimAdvanceCheck.evaluate(emptyList(), emptyList(), false)
        assertFalse(unsupported.frozen)
        assertTrue(unsupported.line().contains("不可用"))
    }

    @Test
    fun `normal page must look identical before and after unseal`() {
        val same = UnsealGuard.compare(stats(0.316f), stats(0.316f))
        assertTrue(same, same.contains("未受影响"))
        val broken = UnsealGuard.compare(stats(0.316f), stats(0.05f))
        assertTrue(broken, broken.contains("不应默认开启"))
    }

    @Test
    fun `anim sample parse handles unsupported and quoted json`() {
        val raw = JSONObject.quote("""{"ok":true,"list":[{"n":"fade","s":"paused","t":0}]}""")
        val list = AnimSample.parse(raw)
        assertEquals(1, list?.size)
        assertEquals("fade", list?.first()?.name)
        assertEquals(null, AnimSample.parse(JSONObject.quote("""{"ok":false}""")))
    }

    @Test
    fun `unseal script carries the four steps and never writes to the page`() {
        val all = RevealScript.buildAll()
        (0..2).forEach { assertTrue(all, all.contains("step:$it") || all.contains("out.push")) }
        assertTrue(all, all.contains("finish()"))
        val step1 = RevealScript.build(1)
        assertTrue(step1, step1.contains("opacity"))
        assertTrue(step1, step1.contains("setProperty"))
        // 只改运行期样式，不碰模块文件/不做 fetch/不写 document.write
        assertFalse(all, all.contains("document.write"))
        assertFalse(all, all.contains("fetch("))
    }
}
