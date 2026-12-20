package com.moduleforge.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebNetworkPolicyTest {

    @Test
    fun `local module resources go through asset loader`() {
        assertEquals(
            WebNetworkPolicy.ResourceAction.LOCAL,
            WebNetworkPolicy.resourceAction(WebNetworkPolicy.ASSET_HOST, "https"),
        )
    }

    @Test
    fun `external https subresources are allowed`() {
        assertEquals(
            WebNetworkPolicy.ResourceAction.ALLOW,
            WebNetworkPolicy.resourceAction("cdn.jsdelivr.net", "https"),
        )
        assertEquals(
            WebNetworkPolicy.ResourceAction.ALLOW,
            WebNetworkPolicy.resourceAction("unpkg.com", "https"),
        )
    }

    @Test
    fun `http and local file resources are blocked`() {
        assertEquals(
            WebNetworkPolicy.ResourceAction.BLOCK,
            WebNetworkPolicy.resourceAction("cdn.jsdelivr.net", "http"),
        )
        assertEquals(
            WebNetworkPolicy.ResourceAction.BLOCK,
            WebNetworkPolicy.resourceAction(null, "file"),
        )
        assertEquals(
            WebNetworkPolicy.ResourceAction.BLOCK,
            WebNetworkPolicy.resourceAction(null, "content"),
        )
    }

    @Test
    fun `inline schemes stay allowed`() {
        for (scheme in listOf("data", "blob", "about", "javascript")) {
            assertEquals(
                scheme,
                WebNetworkPolicy.ResourceAction.ALLOW,
                WebNetworkPolicy.resourceAction(null, scheme),
            )
        }
    }

    @Test
    fun `navigation only allows the local module page`() {
        assertTrue(WebNetworkPolicy.allowNavigation(WebNetworkPolicy.ASSET_HOST))
        assertFalse(WebNetworkPolicy.allowNavigation("example.com"))
        assertFalse(WebNetworkPolicy.allowNavigation("cdn.jsdelivr.net"))
        assertFalse(WebNetworkPolicy.allowNavigation(null))
    }
}
