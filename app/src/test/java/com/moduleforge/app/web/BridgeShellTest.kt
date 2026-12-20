package com.moduleforge.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeShellTest {

    @Test
    fun `shell defines native before module scripts`() {
        val html = "<html><head><script>var app=1;</script></head><body></body></html>"
        val out = BridgeShell.inject(html)
        val shell = out.indexOf("id=\"mf-native-shell\"")
        val app = out.indexOf("var app=1;")
        assertTrue(shell >= 0)
        assertTrue(shell < app)
        assertTrue(out.contains("window.__mfNativeRaw"))
        assertTrue(out.contains("shell.ai = function"))
        assertTrue("剪贴板读写必须挂在外壳上", out.contains("shell.clipboard"))
        assertEquals(out, BridgeShell.inject(out))
    }

    @Test
    fun `injection order keeps ai implementation before shell`() {
        val html = "<html><head></head><body><script>var module=1;</script></body></html>"
        val out = BridgeShell.inject(AiBridge.inject(RuntimeLog.inject(html)))
        val shell = out.indexOf("id=\"mf-native-shell\"")
        val ai = out.indexOf("id=\"mf-ai-bridge\"")
        val log = out.indexOf("id=\"mf-runtime-log\"")
        val module = out.indexOf("var module=1;")
        assertTrue(shell in 0 until ai)
        assertTrue(ai < log)
        assertTrue(log < module)
    }
}
