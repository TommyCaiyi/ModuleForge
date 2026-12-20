package com.moduleforge.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 兼容前导脚本的注入契约：
 * 1. 默认策略（NATIVE）一个字节都不改页面；
 * 2. 需要兼容时必须排在模块脚本之前；
 * 3. 脚本是 ES5（部分系统 WebView 不支持 ES6+）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RenderCompatTest {

    private val page = "<html><head><script>var a=1;</script></head><body></body></html>"

    @Test
    fun `native strategy leaves html untouched`() {
        assertEquals(page, RenderCompat.inject(page, RenderStrategy.NATIVE))
        assertTrue(RenderCompat.script(RenderStrategy.NATIVE).isNotEmpty())
    }

    @Test
    fun `compat script is injected before module scripts`() {
        val out = RenderCompat.inject(page, RenderStrategy.RENDERER_ARGS)
        val compat = out.indexOf("id=\"mf-render-compat\"")
        val module = out.indexOf("var a=1;")
        assertTrue(compat >= 0)
        assertTrue(module > compat)
        // 幂等
        assertEquals(out, RenderCompat.inject(out, RenderStrategy.SMALL_BUFFER))
    }

    @Test
    fun `compat script is es5 only`() {
        for (strategy in RenderStrategy.values()) {
            val script = RenderCompat.script(strategy)
            assertFalse(script.contains("=>"))
            assertFalse(script.contains("?."))
            assertFalse(script.contains("??"))
            assertFalse(script.contains("`"))
            assertFalse(Regex("\\blet\\s").containsMatchIn(script))
            assertFalse(Regex("\\bconst\\s").containsMatchIn(script))
        }
    }

    @Test
    fun `strategy one only touches renderer arguments`() {
        val script = RenderCompat.script(RenderStrategy.RENDERER_ARGS)
        assertTrue(script.contains("var S = 1;"))
        assertTrue(script.contains("antialias"))
        assertTrue(script.contains("preserveDrawingBuffer"))
        assertTrue(script.contains("setPixelRatio"))
        assertTrue(script.contains("__mfWrapped"))
    }

    @Test
    fun `strategy two disables tone mapping and shadow`() {
        val script = RenderCompat.script(RenderStrategy.TONE_MAPPING)
        assertTrue(script.contains("var S = 2;"))
        assertTrue(script.contains("toneMapping = 0"))
        assertTrue(script.contains("shadowMap"))
        assertTrue(script.contains("outputEncoding"))
    }

    @Test
    fun `strategy three caps the drawing buffer and drops alpha`() {
        val script = RenderCompat.script(RenderStrategy.SMALL_BUFFER)
        assertTrue(script.contains("var S = 3;"))
        assertTrue(script.contains("1024"))
        assertTrue(script.contains("alpha = false"))
    }

    @Test
    fun `strategy four falls back to webgl1`() {
        val script = RenderCompat.script(RenderStrategy.WEBGL1)
        assertTrue(script.contains("var S = 4;"))
        assertTrue(script.contains("no-webgl2"))
        assertTrue(script.contains("'webgl2'"))
    }

    @Test
    fun `store remembers strategy per module`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = RenderCompatStore(context)
        store.remember("mod-a", RenderStrategy.SMALL_BUFFER)
        assertEquals(RenderStrategy.SMALL_BUFFER, store.strategyOf("mod-a"))
        assertEquals(RenderStrategy.NATIVE, store.strategyOf("mod-b"))
        store.forget("mod-a")
        assertEquals(RenderStrategy.NATIVE, store.strategyOf("mod-a"))
    }
}
