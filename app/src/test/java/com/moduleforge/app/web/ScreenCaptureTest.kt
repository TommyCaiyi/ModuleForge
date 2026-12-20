package com.moduleforge.app.web

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Bitmap 一侧的取证单测：判定算法作用在真实 Bitmap 上时结论一致，
 * 并且「取不到画面」时返回失败而不是伪造一份统计。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenCaptureTest {

    @Test
    fun `solid bitmap is judged as no picture`() {
        val bitmap = Bitmap.createBitmap(200, 400, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(0xFFF2E6D8.toInt())
        val stats = ScreenCapture.stats(bitmap)
        assertTrue(stats.uniform)
        assertTrue(stats.noPicture)
        assertEquals("#F2E6D8", stats.hex())
    }

    @Test
    fun `center region sees the rendered content`() {
        val bitmap = Bitmap.createBitmap(200, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFFF2E6D8.toInt())
        val paint = Paint().apply { color = 0xFF224466.toInt() }
        canvas.drawRect(70f, 140f, 130f, 260f, paint)
        assertFalse(ScreenCapture.centerStats(bitmap).noPicture)
        assertFalse("整帧里已经有可见内容，不该靠整帧判定", ScreenCapture.stats(bitmap).noPicture)
    }

    @Test
    fun `capture without layout reports failure instead of fake stats`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val webView = WebView(app)
        var shot: ScreenCapture.Shot? = null
        ScreenCapture.capture(webView) { shot = it }
        assertNotNull(shot)
        assertNull("0 尺寸的 WebView 不能产出截图", shot!!.bitmap)
        assertEquals("none", shot!!.source)
        assertTrue(shot!!.error.contains("尺寸"))
    }

    @Test
    fun `measure keeps stats thumbnail and thumbnail stats on the same bitmap`() {
        val bitmap = Bitmap.createBitmap(240, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFFF2E6D8.toInt())
        val gray = Paint().apply { color = 0xFFECEFF5.toInt() }
        canvas.drawRect(0f, 0f, 80f, 480f, gray)
        canvas.drawRect(160f, 0f, 240f, 480f, gray)

        val measured = ScreenCapture.measure(ScreenCapture.Shot(bitmap, "unit", "", "240x480"))
        assertNotNull(measured)
        measured!!
        assertSame("统计必须直接来自这张位图", bitmap, measured.bitmap)
        assertEquals("240x480", measured.sizeText)
        assertFalse("灰-米-灰有内容", measured.full.noPicture)
        assertTrue(measured.full.bandCount >= 3)
        assertNotNull(measured.thumbnail)
        assertFalse("缩略图同一区域缩小后仍应判有内容", measured.thumbStats!!.noPicture)
        assertTrue("缩略图与全帧结论必须一致：${measured.consistencyText}", measured.consistent)
    }

    @Test
    fun `thumbnail caps the long side and keeps aspect ratio`() {
        val bitmap = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(0xFFF2E6D8.toInt())
        val thumb = ScreenCapture.thumbnail(bitmap, 240)
        assertNotNull(thumb)
        assertEquals(240, thumb!!.height)
        assertEquals(120, thumb.width)
    }

    @Test
    fun `software layer draw is available as a second opinion`() {
        val activity = org.robolectric.Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val root = FrameLayout(activity)
        val target = View(activity).apply {
            setBackgroundColor(0xFFF2E6D8.toInt())
            tag = "capture-target"
        }
        root.addView(target, FrameLayout.LayoutParams(200, 300))
        activity.setContentView(root)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, 200, 300)

        var shot: ScreenCapture.Shot? = null
        ScreenCapture.captureDraw(target) { shot = it }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertNotNull(shot)
        println("software draw: source=${shot!!.source} error=${shot!!.error} rect=${shot!!.rect}")
        assertEquals("draw(软件层)", shot!!.source)
        assertEquals(200, shot!!.bitmap?.width)
        assertEquals(300, shot!!.bitmap?.height)
        assertEquals("draw 之后必须把渲染层复原", View.LAYER_TYPE_NONE, target.layerType)
    }
}
