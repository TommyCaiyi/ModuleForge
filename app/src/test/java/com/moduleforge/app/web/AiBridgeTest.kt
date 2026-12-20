package com.moduleforge.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiBridgeTest {

    @Test
    fun `inject places bridge before module script`() {
        val html = "<html><head><script id=\"mf-runtime-log\">var log=1;</script><script>var app=1;</script></head><body></body></html>"
        val out = AiBridge.inject(html)
        val bridge = out.indexOf("id=\"mf-ai-bridge\"")
        val app = out.indexOf("var app=1;")
        assertTrue(bridge >= 0)
        assertTrue(bridge < app)
        assertTrue(out.contains("__mfAiCall = ai"))
        assertTrue(out.contains("__mfAiDelta"))
        // 幂等
        assertEquals(out, AiBridge.inject(out))
    }

    @Test
    fun `inject falls back to head when runtime log missing`() {
        val out = AiBridge.inject("<html><head><script>var app=1;</script></head></html>")
        assertTrue(out.indexOf("id=\"mf-ai-bridge\"") < out.indexOf("var app=1;"))
    }

    @Test
    fun `bridge rejects when host is unavailable`() {
        val script = AiBridge.script()
        assertTrue(script.contains("此功能需在模块工坊中运行"))
        assertTrue(script.contains("aiCancel"))
    }
}
