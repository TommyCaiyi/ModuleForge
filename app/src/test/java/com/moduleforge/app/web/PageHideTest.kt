package com.moduleforge.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「内容藏在哪」的判定：用真实 Chrome 跑出来的祖先链 JSON，而不是手写对象。
 *
 * 三个夹具由 /tmp/mfv120/run.js 生成，分别把页面内容用三种方式藏起来：
 * - hidden：`#app{opacity:0}`
 * - frozen：`#app{animation: mfIn 2s paused both}`，起始帧 `opacity:0`
 * - drawn ：正常，应判「没有藏」
 */
class PageHideTest {

    private fun probe(name: String): NativeGlProbe {
        val raw = javaClass.classLoader!!.getResourceAsStream("probe/$name.json")
            ?.use { String(it.readBytes(), Charsets.UTF_8) }
            ?: error("缺少 $name.json")
        return NativeGlProbeScript.parse(org.json.JSONObject.quote(raw))!!
    }

    @Test
    fun `opacity zero on an ancestor is reported`() {
        val p = probe("hidden")
        assertTrue("祖先链至少要有 canvas/#stage/#app/body/html", p.chain.size >= 4)
        val reason = PageHide.evaluate(p.chain, p.texts)
        println("hidden → $reason")
        assertTrue(reason, reason.contains("opacity=0"))
        assertTrue(reason.contains("#app"))
        assertTrue("这条可以靠样式覆盖修", PageHide.patchable(reason))
    }

    @Test
    fun `animation stuck at start frame is preferred over plain opacity`() {
        val p = probe("frozen")
        val reason = PageHide.evaluate(p.chain, p.texts)
        println("frozen → $reason")
        assertTrue("必须报「动画停在起始帧」而不是普通 opacity：$reason", reason.contains("动画停在起始帧"))
        assertTrue(reason.contains("mfIn"))
        assertTrue(PageHide.patchable(reason))
        assertTrue("页面确实有动画", p.animTotal >= 1)
    }

    @Test
    fun `healthy ancestor chain reports nothing hidden`() {
        val p = probe("drawn")
        assertEquals("", PageHide.evaluate(p.chain, p.texts))
        assertFalse(PageHide.patchable(""))
    }

    @Test
    fun `chain keeps every node style`() {
        val p = probe("drawn")
        val canvas = p.chain.first()
        assertEquals("canvas", canvas.name)
        assertEquals(1f, canvas.opacity, 0.001f)
        assertEquals("visible", canvas.visibility)
        assertEquals("none", canvas.clip)
        assertTrue(canvas.line().contains("transform="))
        assertTrue(p.texts.isNotEmpty())
        assertTrue(p.texts.first().line().contains("color="))
    }
}
