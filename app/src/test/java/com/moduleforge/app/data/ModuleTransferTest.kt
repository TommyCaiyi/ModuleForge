package com.moduleforge.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ModuleTransferTest {

    private val fullDoc = """
        <!DOCTYPE html>
        <html lang="zh-CN">
        <head><meta charset="utf-8"><title>番茄钟 | 专注</title></head>
        <body><h1>番茄钟</h1><script>console.log(1)</script></body>
        </html>
    """.trimIndent()

    @Test
    fun `file base name is sanitized`() {
        assertEquals("记账本", ModuleTransfer.fileBaseName("记账本"))
        assertEquals("a_b_c", ModuleTransfer.fileBaseName("a/b:c"))
        assertEquals("module", ModuleTransfer.fileBaseName("   "))
    }

    @Test
    fun `import uses title as name`() {
        val prepared = ModuleTransfer.prepareImport(fullDoc.toByteArray(), "unused.html")
        assertEquals("番茄钟 | 专注", prepared.name)
        assertTrue(prepared.html.contains("<h1>番茄钟</h1>"))
    }

    @Test
    fun `import falls back to file name without extension`() {
        val doc = "<html><head></head><body><p>no title</p></body></html>"
        val prepared = ModuleTransfer.prepareImport(doc.toByteArray(), "我的小工具.html")
        assertEquals("我的小工具", prepared.name)
    }

    @Test
    fun `import wraps fragment into full document`() {
        val prepared = ModuleTransfer.prepareImport("<button>点我</button>".toByteArray(), "frag.htm")
        assertTrue(prepared.html.contains("<!DOCTYPE html>"))
        assertTrue(prepared.html.contains("<title>frag</title>"))
        assertTrue(prepared.html.contains("<button>点我</button>"))
        assertEquals("frag", prepared.name)
    }

    @Test
    fun `import decodes gbk content`() {
        val html = "<html><head><title>中文标题</title></head><body>内容</body></html>"
        val bytes = html.toByteArray(charset("GB18030"))
        val prepared = ModuleTransfer.prepareImport(bytes, "gbk.html")
        assertEquals("中文标题", prepared.name)
        assertTrue(prepared.html.contains("内容"))
    }

    @Test
    fun `import rejects empty file`() {
        try {
            ModuleTransfer.prepareImport(ByteArray(0), "empty.html")
            fail("应当抛出 ImportException")
        } catch (e: ModuleTransfer.ImportException) {
            assertTrue(e.message.orEmpty().contains("空"))
        }
    }

    @Test
    fun `import rejects non html content`() {
        try {
            ModuleTransfer.prepareImport("just some plain text, not a page".toByteArray(), "note.txt")
            fail("应当抛出 ImportException")
        } catch (e: ModuleTransfer.ImportException) {
            assertTrue(e.message.orEmpty().contains("HTML"))
        }
    }

    @Test
    fun `import rejects oversize file`() {
        val big = ByteArray(ModuleTransfer.MAX_IMPORT_BYTES + 1) { 'a'.code.toByte() }
        try {
            ModuleTransfer.prepareImport(big, "big.html")
            fail("应当抛出 ImportException")
        } catch (e: ModuleTransfer.ImportException) {
            assertTrue(e.message.orEmpty().contains("过大"))
        }
    }

    @Test
    fun `unique name appends sequence`() {
        assertEquals("记账本", ModuleTransfer.uniqueName("记账本", emptySet()))
        assertEquals("记账本 (2)", ModuleTransfer.uniqueName("记账本", setOf("记账本")))
        assertEquals("记账本 (3)", ModuleTransfer.uniqueName("记账本", setOf("记账本", "记账本 (2)")))
    }

    @Test
    fun `html detection accepts common tags`() {
        assertTrue(ModuleTransfer.looksLikeHtml("<!DOCTYPE html><html></html>"))
        assertTrue(ModuleTransfer.looksLikeHtml("<div class='x'></div>"))
        assertTrue(ModuleTransfer.looksLikeHtml("<SCRIPT>1</SCRIPT>"))
        assertFalse(ModuleTransfer.looksLikeHtml("{\"a\":1}"))
        assertFalse(ModuleTransfer.looksLikeHtml("hello world"))
    }

    @Test
    fun `title extraction handles entities and tags`() {
        assertEquals("A & B", ModuleTransfer.titleFromHtml("<title> A &amp; B </title>"))
        assertEquals("标题", ModuleTransfer.titleFromHtml("<TITLE>\n  <b>标题</b>\n</TITLE>"))
        assertNotNull(ModuleTransfer.titleFromHtml("<title>x</title>"))
    }
}
