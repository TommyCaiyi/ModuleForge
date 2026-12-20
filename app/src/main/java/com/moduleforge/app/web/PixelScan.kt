package com.moduleforge.app.web

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 一帧画面的像素统计。
 *
 * 纯 Kotlin 实现（不引用 android.graphics），方便在 JVM 单元测试里用纯色/渐变/条纹/真实截图复算，
 * 也方便把同一套算法用在设备侧 PixelCopy 的结果上。
 *
 * 1.2.18 起把四件事**分开算、同时列出**，任何一项都不再冒充「画面为空」：
 * - dominantRatio：量化后占比最高的颜色簇（用簇内均值代表）覆盖的像素比例；
 * - offRatio：与主色任一通道差值都超过 tolerance 的像素比例；
 * - flatRatio：把画面切成 8x8 采样格后，格内亮度极差不超过 CONTRAST_TOLERANCE 的格子比例
 *   （只表示「没有纹理」，不表示「没有内容」——大片色块本身也是平坦的）；
 * - onlyOneColor：量化后真的只剩一个颜色簇（这才是「真只有一种颜色」）。
 *
 * 另外补一条**竖带结构**（列亮度剖面）：
 * 纯色/渐变背景只有 1 条带；「灰-米-灰」这类色带、有物体的 3D 场景会明显多出边界。
 * 之前的问题是：只要平坦度高就判「无画面」，于是横向色带被误判成空白，
 * 而缩略图上又明明有带子，看起来就是「数值和图打架」。现在「平坦」必须配合「无竖带」才成立。
 */
data class PixelStats(
    val width: Int,
    val height: Int,
    val sampled: Int,
    val dominantColor: Int,
    val dominantRatio: Float,
    val offRatio: Float,
    val flatRatio: Float,
    val transparentRatio: Float,
    val colorBuckets: Int,
    val tolerance: Int,
    val uniformOffRatio: Float,
    val flatThreshold: Float,
    /** 按列亮度剖面数出来的竖带数量：纯色/渐变背景为 1。 */
    val bandCount: Int = 0,
    /** 列亮度最大最小差（0~255），用来判断「带子」是否肉眼可见。 */
    val bandSpread: Int = 0,
    /** 参与剖面统计的列数（降采样后）。 */
    val columns: Int = 0,
    /** 每列与主色的平均偏差（-1 表示该列全透明），卡片里用来画剖面。 */
    val columnDeviation: List<Int> = emptyList(),
) {
    val uniform: Boolean get() = sampled > 0 && offRatio <= uniformOffRatio

    /** 只表示「没有纹理」，不单独作为判定依据。 */
    val flat: Boolean get() = sampled > 0 && flatRatio >= flatThreshold

    /** 真只有一种颜色：量化后只有一个颜色簇。 */
    val onlyOneColor: Boolean get() = sampled > 0 && colorBuckets <= 1

    /** 列亮度出现肉眼可见的台阶 → 画面里有一条条带子。 */
    val banded: Boolean get() = sampled > 0 && bandCount >= 2 && bandSpread >= BAND_SPREAD_MIN

    val blank: Boolean get() = sampled > 0 && transparentRatio >= 0.98f

    /**
     * 设备像素意义上的「没有画面」。
     *
     * 只有两种情况算：整块同色（98% 像素都在主色 ±12 内），或者「平坦且完全没有竖带」。
     * 有条带结构时，即使每一条自己都很平坦，也判为有内容。
     */
    val noPicture: Boolean get() = sampled > 0 && !blank && (uniform || (flat && !banded))

    val hasPicture: Boolean get() = sampled > 0 && !blank && !noPicture

    fun hex(): String = String.format(Locale.US, "#%06X", dominantColor and 0xFFFFFF)

    fun percent(value: Float): String = String.format(Locale.US, "%.1f%%", value * 100f)

    fun summary(): String =
        "主色" + hex() + " " + percent(dominantRatio) +
            " 异色" + percent(offRatio) +
            " 平坦" + percent(flatRatio) +
            " 色簇" + colorBuckets +
            " 竖带" + bandCount + "(" + bandSpread + ")"

    /** 判定依据一行：四项指标分开列出，避免互相冒充。 */
    fun metrics(): String =
        "主色 " + percent(dominantRatio) +
            " · 异色 " + percent(offRatio) +
            " · 平坦 " + percent(flatRatio) +
            " · 色簇 " + colorBuckets +
            " · 竖带 " + bandCount + "（跨 " + bandSpread + "）" +
            " · 真只有一种颜色=" + (if (onlyOneColor) "是" else "否")

    /** 是否是「图上明明有带子」：任何一条与判定冲突的信号都用来打自己的脸。 */
    fun conflicts(): String? = when {
        banded && onlyOneColor -> "列剖面有 $bandCount 条带（跨 $bandSpread），却只剩 1 个色簇"
        banded && uniform -> "列剖面有 $bandCount 条带（跨 $bandSpread），却报 ${percent(1f - offRatio)} 同色"
        else -> null
    }

    /**
     * 列剖面文字条形图（相对归一化）。
     *
     * 用的是「每列与主色的平均偏差」而不是亮度：`#ECEFF5` 与 `#F2E6D8` 的亮度几乎一样（238/232），
     * 用亮度看不出带子，用颜色偏差能清楚看到台阶。卡片里和缩略图并排显示：
     * 图上有没有带子，这里必须有同样的峰谷。
     */
    fun profileText(buckets: Int = 28): String {
        val valid = columnDeviation.filter { it >= 0 }
        if (valid.size < 3) return ""
        val minDev = valid.min()
        val maxDev = valid.max()
        val span = (maxDev - minDev).coerceAtLeast(1)
        val glyphs = ".:-=+*#%@"
        val step = valid.size.toFloat() / buckets
        return buildString {
            repeat(buckets) { i ->
                val from = (i * step).toInt().coerceIn(0, valid.size - 1)
                val to = ((i + 1) * step).toInt().coerceIn(from + 1, valid.size)
                var sum = 0
                for (k in from until to) sum += valid[k]
                val mean = sum / (to - from)
                val level = ((mean - minDev) * (glyphs.length - 1) / span.toFloat()).roundToInt()
                append(glyphs[level.coerceIn(0, glyphs.length - 1)])
            }
        }
    }

    /** 剖面的偏差范围，例如 `0~29`，写在剖面旁边避免归一化被误读。 */
    fun profileRange(): String {
        val valid = columnDeviation.filter { it >= 0 }
        if (valid.size < 3) return ""
        return "${valid.min()}~${valid.max()}"
    }

    companion object {
        /** 相邻列亮度差达到该值算一次「带子边界」（0~255）。 */
        const val BAND_STEP_MIN = 8

        /** 列亮度最大最小差达到该值才认为带子肉眼可见（0~255）。 */
        const val BAND_SPREAD_MIN = 10
    }
}

object PixelScan {

    /** 与主色的单通道容差。 */
    const val DEFAULT_TOLERANCE = 12

    /** 异色像素不超过该比例即视为「整块同色」。 */
    const val DEFAULT_UNIFORM_OFF_RATIO = 0.02f

    /** 平坦格子占比达到该值即视为「没有纹理」（不再单独代表「无画面」）。 */
    const val DEFAULT_FLAT_THRESHOLD = 0.985f

    /** 一个格子内亮度极差不超过该值即视为平坦（0~255）。 */
    const val CONTRAST_TOLERANCE = 12

    /** 统计前把画面降采样到最长边不超过该值，保证大屏也不卡主线程。 */
    const val ANALYSIS_MAX_SIDE = 192

    private const val CELL = 8
    private const val BUCKETS = 1 shl 15

    fun analyze(
        pixels: IntArray,
        width: Int,
        height: Int,
        tolerance: Int = DEFAULT_TOLERANCE,
        uniformOffRatio: Float = DEFAULT_UNIFORM_OFF_RATIO,
        flatThreshold: Float = DEFAULT_FLAT_THRESHOLD,
    ): PixelStats {
        val w = width.coerceAtLeast(0)
        val h = height.coerceAtLeast(0)
        val total = minOf(pixels.size, w * h)
        if (w <= 0 || h <= 0 || total <= 0) {
            return PixelStats(w, h, 0, 0, 0f, 0f, 0f, 0f, 0, tolerance, uniformOffRatio, flatThreshold)
        }

        val stepX = max(1, (w + ANALYSIS_MAX_SIDE - 1) / ANALYSIS_MAX_SIDE)
        val stepY = max(1, (h + ANALYSIS_MAX_SIDE - 1) / ANALYSIS_MAX_SIDE)
        val sw = (w + stepX - 1) / stepX
        val sh = (h + stepY - 1) / stepY
        val samples = IntArray(sw * sh)
        var sampled = 0
        var transparent = 0
        var y = 0
        while (y < h) {
            val row = y * w
            var x = 0
            while (x < w) {
                val p = pixels[row + x]
                samples[sampled++] = p
                if ((p ushr 24) and 0xFF == 0) transparent++
                x += stepX
            }
            y += stepY
        }

        val counts = IntArray(BUCKETS)
        for (i in 0 until sampled) {
            val p = samples[i]
            if ((p ushr 24) and 0xFF == 0) continue
            counts[bucketOf(p)]++
        }

        var bestBucket = -1
        var bestCount = 0
        var usedBuckets = 0
        for (b in counts.indices) {
            val c = counts[b]
            if (c == 0) continue
            usedBuckets++
            if (c > bestCount) {
                bestCount = c
                bestBucket = b
            }
        }

        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var inBucket = 0
        if (bestBucket >= 0) {
            for (i in 0 until sampled) {
                val p = samples[i]
                if ((p ushr 24) and 0xFF == 0) continue
                if (bucketOf(p) != bestBucket) continue
                sumR += (p shr 16) and 0xFF
                sumG += (p shr 8) and 0xFF
                sumB += p and 0xFF
                inBucket++
            }
        }
        val dr = if (inBucket > 0) (sumR / inBucket).toInt() else 0
        val dg = if (inBucket > 0) (sumG / inBucket).toInt() else 0
        val db = if (inBucket > 0) (sumB / inBucket).toInt() else 0

        var onColor = 0
        for (i in 0 until sampled) {
            val p = samples[i]
            if ((p ushr 24) and 0xFF == 0) continue
            val delta = maxOf(
                abs(((p shr 16) and 0xFF) - dr),
                abs(((p shr 8) and 0xFF) - dg),
                abs((p and 0xFF) - db),
            )
            if (delta <= tolerance) onColor++
        }

        var flatCells = 0
        var cells = 0
        var cy = 0
        while (cy < sh) {
            var cx = 0
            while (cx < sw) {
                val maxY = minOf(cy + CELL, sh)
                val maxX = minOf(cx + CELL, sw)
                var minLuma = 255
                var maxLuma = 0
                var cellPixels = 0
                var cellTransparent = 0
                var yy = cy
                while (yy < maxY) {
                    val row = yy * sw
                    var xx = cx
                    while (xx < maxX) {
                        val p = samples[row + xx]
                        if ((p ushr 24) and 0xFF == 0) {
                            cellTransparent++
                        } else {
                            val luma = lumaOf(p)
                            if (luma < minLuma) minLuma = luma
                            if (luma > maxLuma) maxLuma = luma
                        }
                        cellPixels++
                        xx++
                    }
                    yy++
                }
                if (cellPixels > 0) {
                    cells++
                    if (cellTransparent == cellPixels || maxLuma - minLuma <= CONTRAST_TOLERANCE) flatCells++
                }
                cx += CELL
            }
            cy += CELL
        }

        val columns = columnDeviation(samples, sw, sh, dr, dg, db)
        val validColumns = columns.filter { it >= 0 }
        var bandCount = 0
        var bandSpread = 0
        if (validColumns.size >= 3) {
            bandSpread = validColumns.max() - validColumns.min()
            var boundaries = 0
            for (i in 1 until columns.size) {
                val prev = columns[i - 1]
                val cur = columns[i]
                if (prev < 0 || cur < 0) continue
                if (abs(cur - prev) >= PixelStats.BAND_STEP_MIN) boundaries++
            }
            bandCount = boundaries + 1
        }

        val sampledCount = sampled.coerceAtLeast(1)
        return PixelStats(
            width = w,
            height = h,
            sampled = sampled,
            dominantColor = (0xFF shl 24) or (dr shl 16) or (dg shl 8) or db,
            dominantRatio = inBucket.toFloat() / sampledCount,
            offRatio = 1f - onColor.toFloat() / sampledCount,
            flatRatio = if (cells > 0) flatCells.toFloat() / cells else 0f,
            transparentRatio = transparent.toFloat() / sampledCount,
            colorBuckets = usedBuckets,
            tolerance = tolerance,
            uniformOffRatio = uniformOffRatio,
            flatThreshold = flatThreshold,
            bandCount = bandCount,
            bandSpread = bandSpread,
            columns = columns.size,
            columnDeviation = columns.toList(),
        )
    }

    /**
     * 每列与主色的平均偏差（-1 表示整列透明）。
     *
     * 用「颜色偏差」而不是「亮度」：同亮度的两种颜色（#ECEFF5 / #F2E6D8）在亮度上几乎相同，
     * 只有颜色偏差能把它们区分成两条带子。
     */
    private fun columnDeviation(
        samples: IntArray,
        sw: Int,
        sh: Int,
        dr: Int,
        dg: Int,
        db: Int,
    ): IntArray {
        if (sw <= 0 || sh <= 0) return IntArray(0)
        val sums = LongArray(sw)
        val counts = IntArray(sw)
        for (y in 0 until sh) {
            val row = y * sw
            for (x in 0 until sw) {
                val p = samples[row + x]
                if ((p ushr 24) and 0xFF == 0) continue
                val delta = maxOf(
                    abs(((p shr 16) and 0xFF) - dr),
                    abs(((p shr 8) and 0xFF) - dg),
                    abs((p and 0xFF) - db),
                )
                sums[x] += delta.toLong()
                counts[x]++
            }
        }
        return IntArray(sw) { if (counts[it] > 0) (sums[it] / counts[it]).toInt() else -1 }
    }

    private fun lumaOf(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (77 * r + 150 * g + 29 * b) shr 8
    }

    private fun bucketOf(color: Int): Int {
        val r = ((color shr 16) and 0xFF) shr 3
        val g = ((color shr 8) and 0xFF) shr 3
        val b = (color and 0xFF) shr 3
        return (r shl 10) or (g shl 5) or b
    }
}
