package com.moduleforge.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 探针契约测试：直接用**真实 Chrome 跑出来的 JSON** 验证 [NativeGlProbeScript.parse]。
 *
 * 三份 JSON 由 /tmp/mfv119/run.js 生成：把 HostProbe / NativeGlProbeScript / RenderCompat
 * 从 Kotlin 源码里原样抠出来，塞进 Chrome 渲染的故障页再取回结果：
 * - nodraw：three 加载、渲染器建好，但一次 render 都没调（真机那种「一片米色」）
 * - drawn ：render 在跑、画布内部有内容
 * - masked：画布被上层 div 盖住
 * 所以这里测的不是「假数据能不能解析」，而是「页面真的会产出的东西能不能被原生读懂」。
 */
class NativeGlProbeContractTest {

    private fun load(name: String): NativeGlProbe {
        val raw = javaClass.classLoader!!.getResourceAsStream("probe/$name.json")
            ?.use { String(it.readBytes(), Charsets.UTF_8) }
            ?: error("缺少 $name.json")
        val probe = NativeGlProbeScript.parse(org.json.JSONObject.quote(raw))
        assertNotNull("探针结果解析失败：$name", probe)
        return probe!!
    }

    @Test
    fun `nine grid hit test reports the canvas when nothing covers it`() {
        val probe = load("drawn")
        assertEquals(9, probe.hits.size)
        assertEquals("canvas", probe.centerHit!!.tag)
        assertTrue("中心就是画布时不能说被覆盖：${probe.mask}", probe.mask.contains("画布"))
        assertFalse(probe.mask.contains("覆盖"))
        assertTrue("必须带祖先链", probe.centerHit!!.chain.contains("#stage"))
        assertTrue(probe.centerHit!!.chain.contains("#app"))
    }

    @Test
    fun `overlay on top of the canvas is reported as covering`() {
        val probe = load("masked")
        assertEquals(9, probe.hits.size)
        assertEquals("div", probe.centerHit!!.tag)
        assertEquals("veil", probe.centerHit!!.id)
        assertTrue("有遮罩必须说清是谁盖的：${probe.mask}", probe.mask.contains("覆盖"))
        assertEquals("5", probe.centerHit!!.zIndex)
    }

    @Test
    fun `loop snapshot separates page frames from observer frames`() {
        val idle = load("nodraw").loop!!
        assertTrue("观测器必须装上", idle.installed)
        assertEquals("visible", idle.visibility)
        assertEquals("页面没排帧时必须能看出来", 0, idle.pageTotal)
        assertTrue("页面帧=0 要给出「动画循环没启动」的判定：${idle.verdict()}", idle.pageIdle)

        val busy = load("drawn").loop!!
        assertTrue("页面在跑时页面帧必须为正：${busy.pageTotal}", busy.pageTotal > 0)
        assertFalse(busy.pageIdle)
        assertTrue("必须捕获到 unhandledrejection", busy.rejections > 0)
        assertTrue("必须能看到 three 的加载线路：${busy.resources}", busy.resources.contains("three.min.js"))
    }

    @Test
    fun `render counter distinguishes never-rendered from rendered`() {
        val idle = load("nodraw").render!!
        assertEquals("没调用过 render 必须是 0", 0, idle.calls)
        assertTrue(idle.never)

        val busy = load("drawn").render!!
        assertTrue("render 调用要数到：${busy.line()}", busy.calls > 0)
        assertTrue("三角形数要能读出来：${busy.line()}", busy.triangles > 0)
        assertTrue(busy.drawCalls > 0)
        assertFalse(busy.never)
    }

    @Test
    fun `canvas internal pixels tell painted from not painted`() {
        val idle = load("nodraw").canvasPixels!!
        assertFalse("没画的画布内部必须是透明的", idle.captured)
        assertEquals(100, idle.alphaZeroPct)

        val busy = load("drawn").canvasPixels!!
        assertTrue("画了就该取到不透明像素：${busy.line()}", busy.captured)
        assertTrue("画了就该有多色内容：${busy.line()}", busy.hasContent)
        assertFalse(busy.uniform)
    }

    @Test
    fun `style snapshot keeps html and app heights`() {
        val style = load("drawn").style!!
        assertNotNull(style.canvas)
        assertNotNull(style.html)
        assertNotNull(style.app)
        assertFalse("这个夹具的 html 高度不是 0", style.htmlCollapsed)
        assertTrue(style.line().contains("html"))
        assertTrue(style.canvasExtras().contains("blend"))
    }
}
