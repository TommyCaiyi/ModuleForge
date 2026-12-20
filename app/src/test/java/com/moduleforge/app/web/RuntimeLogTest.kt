package com.moduleforge.app.web

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeLogTest {

    @Test
    fun `inject puts collector before module scripts`() {
        val html = "<html><head><script>var a=1;</script></head><body></body></html>"
        val out = RuntimeLog.inject(html)
        val logIndex = out.indexOf("id=\"mf-runtime-log\"")
        val moduleIndex = out.indexOf("var a=1;")
        assertTrue(logIndex >= 0)
        assertTrue(moduleIndex > logIndex)
        assertTrue(out.contains("unhandledrejection"))
        assertTrue(out.contains("__mfLogs"))
        // 环境自证：WebView 版本、ES 模块与 WebGL 能力、模块脚本缺失提示
        assertTrue(out.contains("运行环境：Chrome/"))
        assertTrue(out.contains("noModule"))
        assertTrue(out.contains("WebGL2"))
        assertTrue(out.contains("不支持 ES 模块"))
        // 幂等
        assertEquals(out, RuntimeLog.inject(out))
    }

    @Test
    fun `inject works without head tag`() {
        val out = RuntimeLog.inject("<div>x</div>")
        assertTrue(out.startsWith("<script id=\"mf-runtime-log\">"))
    }

    @Test
    fun `parse sorts newest first and keeps fields`() {
        val raw = org.json.JSONArray()
            .put(JSONObject().put("t", 1000L).put("l", 1).put("m", "warn one").put("s", "a.js").put("n", 3))
            .put(JSONObject().put("t", 2000L).put("l", 2).put("m", "error two").put("s", "").put("n", 0))
            .toString()
        val quoted = JSONObject.quote(raw)

        val entries = RuntimeLog.parse(quoted)
        assertEquals(2, entries.size)
        assertEquals("error two", entries[0].message)
        assertEquals(2, entries[0].level)
        assertEquals("warn one", entries[1].message)
        assertEquals(3, entries[1].line)
        assertEquals("a.js", entries[1].source)
    }

    @Test
    fun `parse handles empty payload`() {
        assertTrue(RuntimeLog.parse(null).isEmpty())
        assertTrue(RuntimeLog.parse("null").isEmpty())
        assertTrue(RuntimeLog.parse(JSONObject.quote("[]")).isEmpty())
    }

    @Test
    fun `countErrors reads error counter`() {
        val quoted = JSONObject.quote("{\"e\":3}")
        assertEquals(3, RuntimeLog.countErrors(quoted))
        assertEquals(0, RuntimeLog.countErrors(null))
    }
}
