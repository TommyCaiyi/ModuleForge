package com.moduleforge.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import com.moduleforge.app.web.ScreenCapture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * 1.2.18 的核心回归：**缩略图自己会伪造出「三条竖带」**。
 *
 * 真机反馈是「两张缩略图都是灰-米-灰三条竖带，卡片却写主色 100% / 异色 0%」。
 * 位图确实是整块米色（[ScreenCapture.measure] 的统计没错），
 * 灰色来自旧布局里 ImageView 自己的背景：`MATCH_PARENT` 宽 + `FIT_CENTER`，
 * 竖图（375x709）被塞进横向格子，两侧各留一条 `#ECEFF5`。
 *
 * 这个单测把两件事都钉死：
 * 1. 旧布局渲染出来确实会有两条灰带（所以用户看到的不是页面内容）；
 * 2. 新布局（按位图原比例、透明底）渲染出来一条灰带都没有。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewBandingTest {

    private val beige = 0xFFF2E6D8.toInt()
    private val letterboxGray = 0xFFECEFF5.toInt()

    @Test
    fun `letterboxed thumbnail fabricates vertical bands while aspect true one does not`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val cellW = 340
        val cellH = 240
        val frame = Bitmap.createBitmap(375, 709, Bitmap.Config.ARGB_8888).apply { eraseColor(beige) }
        val measured = ScreenCapture.measure(ScreenCapture.Shot(frame, "unit", "", "375x709"))!!
        assertTrue("这张位图确实是整块米色", measured.full.uniform)
        assertEquals("整块米色 = 1 条带子（没有竖带结构）", 1, measured.full.bandCount)
        assertFalse("整块米色不该报「有竖带」", measured.full.banded)

        val old = renderOldStyle(activity, frame, cellW, cellH)
        val fresh = renderNewStyle(activity, frame, cellW, cellH)

        val oldGray = ratioNear(old, letterboxGray)
        val freshGray = ratioNear(fresh, letterboxGray)
        val oldBands = grayColumns(old, letterboxGray)
        println("old: 灰底占比=${"%.1f".format(oldGray * 100)}% 灰带列数=$oldBands")
        println("new: 灰底占比=${"%.1f".format(freshGray * 100)}% 灰带列数=${grayColumns(fresh, letterboxGray)}")

        assertTrue("旧布局必须能复现用户看到的灰带（实际 ${oldGray * 100}%）", oldGray > 0.25f)
        assertEquals("旧布局的灰带正好是左右两条", 2, oldBands)
        assertTrue("新布局不能有灰底留白（实际 ${freshGray * 100}%）", freshGray < 0.01f)
        assertEquals("新布局不产生任何灰带", 0, grayColumns(fresh, letterboxGray))

        saveComparison(old, fresh)
    }

    /** 1.2.17 的写法：格子里 `MATCH_PARENT` 宽 + 灰底 + FIT_CENTER。 */
    private fun renderOldStyle(
        activity: ComponentActivity,
        frame: Bitmap,
        width: Int,
        height: Int,
    ): Bitmap {
        val image = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(letterboxGray)
            setImageBitmap(frame)
        }
        return renderAround(activity, image, width, height, imageLayout = { LinearLayout.LayoutParams(width, height) })
    }

    /** 1.2.18 的写法：透明底 + 按位图原比例（WRAP_CONTENT + adjustViewBounds）。 */
    private fun renderNewStyle(
        activity: ComponentActivity,
        frame: Bitmap,
        width: Int,
        height: Int,
    ): Bitmap {
        val image = ImageView(activity).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(1, Color.rgb(0x9A, 0xA6, 0xB8))
            }
            setImageBitmap(frame)
        }
        return renderAround(
            activity,
            image,
            width,
            height,
            imageLayout = {
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    height,
                )
            },
        )
    }

    private fun renderAround(
        activity: ComponentActivity,
        image: ImageView,
        width: Int,
        height: Int,
        imageLayout: () -> LinearLayout.LayoutParams,
    ): Bitmap {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        row.addView(image, imageLayout())
        val root = FrameLayout(activity).apply { addView(row) }
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(out))
        println(
            "imageView=${image.width}x${image.height} 位图=" +
                "${image.drawable.intrinsicWidth}x${image.drawable.intrinsicHeight}",
        )
        return out
    }

    private fun ratioNear(bitmap: Bitmap, color: Int): Float {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var hit = 0
        for (p in pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (Math.abs(r - ((color shr 16) and 0xFF)) <= 4 &&
                Math.abs(g - ((color shr 8) and 0xFF)) <= 4 &&
                Math.abs(b - (color and 0xFF)) <= 4
            ) {
                hit++
            }
        }
        return hit.toFloat() / pixels.size
    }

    /** 数「连续出现灰底的列数段」：整块米色画面里的灰柱应该只来自留白。 */
    private fun grayColumns(bitmap: Bitmap, color: Int): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var segments = 0
        var inside = false
        for (x in 0 until bitmap.width) {
            var grayCount = 0
            for (y in 0 until bitmap.height) {
                val p = pixels[y * bitmap.width + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (Math.abs(r - ((color shr 16) and 0xFF)) <= 4 &&
                    Math.abs(g - ((color shr 8) and 0xFF)) <= 4 &&
                    Math.abs(b - (color and 0xFF)) <= 4
                ) {
                    grayCount++
                }
            }
            val mostlyGray = grayCount * 2 > bitmap.height
            if (mostlyGray && !inside) segments++
            inside = mostlyGray
        }
        return segments
    }

    private fun saveComparison(old: Bitmap, fresh: Bitmap) {
        val gap = 12
        val out = Bitmap.createBitmap(
            old.width + fresh.width + gap,
            maxOf(old.height, fresh.height),
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(old, 0f, 0f, null)
        canvas.drawBitmap(fresh, (old.width + gap).toFloat(), 0f, null)
        val dir = File("build/test-artifacts")
        dir.mkdirs()
        FileOutputStream(File(dir, "preview-banding-compare.png")).use {
            out.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        println("对比图已写入 build/test-artifacts/preview-banding-compare.png")
    }
}
