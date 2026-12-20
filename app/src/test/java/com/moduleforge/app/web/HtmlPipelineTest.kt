package com.moduleforge.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 注入流水线的契约：纯模式一个字节都不改；正常模式六个注入都在，且兼容层排最前。 */
class HtmlPipelineTest {

    private val page = "<html><head><meta charset=\"utf-8\"><script>var moduleCode=1;</script></head>" +
        "<body><div id=\"app\"></div></body></html>"

    @Test
    fun `pure mode returns html unchanged`() {
        for (strategy in RenderStrategy.values()) {
            assertEquals(page, HtmlPipeline.patched(page, strategy, pure = true))
        }
    }

    @Test
    fun `normal mode injects every layer and keeps compat first`() {
        val out = HtmlPipeline.patched(page, RenderStrategy.RENDERER_ARGS, pure = false)
        assertFalse(out == page)
        val compat = out.indexOf("id=\"mf-render-compat\"")
        val log = out.indexOf("id=\"mf-runtime-log\"")
        val watch = out.indexOf("id=\"mf-gl-watch\"")
        val shell = out.indexOf("id=\"mf-native-shell\"")
        val tts = out.indexOf("id=\"${TtsBridge.MARKER}\"")
        val media = out.indexOf("id=\"${MediaBridge.MARKER}\"")
        assertTrue("兼容层缺失", compat >= 0)
        assertTrue("运行日志注入缺失", log >= 0)
        assertTrue("GlWatch 注入缺失", watch >= 0)
        assertTrue("BridgeShell 注入缺失", shell >= 0)
        assertTrue("语音 TTS 注入缺失", tts >= 0)
        assertTrue("媒体桥注入缺失", media >= 0)
        assertTrue("兼容层必须排在模块脚本之前", compat < out.indexOf("moduleCode"))
        assertTrue("兼容层必须排在其他注入之前", compat < log && compat < watch && compat < shell)
        assertTrue("语音/媒体桥必须排在模块脚本之前", tts < out.indexOf("moduleCode") && media < out.indexOf("moduleCode"))
        // 纯模式不注入，正常模式才注入，两者差异就是对照实验的自变量
        assertFalse(HtmlPipeline.patched(page, RenderStrategy.RENDERER_ARGS, true).contains("mf-render-compat"))
        assertFalse(HtmlPipeline.patched(page, RenderStrategy.RENDERER_ARGS, true).contains(TtsBridge.MARKER))
        assertFalse(HtmlPipeline.patched(page, RenderStrategy.RENDERER_ARGS, true).contains(MediaBridge.MARKER))
    }

    @Test
    fun `strategy value is carried into the injected compat script`() {
        val out = HtmlPipeline.patched(page, RenderStrategy.WEBGL1, pure = false)
        assertTrue(out.contains("var S = 4;"))
        assertTrue(out.contains("no-webgl2"))
    }
}
