package com.moduleforge.app.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Web Speech 兜底脚本的契约：模块按标准 API 调用时能落到宿主 TTS。 */
class TtsBridgeTest {

    @Test
    fun `polyfill exposes standard speech api backed by host tts`() {
        val script = TtsBridge.script()

        assertTrue(script.contains("window.speechSynthesis"))
        assertTrue(script.contains("SpeechSynthesisUtterance"))
        assertTrue(script.contains("getVoices"))
        assertTrue(script.contains("zh-CN"))
        assertTrue(script.contains(TtsBridge.JS_INTERFACE))
        assertTrue(script.contains("raw.speak"))
        assertTrue(script.contains("raw.cancel"))
        assertTrue(script.contains(TtsBridge.EVENT_FN))
        assertTrue(script.contains("'end'"))
        assertTrue(script.contains("onerror"))
    }

    @Test
    fun `polyfill does not override a browser that already supports speech`() {
        val script = TtsBridge.script()

        assertTrue(
            "已有 speechSynthesis 的环境必须直接返回",
            script.contains("if (window.speechSynthesis && window.SpeechSynthesisUtterance) { return; }"),
        )
    }

    @Test
    fun `polyfill injection is idempotent and placed in head`() {
        val page = "<html><head><meta charset=\"utf-8\"></head><body></body></html>"
        val once = TtsBridge.inject(page)
        val twice = TtsBridge.inject(once)

        assertTrue(once.contains("id=\"${TtsBridge.MARKER}\""))
        assertTrue(once.indexOf(TtsBridge.MARKER) < once.indexOf("<body>"))
        assertFalse("重复注入不应出现两个脚本", twice.split("id=\"${TtsBridge.MARKER}\"").size > 2)
    }
}
