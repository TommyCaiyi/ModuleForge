package com.moduleforge.app.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 改需求时旧源码的传递策略：常规尺寸整段原样发送，只有异常大时才截断，且必须给出可见提示。
 */
class PreviousHtmlPolicyTest {

    private fun html(length: Int, tail: String = "</body></html>"): String {
        val head = "<!DOCTYPE html><html><head><title>旧模块</title></head><body>"
        val filler = "x".repeat((length - head.length - tail.length).coerceAtLeast(0))
        return head + filler + tail
    }

    @Test
    fun `normal source is sent whole without any notice`() {
        val source = html(80_000)

        val prepared = PreviousHtmlPolicy.prepare(source)

        assertEquals(source, prepared.text)
        assertNull(prepared.notice)
    }

    @Test
    fun `large source is still sent whole and the notice says so`() {
        val marker = "<script>window.__mfTail = '尾部标记-7c1e';</script></body></html>"
        val source = html(120_000, tail = marker)

        val prepared = PreviousHtmlPolicy.prepare(source)

        // 不截断：整段原样进入提示词，末尾脚本标记必须还在
        assertEquals(source, prepared.text)
        assertTrue(prepared.text.contains("尾部标记-7c1e"))
        val notice = prepared.notice.orEmpty()
        assertTrue(notice.contains("完整发送"))
        assertTrue(notice.contains("120"))
    }

    @Test
    fun `oversized source keeps head and tail and reports what is dropped`() {
        val marker = "<script>window.__mfTail = '尾部标记-9f3a';</script></body></html>"
        val source = html(400_000, tail = marker)

        val prepared = PreviousHtmlPolicy.prepare(source)

        assertTrue(prepared.text.length < source.length)
        // 结构与脚本都要保住：开头和结尾都在
        assertTrue(prepared.text.startsWith("<!DOCTYPE html>"))
        assertTrue(prepared.text.contains("尾部标记-9f3a"))
        assertTrue(prepared.text.contains("中间省略"))
        val notice = prepared.notice.orEmpty()
        assertTrue(notice.contains("只发送了开头和结尾"))
        assertTrue(notice.contains("不会被保留"))
    }
}
