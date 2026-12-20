package com.moduleforge.app.llm

/**
 * 判断模型返回的 HTML 是否是「完整产物」。
 *
 * 之前只校验长度（≥80 字符），所以服务端输出上限把 HTML 截断时，半截页面会被当成正常结果
 * 写进模块目录：用户看到的是白屏或只渲染了一半的界面，还会覆盖掉原来能用的版本。
 * 现在要求文档真的以 `</html>` 收尾、`<script>` / `<style>` 成对闭合，否则判为不完整，直接报错让用户重试。
 */
internal object HtmlCompleteness {

    private val TRAILING_COMMENT = Regex("<!--[\\s\\S]*?-->\\s*$")
    private val SCRIPT_OPEN = Regex("<script\\b", RegexOption.IGNORE_CASE)
    private val SCRIPT_CLOSE = Regex("</script\\s*>", RegexOption.IGNORE_CASE)
    private val STYLE_OPEN = Regex("<style\\b", RegexOption.IGNORE_CASE)
    private val STYLE_CLOSE = Regex("</style\\s*>", RegexOption.IGNORE_CASE)

    fun isComplete(html: String): Boolean {
        if (html.isBlank()) return false
        // 末尾允许跟注释（有的模型会补一行说明），但真正的结束标记必须是 </html>
        val tail = html.trimEnd().replace(TRAILING_COMMENT, "").trimEnd()
        if (!tail.endsWith("</html>", ignoreCase = true)) return false
        if (!balanced(tail, SCRIPT_OPEN, SCRIPT_CLOSE)) return false
        if (!balanced(tail, STYLE_OPEN, STYLE_CLOSE)) return false
        return true
    }

    /**
     * 标签配平：跳过每个已闭合块的内容后再找下一个开始标签。
     *
     * 不能直接数 `<script` 出现次数：模块在 JS 里拼 HTML（`'<script src=...><\/script>'`、
     * 模板字符串、代码高亮示例）时开始标记比结束标记多，合法产物会被误判成「不完整」。
     * 而 `<script>` 的正文按 HTML 语义就是纯文本（只有 `</script>` 才有意义），
     * 所以「找到开始标签 → 往后找第一个结束标签 → 跳过整块」与浏览器行为一致。
     */
    private fun balanced(html: String, open: Regex, close: Regex): Boolean {
        var from = 0
        while (true) {
            val start = open.find(html, from) ?: return true
            val end = close.find(html, start.range.last + 1) ?: return false
            from = end.range.last + 1
        }
    }
}

/**
 * 「JSON 修复」请求的输入裁剪。
 *
 * 修复请求本身也有长度上限，但按字符 `take(60000)` 会从任意位置切断：
 * 模型修复出来的一定是半截 HTML，除非再要求它补写内容（那就不是「只做格式转换」了）。
 * 这里改成在结构边界（`</script>` / `</div>` / 换行）处截断并留下明确标记，
 * 配合 [HtmlCompleteness] 拒绝不完整产物 —— 宁可让用户重试，也不把半截页面落库。
 */
internal object RepairInput {

    /**
     * 与系统提示词给模块定的体积预算（100KB）对齐。
     *
     * 原来这里是 60k：>60KB 的输出走修复分支时会被裁掉一段，最终以「HTML 不完整」失败，
     * 大模块的修复成功率被凭空压低。
     */
    const val MAX_CHARS = PreviousHtmlPolicy.LARGE_SOURCE_CHARS

    private val BOUNDARY = Regex(
        "</(?:script|style|div|section|article|body|html)\\s*>",
        RegexOption.IGNORE_CASE,
    )

    fun cut(raw: String): String {
        if (raw.length <= MAX_CHARS) return raw
        val window = raw.substring(0, MAX_CHARS)
        val boundaryEnd = BOUNDARY.findAll(window).lastOrNull()?.range?.last
        val cutAt = when {
            boundaryEnd != null -> boundaryEnd + 1
            else -> window.lastIndexOf('\n').takeIf { it > 0 } ?: MAX_CHARS
        }
        return window.substring(0, cutAt) +
            "\n<!-- 原始输出超过单次修复上限，后续内容已省略 -->\n"
    }
}
