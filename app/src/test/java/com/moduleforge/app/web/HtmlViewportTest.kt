package com.moduleforge.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlViewportTest {

    @Test
    fun `inserts viewport meta after head when missing`() {
        val html = "<!DOCTYPE html><html><head><title>t</title></head><body>x</body></html>"
        val out = HtmlViewport.ensureMeta(html)
        assertTrue(out.contains("name=\"viewport\""))
        assertTrue(out.contains("width=device-width"))
        val headEnd = out.indexOf("<head>") + "<head>".length
        assertTrue(out.indexOf("name=\"viewport\"") > headEnd)
        assertTrue(out.indexOf("name=\"viewport\"") < out.indexOf("<title>"))
    }

    @Test
    fun `keeps existing viewport meta untouched`() {
        val html = "<html><head><meta name='viewport' content='width=device-width, initial-scale=1'></head></html>"
        assertEquals(html, HtmlViewport.ensureMeta(html))
    }

    @Test
    fun `prepends meta when document has no head`() {
        val out = HtmlViewport.ensureMeta("<div>hello</div>")
        assertTrue(out.startsWith("<meta name=\"viewport\""))
        assertFalse(out.contains("<head>"))
    }
}
