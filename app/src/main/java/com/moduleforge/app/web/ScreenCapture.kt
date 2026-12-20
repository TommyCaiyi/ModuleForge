package com.moduleforge.app.web

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View

/**
 * 设备侧真实像素取证。
 *
 * 主路径用 `PixelCopy` 抓 WebView 在窗口里的那块矩形（API 24+，主线程，异步），
 * 失败时回退到 `WebView.draw(Canvas)`。
 *
 * 1.2.17 起再加一条对照路径 [captureDraw]：临时把 WebView 切成 `LAYER_TYPE_SOFTWARE`
 * 后再 draw 一次。软件层不可能走 GPU 合成，WebGL 会失效，但 DOM/文字/CSS 还在，
 * 所以「PixelCopy 一片同色、软件层 draw 能看到标题按钮」就说明抓屏链路不可信，
 * 而不是页面真的空。
 */
object ScreenCapture {

    data class Shot(
        val bitmap: Bitmap?,
        val source: String,
        val error: String,
        val rect: String,
    )

    /**
     * 一张截图 + 它的全部统计 + 它的缩略图。
     *
     * 为什么一定要打包在一起：1.2.17 的卡片里，缩略图和数字虽然同源，但缩略图在 ImageView 里
     * 被 `FIT_CENTER` 留白（灰底）包住了，看起来是「灰-米-灰三条竖带」，而数字确实只有一个颜色 ——
     * 用户当然会认为「图上明明有带子，你却说 100% 同色」。现在：
     * 1. 统计与缩略图只从这一个 Bitmap 出，区域都是全帧；
     * 2. [thumbStats] 是缩略图自己的再统计，用来证明「缩小后结论没变」；
     * 3. 缩略图在卡片里按原比例显示，不再有留白条。
     */
    data class Measured(
        val bitmap: Bitmap,
        val source: String,
        val rect: String,
        val full: PixelStats,
        val center: PixelStats,
        val thumbnail: Bitmap?,
        val thumbStats: PixelStats?,
    ) {
        val sizeText: String get() = "${bitmap.width}x${bitmap.height}"

        /** 缩略图与全帧结论是否一致；不一致说明统计链路有问题，必须显示出来。 */
        val consistent: Boolean
            get() = thumbStats == null || thumbStats.onlyOneColor == full.onlyOneColor

        val consistencyText: String
            get() = when {
                thumbStats == null -> "缩略图未生成"
                consistent -> "缩略图复核一致（同图缩小后仍判" +
                    (if (full.onlyOneColor) "只有一种颜色" else "有多种颜色") + "）"
                else -> "缩略图与全帧结论不一致：全帧" +
                    (if (full.onlyOneColor) "单色" else "多色") + "，缩略图" +
                    (if (thumbStats.onlyOneColor) "单色" else "多色")
            }
    }

    /**
     * 屏幕金丝雀判定：页面里有个 40x40、`left:8px;top:8px`、`#ff0000`、z-index 最大的方块，
     * 截图里该出现的地方是红的 → 合成链路通；不是红的 → 连宿主注入的最顶层元素都没上屏。
     *
     * 这是「页面把内容藏了」还是「WebView 这层没合成」的唯一可靠二分：
     * 页面侧的任何 opacity/transform/clip 都影响不到我们注入的这个方块。
     */
    data class Canary(
        val present: Boolean,
        val ratio: Float,
        val frameRedRatio: Float,
        val rect: String,
        val note: String,
    ) {
        fun line(): String = "屏幕金丝雀=" + (if (present) "有" else "无") + "（$note）"
    }

    /** CSS 坐标 8,8 起、40x40 的方块，按屏幕 density 换算到位图像素。 */
    fun canary(bitmap: Bitmap, density: Float): Canary {
        val d = if (density > 0f) density else 1f
        val left = (8f * d).toInt()
        val top = (8f * d).toInt()
        val side = (40f * d).toInt().coerceAtLeast(1)
        val pad = (side / 5).coerceAtLeast(1)
        val x0 = (left - pad).coerceIn(0, bitmap.width - 1)
        val y0 = (top - pad).coerceIn(0, bitmap.height - 1)
        val x1 = (left + side + pad).coerceIn(x0 + 1, bitmap.width)
        val y1 = (top + side + pad).coerceIn(y0 + 1, bitmap.height)
        val w = x1 - x0
        val h = y1 - y0
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, x0, y0, w, h)
        var red = 0
        for (p in pixels) if (isRed(p)) red++
        val ratio = red.toFloat() / pixels.size

        val frame = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(frame, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var frameRed = 0
        for (p in frame) if (isRed(p)) frameRed++
        val frameRatio = frameRed.toFloat() / frame.size

        val present = ratio >= 0.30f || frameRatio >= 0.0008f
        val note = "期望区域 ${w}x${h}@${x0},${y0} 红色 " + percentOf(ratio) +
            " · 全帧红 " + percentOf(frameRatio)
        return Canary(present, ratio, frameRatio, "$w x $h @ $x0,$y0", note)
    }

    private fun isRed(p: Int): Boolean {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        return r >= 170 && g <= 90 && b <= 90
    }

    private fun percentOf(v: Float): String =
        String.format(java.util.Locale.US, "%.1f%%", v * 100f)

    /** 把一张位图一次性变成「统计 + 缩略图 + 缩略图统计」，保证三者同源同区域。 */
    fun measure(shot: Shot, inset: Float = 0.2f): Measured? {
        val bitmap = shot.bitmap ?: return null
        if (bitmap.isRecycled) return null
        val thumb = thumbnail(bitmap) ?: return null
        val thumbStats = runCatching {
            val pixels = IntArray(thumb.width * thumb.height)
            thumb.getPixels(pixels, 0, thumb.width, 0, 0, thumb.width, thumb.height)
            PixelScan.analyze(pixels, thumb.width, thumb.height)
        }.getOrNull()
        return Measured(
            bitmap = bitmap,
            source = shot.source,
            rect = shot.rect,
            full = stats(bitmap),
            center = centerStats(bitmap, inset),
            thumbnail = thumb,
            thumbStats = thumbStats,
        )
    }

    fun capture(view: View, onResult: (Shot) -> Unit) {
        mainThread {
            runCatching { captureOnMain(view, onResult) }.onFailure {
                onResult(Shot(null, "none", "取证异常：${it.message ?: it.javaClass.simpleName}", "-"))
            }
        }
    }

    /** PixelCopy + 软件层 draw 两张，一次性回调，便于在卡片里并列对照。 */
    fun captureAll(view: View, onResult: (pixelCopy: Shot, softwareDraw: Shot) -> Unit) {
        capture(view) { pixelCopy ->
            captureDraw(view) { draw -> onResult(pixelCopy, draw) }
        }
    }

    /**
     * 软件层 draw 对照：临时 `LAYER_TYPE_SOFTWARE` → 重新布局/重绘一帧 → draw 到位图 → 复原。
     * 这是诊断动作，只在页面被判为「无画面」时使用。
     */
    fun captureDraw(view: View, onResult: (Shot) -> Unit) {
        mainThread {
            val width = view.width
            val height = view.height
            if (width <= 0 || height <= 0) {
                onResult(Shot(null, "none", "视图尺寸 ${width}x${height}", "-"))
                return@mainThread
            }
            val origin = view.layerType
            try {
                view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            } catch (_: Throwable) {
            }
            view.requestLayout()
            view.invalidate()
            view.post {
                val shot = runCatching {
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(bitmap))
                    Shot(bitmap, "draw(软件层)", "", "${bitmap.width}x${bitmap.height}")
                }.getOrElse {
                    Shot(null, "none", "软件层绘制失败：${it.message ?: it.javaClass.simpleName}", "-")
                }
                try {
                    view.setLayerType(origin, null)
                } catch (_: Throwable) {
                }
                onResult(shot)
            }
        }
    }

    fun stats(bitmap: Bitmap): PixelStats = stats(bitmap, 0f)

    /** 中心区域（默认去掉四周 20%），用来判断 3D 视口本身是否只有一片颜色。 */
    fun centerStats(bitmap: Bitmap, inset: Float = 0.2f): PixelStats = stats(bitmap, inset)

    /** 缩略图：诊断卡里直接画出「取证拿到的画面」，不靠嘴说。 */
    fun thumbnail(bitmap: Bitmap, maxSide: Int = 240): Bitmap? = runCatching {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxSide) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            val scale = maxSide.toFloat() / longest
            val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, width, height, true)
        }
    }.getOrNull()

    private fun stats(bitmap: Bitmap, inset: Float): PixelStats {
        val left = (bitmap.width * inset).toInt().coerceIn(0, bitmap.width - 1)
        val top = (bitmap.height * inset).toInt().coerceIn(0, bitmap.height - 1)
        val right = (bitmap.width * (1f - inset)).toInt().coerceIn(left + 1, bitmap.width)
        val bottom = (bitmap.height * (1f - inset)).toInt().coerceIn(top + 1, bitmap.height)
        val w = right - left
        val h = bottom - top
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, left, top, w, h)
        return PixelScan.analyze(pixels, w, h)
    }

    private inline fun mainThread(crossinline block: () -> Unit) {
        val action = Runnable { block() }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            Handler(Looper.getMainLooper()).post(action)
        }
    }

    private fun captureOnMain(view: View, onResult: (Shot) -> Unit) {
        val width = view.width
        val height = view.height
        if (width <= 0 || height <= 0) {
            onResult(Shot(null, "none", "视图尺寸 ${width}x${height}", "-"))
            return
        }
        val activity = view.context.findActivity()
        val window = activity?.window
        if (window != null) {
            val decor = window.decorView
            val location = IntArray(2)
            view.getLocationInWindow(location)
            val left = location[0].coerceAtLeast(0)
            val top = location[1].coerceAtLeast(0)
            val right = (location[0] + width).coerceAtMost(decor.width)
            val bottom = (location[1] + height).coerceAtMost(decor.height)
            if (right - left > 8 && bottom - top > 8) {
                val rect = Rect(left, top, right, bottom)
                val bitmap = Bitmap.createBitmap(
                    rect.width(),
                    rect.height(),
                    Bitmap.Config.ARGB_8888,
                )
                try {
                    PixelCopy.request(
                        window,
                        rect,
                        bitmap,
                        { result ->
                            if (result == PixelCopy.SUCCESS) {
                                onResult(Shot(bitmap, "PixelCopy", "", "${rect.width()}x${rect.height()}"))
                            } else {
                                bitmap.recycle()
                                onResult(drawFallback(view, "PixelCopy code=$result"))
                            }
                        },
                        Handler(Looper.getMainLooper()),
                    )
                    return
                } catch (e: Exception) {
                    bitmap.recycle()
                    onResult(drawFallback(view, "PixelCopy 异常：${e.message ?: ""}"))
                    return
                }
            }
        }
        onResult(drawFallback(view, "窗口矩形不可用"))
    }

    private fun drawFallback(view: View, reason: String): Shot {
        return runCatching {
            val bitmap = Bitmap.createBitmap(
                view.width.coerceAtLeast(1),
                view.height.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            view.draw(Canvas(bitmap))
            Shot(bitmap, "draw", reason, "${bitmap.width}x${bitmap.height}")
        }.getOrElse {
            Shot(null, "none", "取证失败：${reason} / ${it.message ?: ""}", "-")
        }
    }

    private fun Context.findActivity(): Activity? {
        var current: Context? = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }
}
