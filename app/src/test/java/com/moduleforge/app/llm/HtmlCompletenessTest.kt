package com.moduleforge.app.llm

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test


/**
 * 半截 HTML 不许落库：
 * 1. 完整性判定要能识别「缺少 </html>」与「脚本标签没闭合」；
 * 2. 修复请求的输入按结构边界裁剪，而不是从中间切断；
 * 3. 解析层遇到不完整 HTML 直接失败，而不是当成成功结果。
 */
class HtmlCompletenessTest {

    private val generator = ModuleGenerator()

    private fun doc(fill: Int = 120): String =
        "<!DOCTYPE html><html><head><title>t</title></head><body>" +
            "x".repeat(fill) + "<script>var a=1;</script></body></html>"

    @Test
    fun `complete document passes`() {
        assertTrue(HtmlCompleteness.isComplete(doc()))
        // 末尾跟一行注释也算完整
        assertTrue(HtmlCompleteness.isComplete(doc() + "\n<!-- generated -->\n"))
    }

    @Test
    fun `truncated document fails`() {
        val full = doc()
        assertFalse(HtmlCompleteness.isComplete(full.substring(0, full.length - 20)))
        assertFalse("缺 </html>", HtmlCompleteness.isComplete("<html><body>abc</body>"))
        assertFalse("脚本未闭合", HtmlCompleteness.isComplete("<html><body><script>var a=1;</body></html>"))
    }

    /**
     * 回归：模块在 JS 字符串里拼 HTML（`'<script src=...><\/script>'`、模板字符串、示例代码）时，
     * 开始标记比结束标记多。按出现次数比对会把合法产物判成「不完整」，用户反复重试也一直失败。
     */
    @Test
    fun `script tags inside js strings do not count as unclosed`() {
        val html = """
            <!DOCTYPE html><html><head><title>模板</title></head><body>
            <div id="preview"></div>
            <script>
              var snippet = '<script src="a.js"><\/script>';
              var tpl = `<script>console.log(1)<\/script>`;
              var raw = '<div class="x">' + tpl + '</div>';
              document.getElementById('preview').textContent = snippet + raw;
            </script>
            </body></html>
        """.trimIndent()

        assertTrue("JS 字符串里的 <script 不应被当成未闭合标签", HtmlCompleteness.isComplete(html))
    }

    @Test
    fun `style blocks with content are balanced correctly`() {
        val html = "<html><head><style>.a{content:'<style>'}</style></head><body>x</body></html>"
        assertTrue(HtmlCompleteness.isComplete(html))
        assertFalse(
            "样式块真的没闭合时必须判不完整",
            HtmlCompleteness.isComplete("<html><head><style>.a{color:red}</head><body>x</body></html>"),
        )
    }

    @Test
    fun `repair input budget matches the prompt limit`() {
        // 提示词允许模块做到 100KB：修复输入不能比它小，否则大模块修复必失败
        assertEquals(PreviousHtmlPolicy.LARGE_SOURCE_CHARS, RepairInput.MAX_CHARS)
        assertEquals(100_000, RepairInput.MAX_CHARS)
        val prefix = "<html><body>"
        val suffix = "</body></html>"
        val justUnder = prefix + "q".repeat(RepairInput.MAX_CHARS - prefix.length - suffix.length - 10) + suffix
        assertEquals("未超上限时原样返回", justUnder, RepairInput.cut(justUnder))
    }

    @Test
    fun `repair input cuts at structure boundary`() {
        val long = "<html><body>" + ("<div>" + "y".repeat(200) + "</div>").repeat(500) + "</body></html>"
        assertTrue(long.length > RepairInput.MAX_CHARS)

        val cut = RepairInput.cut(long)

        assertTrue("裁剪后必须带省略标记", cut.contains("后续内容已省略"))
        assertTrue("裁剪点必须落在完整标签之后", cut.endsWith("</div>\n<!-- 原始输出超过单次修复上限，后续内容已省略 -->\n"))
        val body = cut.substringBefore("\n<!--")
        assertTrue("不能在标签中间切断", body.trimEnd().endsWith("</div>"))
        assertTrue(cut.length <= RepairInput.MAX_CHARS + 200)
    }

    @Test
    fun `short input is not touched`() {
        val text = "<html><body>" + "z".repeat(500) + "</body></html>"
        assertEquals(text, RepairInput.cut(text))
    }

    @Test
    fun `parse rejects half html instead of accepting it`() {
        val half = "<!DOCTYPE html><html><body>" + "x".repeat(200)
        val json = JSONObject()
            .put("name", "半截")
            .put("description", "")
            .put("html", half)
            .toString()

        when (val outcome = generator.parseOutcome(json)) {
            is ModuleGenerator.ParseOutcome.Ok -> throw AssertionError("不完整 HTML 不应解析成功")
            is ModuleGenerator.ParseOutcome.Fail ->
                assertTrue("失败原因要说明不完整：${outcome.reason}", outcome.reason.contains("不完整"))
        }
    }

    @Test
    fun `parse still accepts complete html`() {
        val json = JSONObject()
            .put("name", "完整")
            .put("description", "")
            .put("html", doc())
            .toString()

        val outcome = generator.parseOutcome(json)
        assertTrue(outcome is ModuleGenerator.ParseOutcome.Ok)
    }
}
