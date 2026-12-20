package com.moduleforge.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 保存队列：多个 pending 请求按顺序处理，超出上限时明确拒绝。
 *
 * 旧实现只有一个槽位，第二个请求会覆盖第一个且不回调 —— 用户丢掉一个文件却没有任何提示。
 */
class SaveQueueTest {

    private fun request(id: String) = SaveRequest(id, "$id.txt", "text/plain", "x".toByteArray())

    @Test
    fun `requests are served in order`() {
        val queue = SaveQueue()
        assertTrue(queue.add(request("a")))
        assertTrue(queue.add(request("b")))
        assertEquals(2, queue.pendingCount)

        assertEquals("a.txt", queue.take()?.fileName)
        assertEquals("b.txt", queue.take()?.fileName)
        assertNull(queue.take())
        assertEquals(0, queue.pendingCount)
    }

    @Test
    fun `queue rejects beyond limit instead of dropping silently`() {
        val queue = SaveQueue(limit = 2)
        assertTrue(queue.add(request("1")))
        assertTrue(queue.add(request("2")))
        assertFalse("超限必须返回 false，由调用方回传错误", queue.add(request("3")))
        assertEquals(2, queue.pendingCount)
    }

    @Test
    fun `clear drops everything`() {
        val queue = SaveQueue()
        queue.add(request("a"))
        queue.clear()
        assertNull(queue.take())
    }
}
