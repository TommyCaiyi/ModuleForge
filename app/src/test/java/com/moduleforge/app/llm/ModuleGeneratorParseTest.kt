package com.moduleforge.app.llm

import com.moduleforge.app.data.ModuleEmoji
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test


class ModuleGeneratorParseTest {

    private val generator = ModuleGenerator()

    private val sampleHtml = """
        <!DOCTYPE html>
        <html lang="zh-CN">
        <head><meta charset="utf-8"><title>番茄钟</title>
        <style>body{font-family:sans-serif}</style>
        </head>
        <body><div id="app"><button onclick="start()">开始</button></div>
        <script>function start(){ document.getElementById('app').innerText = '专注中'; }</script>
        </body>
        </html>
    """.trimIndent()

    @Test
    fun `parses plain json`() {
        val content = """
            {"name":"番茄钟","description":"25 分钟专注计时","html":${escape(sampleHtml)}}
        """.trimIndent()
        val result = generator.parse(content)
        assertEquals("番茄钟", result.name)
        assertEquals("25 分钟专注计时", result.description)
        assertTrue(result.html.contains("</html>"))
        assertTrue(result.html.startsWith("<!DOCTYPE html>"))
    }

    @Test
    fun `tolerates markdown fence and surrounding prose`() {
        val content = """
            好的，下面是我为你生成的模块：
            ```json
            {"name":"记账本","description":"记录每日收支","html":${escape(sampleHtml)}}
            ```
            如果还需要调整请告诉我。
        """.trimIndent()
        val result = generator.parse(content)
        assertEquals("记账本", result.name)
        assertTrue(result.html.contains("专注中"))
    }

    @Test
    fun `tolerates trailing comma`() {
        val content = """
            {"name":"待办","description":"清单",
             "html":${escape(sampleHtml)},}
        """.trimIndent()
        val result = generator.parse(content)
        assertEquals("待办", result.name)
    }

    @Test
    fun `accepts alternate html keys`() {
        val content = """
            {"moduleName":"单位换算","desc":"长度与重量换算","indexHtml":${escape(sampleHtml)}}
        """.trimIndent()
        val result = generator.parse(content)
        assertEquals("单位换算", result.name)
        assertEquals("长度与重量换算", result.description)
    }

    @Test
    fun `wraps html fragment into full document`() {
        val content = """
            {"name":"碎片","description":"只有片段","html":"<h1>你好</h1><script>console.log('ok')</script>"}
        """.trimIndent()
        val result = generator.parse(content)
        assertTrue(result.html.contains("<!DOCTYPE html>"))
        assertTrue(result.html.contains("<h1>你好</h1>"))
    }

    @Test
    fun `throws readable error when html missing`() {
        try {
            generator.parse("""{"name":"空模块","description":"没有源码"}""")
            fail("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            assertTrue(e.message.orEmpty().contains("html"))
        }
    }

    @Test
    fun `throws readable error when no json at all`() {
        try {
            generator.parse("抱歉，我无法完成这个请求。")
            fail("应当抛出 GenerationException")
        } catch (e: GenerationException) {
            assertTrue(e.message.orEmpty().contains("JSON"))
        }
    }

    @Test
    fun `extract json handles braces inside strings`() {
        val text = """前缀 {"html":"<script>if(a){b()}</script>","name":"x"} 后缀"""
        val json = generator.extractJsonObject(text)
        assertEquals("""{"html":"<script>if(a){b()}</script>","name":"x"}""", json)
    }

    @Test
    fun `extract json returns null when unbalanced`() {
        assertEquals(null, generator.extractJsonObject("""{"name":"x"}""".dropLast(1)))
    }

    private fun escape(raw: String): String {
        val sb = StringBuilder(raw.length + 8)
        sb.append('"')
        for (c in raw) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    @Test
    fun `parse keeps usesAI flag from model output`() {
        val html = "<!DOCTYPE html><html><body>" + "x".repeat(120) + "</body></html>"
        val json = JSONObject()
            .put("name", "翻译助手")
            .put("description", "把输入翻译成英文")
            .put("html", html)
            .put("usesAI", true)
            .toString()
        val module = ModuleGenerator().parse(json)
        assertTrue(module.usesAI)
    }

    @Test
    fun `parse infers usesAI from html when flag missing`() {
        val html = "<!DOCTYPE html><html><body><script>window.native.ai({prompt:'hi'})</script>" + "x".repeat(80) + "</body></html>"
        val json = JSONObject().put("name", "问答").put("description", "").put("html", html).toString()
        assertTrue(ModuleGenerator().parse(json).usesAI)
    }

    @Test
    fun `parses emoji and falls back for invalid ones`() {
        fun json(emoji: String?): String {
            val obj = JSONObject()
                .put("name", "相册")
                .put("description", "整理照片")
                .put("html", sampleHtml)
                .put("usesAI", false)
            if (emoji != null) obj.put("emoji", emoji)
            return obj.toString()
        }
        assertEquals("🖼️", generator.parse(json("🖼️")).emoji)
        assertEquals(ModuleEmoji.DEFAULT, generator.parse(json(null)).emoji)
        assertEquals(ModuleEmoji.DEFAULT, generator.parse(json("相册")).emoji)
        assertEquals(ModuleEmoji.DEFAULT, generator.parse(json("📷📷")).emoji)
        assertEquals(ModuleEmoji.DEFAULT, generator.parse(json("")).emoji)
    }
}
