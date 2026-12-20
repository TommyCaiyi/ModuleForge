package com.moduleforge.app.web

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.webkit.WebChromeClient
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FileChooserHostTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val host = FileChooserHost(context)

    private class Params(
        private val mode: Int,
        private val accepts: Array<String>,
        private val capture: Boolean,
    ) : WebChromeClient.FileChooserParams() {
        override fun getMode(): Int = mode
        override fun getAcceptTypes(): Array<String> = accepts
        override fun isCaptureEnabled(): Boolean = capture
        override fun getTitle(): String? = ""
        override fun getFilenameHint(): String? = ""
        override fun createIntent(): Intent = Intent(Intent.ACTION_GET_CONTENT)
    }

    @Test
    fun `multiple image picker builds open document intent`() {
        val request = host.build(
            Params(WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE, arrayOf("image/*"), capture = false)
        )
        assertEquals(Intent.ACTION_GET_CONTENT, request.intent.action)
        assertTrue(request.intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertEquals("image/*", request.intent.type)
        assertNull(request.cameraUri)
    }

    @Test
    fun `cancel returns null so the page stops waiting`() {
        assertNull(host.resultUris(Activity.RESULT_CANCELED, null, null))
    }

    @Test
    fun `multiple selection returns every uri`() {
        val first = Uri.parse("content://media/1")
        val second = Uri.parse("content://media/2")
        val clip = ClipData.newRawUri("first", first).apply { addItem(ClipData.Item(second)) }
        val data = Intent().apply { clipData = clip }

        val uris = host.resultUris(Activity.RESULT_OK, data, null)

        assertNotNull(uris)
        assertEquals(2, uris!!.size)
        assertEquals(first, uris[0])
        assertEquals(second, uris[1])
    }

    @Test
    fun `capture uses camera intent with file provider uri`() {
        val request = host.build(
            Params(WebChromeClient.FileChooserParams.MODE_OPEN, arrayOf("image/*"), capture = true)
        )
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, request.intent.action)
        val uri = request.cameraUri
        assertNotNull(uri)
        assertEquals(host.authority, uri!!.authority)
        val output = request.intent.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java)
        assertEquals(uri, output)
        assertTrue(uri.path!!.contains("/camera/"))
    }

    @Test
    fun `camera result falls back to output uri when data is empty`() {
        val uri = Uri.parse("content://${context.packageName}.fileprovider/camera/x.jpg")
        val uris = host.resultUris(Activity.RESULT_OK, null, uri)
        assertEquals(1, uris!!.size)
        assertEquals(uri, uris[0])
    }
}
