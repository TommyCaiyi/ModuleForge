package com.moduleforge.app.web

/**
 * 页面视口 meta 兜底。
 *
 * 模块的 HTML 正常情况下由提示词要求带上 `<meta name="viewport">`，但导入的旧文件、手改过
 * 的源码可能缺失。缺了它，WebView 会退回约 980px 的宽视口并把整页缩小（实测 411dp 屏上
 * 缩放约 0.42），页面元素和字号都会明显偏小。这里在**页面加载前**把 meta 补进去，
 * 避免首帧用错视口后再重排。
 */
internal object HtmlViewport {

    const val VIEWPORT_META =
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, viewport-fit=cover\">"

    private val viewportRegex = Regex(
        "<meta\\b[^>]*name\\s*=\\s*[\"']viewport[\"'][^>]*>",
        RegexOption.IGNORE_CASE,
    )

    fun ensureMeta(html: String): String {
        if (viewportRegex.containsMatchIn(html)) return html
        return HtmlInject.afterHead(html, VIEWPORT_META)
    }
}
