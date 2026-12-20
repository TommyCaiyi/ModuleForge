package com.moduleforge.app.llm

import android.net.Uri
import android.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ImagePreparerTest {

    private val context = RuntimeEnvironment.getApplication()

    private fun samplePng(): ByteArray = Base64.decode(ImagePreparer.TEST_PNG_BASE64, Base64.DEFAULT)

    @Test
    fun `prepares selected image into jpeg payload within limits`() {
        val file = File(context.cacheDir, "sample_${System.nanoTime()}.png")
        file.writeBytes(samplePng())

        val payload = ImagePreparer(context).prepare(Uri.fromFile(file))

        assertEquals("image/jpeg", payload.mime)
        assertTrue(Base64.decode(payload.base64, Base64.DEFAULT).isNotEmpty())
        assertTrue(payload.approxBytes <= ImageLimits.MAX_ENCODED_BYTES)
        assertTrue(payload.width <= ImageLimits.MAX_EDGE_PX)
        assertTrue(payload.height <= ImageLimits.MAX_EDGE_PX)
    }

    @Test
    fun `normalizes page provided data url`() {
        val url = "data:image/png;base64," + ImagePreparer.TEST_PNG_BASE64

        val payload = ImagePreparer(context).normalizeDataUrl(url)

        assertEquals("image/jpeg", payload.mime)
        assertTrue(payload.dataUrl.startsWith("data:image/jpeg;base64,"))
    }

    @Test
    fun `rejects non image data url`() {
        val error = runCatching {
            ImagePreparer(context).normalizeDataUrl("data:text/plain;base64,QUJD")
        }.exceptionOrNull()

        assertTrue(error is ImageInputException)
        assertTrue(error!!.message.orEmpty().contains("不支持"))
    }

    @Test
    fun `rejects oversized data url before decoding`() {
        val huge = "data:image/png;base64," + "A".repeat(ImageLimits.MAX_DATA_URL_CHARS + 10)

        val error = runCatching {
            ImagePreparer(context).normalizeDataUrl(huge)
        }.exceptionOrNull()

        assertTrue(error is ImageInputException)
        assertTrue(error!!.message.orEmpty().contains("过大"))
    }

    @Test
    fun `rejects unreadable uri`() {
        val error = runCatching {
            ImagePreparer(context).prepare(Uri.parse("content://com.moduleforge.missing/image"))
        }.exceptionOrNull()

        assertTrue("actual: $error", error is ImageInputException)
        assertTrue(error!!.message.orEmpty().contains("图片"))
    }
}
