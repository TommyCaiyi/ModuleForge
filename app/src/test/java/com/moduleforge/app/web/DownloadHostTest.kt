package com.moduleforge.app.web

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class DownloadHostTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val moduleDir = File(context.cacheDir, "module-test").apply { mkdirs() }
    private val host = DownloadHost(context, moduleDir, "appassets.androidplatform.net")

    @Test
    fun `sanitize strips paths and illegal characters`() {
        assertEquals("photo.png", host.sanitizeName("../../etc/photo.png"))
        assertEquals("a_b_c.txt", host.sanitizeName("a:b*c.txt"))
        assertEquals("download.pdf", host.sanitizeName("   ", mime = "application/pdf"))
        assertEquals("download.pdf", host.sanitizeName("..", mime = "application/pdf"))
    }

    @Test
    fun `sanitize keeps extension and adds one from mime`() {
        val long = "x".repeat(200) + ".png"
        val name = host.sanitizeName(long, mime = "image/png")
        assertTrue(name.endsWith(".png"))
        assertTrue(name.length <= 100)
        assertEquals("report.csv", host.sanitizeName("report", mime = "text/csv"))
    }

    @Test
    fun `decodes base64 data url`() {
        val decoded = host.decodeDataUrl("data:text/plain;base64,5L2g5aW9")
        assertEquals("text/plain", decoded!!.first)
        assertEquals("你好", String(decoded.second))
    }

    @Test
    fun `decodes url encoded data url`() {
        val decoded = host.decodeDataUrl("data:text/plain,%E4%BD%A0%E5%A5%BD")
        assertEquals("你好", String(decoded!!.second))
    }

    @Test
    fun `invalid data url returns null`() {
        assertNull(host.decodeDataUrl("data:text/plain;base64,%%%"))
        assertNull(host.decodeDataUrl("https://example.com/a.txt"))
    }

    @Test
    fun `reads same origin asset from module dir`() {
        File(moduleDir, "doc.txt").writeText("hello")
        val resolved = host.resolveAsset("https://appassets.androidplatform.net/module/doc.txt")
        assertEquals("doc.txt", resolved!!.first)
        assertEquals("hello", String(resolved.second))
    }

    @Test
    fun `rejects traversal and external asset urls`() {
        assertNull(host.resolveAsset("https://appassets.androidplatform.net/module/../secret.txt"))
        assertNull(host.resolveAsset("https://example.com/module/doc.txt"))
    }

    @Test
    fun `external http is blocked but asset host is not`() {
        assertTrue(host.isExternalRemote("https://example.com/a.pdf"))
        assertFalse(host.isExternalRemote("https://appassets.androidplatform.net/module/a.pdf"))
        assertFalse(host.isExternalRemote("blob:https://appassets.androidplatform.net/x"))
    }

    @Test
    fun `parses filename from content disposition`() {
        assertEquals("报告.pdf", host.fileNameFromDisposition("attachment; filename*=UTF-8''%E6%8A%A5%E5%91%8A.pdf"))
        assertEquals("a.txt", host.fileNameFromDisposition("attachment; filename=\"a.txt\""))
        assertNull(host.fileNameFromDisposition(null))
    }

    @Test
    fun `save buffer assembles chunks and rejects bad base64`() {
        val buffer = SaveBuffer()
        buffer.start("1", "a.txt", "text/plain")
        assertNull(buffer.chunk("1", "YQ=="))
        assertNull(buffer.chunk("1", "YmM="))
        val request = buffer.end("1")!!
        assertEquals("a.txt", request.fileName)
        assertArrayEquals("abc".toByteArray(), request.bytes)
        assertNull(buffer.end("1"))

        buffer.start("2", "b.txt", "text/plain")
        assertEquals("文件数据无法解码", buffer.chunk("2", "!!!not-base64!!!"))
        assertNull(buffer.end("2"))
    }

    @Test
    fun `aborted save is dropped`() {
        val buffer = SaveBuffer()
        buffer.start("3", "c.txt", "text/plain")
        buffer.chunk("3", "YQ==")
        buffer.abort("3")
        assertNull(buffer.end("3"))
    }
}
