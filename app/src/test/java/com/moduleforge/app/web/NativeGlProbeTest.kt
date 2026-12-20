package com.moduleforge.app.web

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeGlProbeTest {

    @Test
    fun `probe script is ES5 only`() {
        for (script in listOf(NativeGlProbeScript.SCRIPT, GlWatch.script())) {
            assertFalse(script.contains("=>"))
            assertFalse(script.contains("?."))
            assertFalse(script.contains("??"))
            assertFalse(script.contains("`"))
            assertFalse(Regex("\\blet\\s").containsMatchIn(script))
            assertFalse(Regex("\\bconst\\s").containsMatchIn(script))
        }
    }

    @Test
    fun `uniform canvas is parsed as failure`() {
        val json = JSONObject(
            """
            {"ok":true,"error":"","lost":0,"restored":0,"canvases":[
              {"w":430,"h":860,"bw":860,"bh":1720,"uniform":true,
               "sample":"242,230,216,255|242,230,216,255","glError":0,
               "vendor":"Google","renderer":"SwiftShader","lost":false}
            ]}
            """.trimIndent(),
        ).toString()
        val probe = NativeGlProbeScript.parse(JSONObject.quote(json))
        assertNotNull(probe)
        assertTrue(probe!!.uniformAll)
        assertTrue(probe.failure!!.contains("整块同色"))
    }

    @Test
    fun `probe asks for every dom field needed to explain a blank screen`() {
        val script = NativeGlProbeScript.SCRIPT
        listOf(
            "getElementById('app')",
            "getElementById('stage')",
            "scrollHeight",
            "innerText",
            "document.scripts",
            "document.readyState",
            "getBoundingClientRect",
            "window.THREE",
            "clientHeight",
        ).forEach { needle ->
            assertTrue("探针缺少 DOM 取证字段：$needle", script.contains(needle))
        }
    }

    @Test
    fun `dom snapshot is parsed for layout forensics`() {
        val json = JSONObject(
            """
            {"ok":true,"error":"","lost":0,"restored":0,"canvases":[
              {"w":375,"h":709,"bw":375,"bh":709,"uniform":true,
               "sample":"242,230,216,255","glError":0,
               "vendor":"Qualcomm","renderer":"Adreno (TM) 740","lost":false}
            ],
            "viewport":"css 375x709 dpr 3.5",
            "dom":{"ready":"complete","three":true,"scripts":6,"appH":709,
                   "appRect":"0,0 375x709","appChildren":4,"stageH":709,
                   "stageRect":"0,0 375x709","bodyScroll":709,"textLen":0}}
            """.trimIndent(),
        ).toString()
        val probe = NativeGlProbeScript.parse(JSONObject.quote(json))
        assertNotNull(probe)
        val dom = probe!!.dom
        assertNotNull("DOM 快照必须解析出来", dom)
        assertTrue(dom!!.three)
        assertTrue(dom.readyState == "complete")
        assertEquals(709, dom.appHeight)
        assertEquals(4, dom.appChildren)
        assertEquals("0,0 375x709", dom.stageRect)
        assertEquals(0, dom.textLength)
        assertTrue(dom.line().contains("#app=709px"))
        assertTrue(dom.line().contains("可见文本=0字"))
    }

    @Test
    fun `missing dom snapshot is tolerated`() {
        val json = JSONObject(
            """{"ok":true,"error":"","lost":0,"restored":0,"canvases":[]}""",
        ).toString()
        val probe = NativeGlProbeScript.parse(JSONObject.quote(json))
        assertNotNull(probe)
        assertEquals(null, probe!!.dom)
    }

    @Test
    fun `context lost is reported`() {
        val json = JSONObject(
            """
            {"ok":true,"error":"","lost":2,"restored":1,"canvases":[
              {"w":430,"h":860,"bw":860,"bh":1720,"uniform":false,
               "sample":"","glError":0,"vendor":"","renderer":"","lost":true}
            ]}
            """.trimIndent(),
        ).toString()
        val probe = NativeGlProbeScript.parse(JSONObject.quote(json))
        assertNotNull(probe)
        assertTrue(probe!!.failure!!.contains("上下文丢失 2 次"))
    }
}
