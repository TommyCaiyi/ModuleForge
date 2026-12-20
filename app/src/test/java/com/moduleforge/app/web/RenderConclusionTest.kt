package com.moduleforge.app.web

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 结论行的判定顺序。
 *
 * 真机数据里最怕的就是「一堆数字都对，结论却写错」。这里把每类证据单独造出来，
 * 验证 [RenderEvidence.conclusion] 按「能直接解释空画面」的强弱给出唯一结论，
 * 证据不足时必须写「根因未确认」。
 */
class RenderConclusionTest {

    private fun pixels(noPicture: Boolean): PixelStats = PixelStats(
        width = 100,
        height = 200,
        sampled = 20000,
        dominantColor = 0xFFF2E6D8.toInt(),
        dominantRatio = if (noPicture) 1f else 0.4f,
        offRatio = if (noPicture) 0f else 0.6f,
        flatRatio = if (noPicture) 1f else 0.2f,
        transparentRatio = 0f,
        colorBuckets = if (noPicture) 1 else 6,
        tolerance = PixelScan.DEFAULT_TOLERANCE,
        uniformOffRatio = PixelScan.DEFAULT_UNIFORM_OFF_RATIO,
        flatThreshold = PixelScan.DEFAULT_FLAT_THRESHOLD,
        bandCount = if (noPicture) 1 else 5,
        bandSpread = if (noPicture) 0 else 40,
    )

    private fun loop(
        pageTotal: Int = 30,
        total: Int = 30,
        visible: String = "visible",
    ) = LoopSnapshot(
        rafFrames = 20,
        totalFrames = total,
        visibility = visible,
        hidden = visible != "visible",
        hasFocus = true,
        installed = true,
        rejections = 0,
        lastRejection = "",
        resources = "cdn three.min.js 1378ms 124696B",
        pageRequests = pageTotal,
        pageFrames = if (pageTotal > 0) 20 else 0,
        pageTotal = pageTotal,
    )

    private fun render(calls: Int, triangles: Int) = RenderCounts(
        calls = calls,
        perSecond = calls,
        triangles = triangles,
        drawCalls = if (calls > 0) 1 else 0,
        renderers = 1,
        lastAgoMs = if (calls > 0) 40 else -1,
    )

    private fun canvas(opaque: Int, colors: Int, dominant: Int) = CanvasPixels(
        size = "160x257",
        opaquePct = opaque,
        alphaZeroPct = 100 - opaque,
        colors = colors,
        dominantPct = dominant,
        error = "",
    )

    private fun style(htmlClient: Int): StyleSnapshot {
        fun el(name: String, h: Int) = ElStyle(
            name = name, height = "${h}px", clientH = h, offsetH = h, rect = "0,0 375x$h",
            position = "static", display = "block", opacity = "1", visibility = "visible",
            transform = "none", filter = "none", blend = "normal", pointer = "auto",
            zIndex = "auto", minHeight = "0px", overflow = "visible",
        )
        return StyleSnapshot(canvas = el("canvas", 709), app = el("#app", 709), body = el("body", 709), html = el("html", htmlClient))
    }

    private fun evidence(
        crashed: Boolean = false,
        hardware: Boolean = true,
        loop: LoopSnapshot? = null,
        render: RenderCounts? = null,
        pixels: CanvasPixels? = null,
        styles: StyleSnapshot? = null,
        mask: String = "",
        full: PixelStats? = pixels(true),
        canary: ScreenCapture.Canary? = null,
        hideReason: String = "",
    ) = RenderEvidence(
        strategy = RenderStrategy.NATIVE,
        decision = "无画面",
        passed = false,
        pureMode = false,
        consoleVerified = true,
        hardwareAccelerated = hardware,
        layerType = "无",
        crashed = crashed,
        webViewVersion = "WebView 151",
        canvasCss = "375x709",
        canvasBuffer = "375x709",
        canvasPlacement = "",
        glVendor = "",
        glRenderer = "",
        captureSource = "PixelCopy",
        captureSize = "375x709",
        viewport = "css 375x709 dpr 3.5",
        sizes = emptyList(),
        dom = null,
        full = full,
        center = null,
        error = "",
        history = emptyList(),
        note = "",
        console = emptyList(),
        mask = mask,
        loop = loop,
        render = render,
        canvasPixels = pixels,
        styles = styles,
        canary = canary,
        hideReason = hideReason,
    )

    @Test
    fun `invisible canary points at the compositor not the page`() {
        val text = evidence(
            canary = ScreenCapture.Canary(false, 0f, 0f, "62 x 62 @ 28,28", "红色 0.0%"),
            loop = loop(pageTotal = 40),
            render = render(13, 984),
            pixels = canvas(100, 41, 46),
            full = pixels(true),
        ).conclusion()
        assertTrue(text, text.contains("合成层"))
        assertTrue(text, text.contains("金丝雀"))
    }

    @Test
    fun `visible canary plus a hidden ancestor points at the page`() {
        val text = evidence(
            canary = ScreenCapture.Canary(true, 0.98f, 0.001f, "62 x 62 @ 28,28", "红色 98.0%"),
            hideReason = "#app opacity=0（透明度会乘到整棵子树上）",
            loop = loop(pageTotal = 40),
            render = render(13, 984),
            pixels = canvas(100, 41, 46),
            full = pixels(true),
        ).conclusion()
        assertTrue(text, text.contains("页面把内容藏了"))
        assertTrue(text, text.contains("opacity=0"))
    }

    @Test
    fun `page animation loop not started wins over everything else`() {
        val text = evidence(
            loop = loop(pageTotal = 0),
            render = render(0, -1),
            pixels = canvas(0, 0, 0),
        ).conclusion()
        assertTrue(text, text.contains("页面动画循环没启动"))
    }

    @Test
    fun `page frames running but render never called points at the page logic`() {
        val text = evidence(
            loop = loop(pageTotal = 40),
            render = render(0, -1),
            pixels = canvas(0, 0, 0),
        ).conclusion()
        assertTrue(text, text.contains("render 调用=0"))
    }

    @Test
    fun `render running with zero triangles means empty scene`() {
        val text = evidence(
            loop = loop(pageTotal = 40),
            render = render(30, 0),
            pixels = canvas(100, 2, 100),
        ).conclusion()
        assertTrue(text, text.contains("三角形=0"))
    }

    @Test
    fun `content inside canvas but flat on screen is a compositing problem`() {
        val text = evidence(
            loop = loop(pageTotal = 40),
            render = render(30, 1200),
            pixels = canvas(100, 6, 70),
            full = pixels(true),
        ).conclusion()
        assertTrue(text, text.contains("合成/可见性/遮挡"))
    }

    @Test
    fun `render running and canvas still flat points at GL output`() {
        val text = evidence(
            loop = loop(pageTotal = 40),
            render = render(30, 1200),
            pixels = canvas(100, 1, 100),
            full = pixels(true),
        ).conclusion()
        assertTrue(text, text.contains("GL 输出异常"))
    }

    @Test
    fun `collapsed html is reported as layout collapse`() {
        val text = evidence(
            loop = loop(pageTotal = 40),
            render = null,
            pixels = null,
            styles = style(htmlClient = 0),
            full = pixels(true),
        ).conclusion()
        assertTrue(text, text.contains("布局视口塌陷"))
    }

    @Test
    fun `overlay covering the canvas is named`() {
        val text = evidence(mask = "中心被 div#veil 覆盖（有遮罩层或叠层）", full = pixels(true)).conclusion()
        assertTrue(text, text.contains("覆盖"))
    }

    @Test
    fun `no evidence at all says only forensics`() {
        val text = evidence(
            loop = loop(pageTotal = 40),
            render = null,
            pixels = null,
            full = pixels(true),
        ).conclusion()
        assertTrue(text, text.contains("根因未确认"))
        assertTrue(text, text.contains("仅取证"))
    }

    @Test
    fun `no pixels at all also says only forensics`() {
        val text = evidence(full = null).conclusion()
        assertTrue(text, text.contains("仅取证"))
    }
}
