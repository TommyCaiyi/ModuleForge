package com.moduleforge.app.web

/**
 * 模块 HTML 的注入流水线（回退页用）。
 *
 * 模块能力本身统一由 [ModuleWebHost.inject] 提供，与默认运行链路完全一致；
 * 这里只在这一套能力之外追加诊断脚本：
 * 顺序：ModuleWebHost.inject（视口 + TTS/媒体/文件/AI/native 桥）→ GlWatch → RuntimeLog，
 * 最后由 RenderCompat 插到最前面（它必须早于模块自己的 three.js）。
 *
 * `pure = true` 时一个字节都不改：用于「纯模式对照」，判定画面异常到底是宿主注入造成的，
 * 还是页面/WebView 自身的问题。
 */
internal object HtmlPipeline {

    fun patched(html: String, strategy: RenderStrategy, pure: Boolean): String {
        if (pure) return html
        return RenderCompat.inject(
            RuntimeLog.inject(GlWatch.inject(ModuleWebHost.inject(html))),
            strategy,
        )
    }
}

/**
 * 所有注入脚本共用的插入位置：`<head>` 之后第一段（没有 `<head>` 就前置）。
 *
 * 各注入点原先各写了一份同样的正则与字符串拼接，这里统一，保证先后顺序只由调用顺序决定。
 */
internal object HtmlInject {

    private val HEAD = Regex("<head\\b[^>]*>", RegexOption.IGNORE_CASE)

    /** 插入 `<script id="marker">` 块；页面里已有同名标记时原样返回，保证注入幂等。 */
    fun script(html: String, marker: String, script: String): String {
        if (html.contains("id=\"$marker\"")) return html
        return afterHead(html, "<script id=\"$marker\">\n" + script + "\n</script>")
    }

    fun afterHead(html: String, block: String): String {
        val head = HEAD.find(html) ?: return block + "\n" + html
        val index = head.range.last + 1
        return html.substring(0, index) + "\n" + block + html.substring(index)
    }
}
