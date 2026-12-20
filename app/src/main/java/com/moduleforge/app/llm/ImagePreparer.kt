package com.moduleforge.app.llm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 把用户选的图片统一处理成「长边不超过 1024px、单张不超过 700KB 的 JPEG」，
 * 再 base64 编码成 data URL 发给模型，避免请求体过大。
 *
 * 所有方法都会抛 [ImageInputException]，message 可直接显示。
 */
class ImagePreparer(context: Context) {

    private val context = context.applicationContext

    suspend fun prepareAll(uris: List<Uri>): List<ImagePayload> = withContext(Dispatchers.IO) {
        if (uris.size > ImageLimits.MAX_IMAGES) {
            throw ImageInputException("最多只能添加 ${ImageLimits.MAX_IMAGES} 张图片。")
        }
        uris.mapIndexed { index, uri -> prepare(uri, index + 1) }
    }

    fun prepare(uri: Uri, index: Int = 0): ImagePayload {
        val bytes = readBytes(uri, index)
        return fromBytes(bytes)
    }

    /** 页面桥传入的 data URL / 纯 base64：先校验，再重新压缩编码。 */
    fun normalizeDataUrl(raw: String): ImagePayload {
        val text = raw.trim()
        if (text.isEmpty()) throw ImageInputException("图片数据为空。")
        if (text.length > ImageLimits.MAX_DATA_URL_CHARS) {
            throw ImageInputException(
                "图片过大（超过 ${ImageLimits.MAX_DATA_URL_CHARS / 1000}KB 的 data URL），请先压缩后再传。"
            )
        }
        val base64Text: String
        if (text.startsWith("data:", ignoreCase = true)) {
            val comma = text.indexOf(',')
            if (comma < 0) throw ImageInputException("图片 data URL 格式不正确。")
            val header = text.substring(5, comma)
            if (!header.contains(";base64", ignoreCase = true)) {
                throw ImageInputException("图片只支持 base64 编码的 data URL。")
            }
            val mime = header.substringBefore(';').trim().lowercase()
            if (mime.isNotEmpty() && !ImageLimits.isSupportedMime(mime)) {
                throw ImageInputException("不支持的图片格式：$mime。请使用 JPG、PNG、WebP 或 GIF。")
            }
            base64Text = text.substring(comma + 1)
        } else {
            base64Text = text
        }

        val bytes = try {
            Base64.decode(base64Text, Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            throw ImageInputException("图片 base64 数据无法解码。")
        }
        if (bytes.isEmpty()) throw ImageInputException("图片数据为空。")
        if (bytes.size > ImageLimits.MAX_INPUT_BYTES) {
            throw ImageInputException(
                "图片超过 ${ImageLimits.MAX_INPUT_BYTES / 1024 / 1024}MB 上限，请先压缩后再添加。"
            )
        }
        return fromBytes(bytes)
    }

    private fun readBytes(uri: Uri, index: Int): ByteArray {
        val label = if (index > 0) "第 $index 张图片" else "图片"
        val declared = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        if (declared.isNotBlank() && !ImageLimits.isSupportedMime(declared)) {
            throw ImageInputException("不支持的图片格式：$declared。请使用 JPG、PNG、WebP 或 GIF。")
        }
        val stream = try {
            context.contentResolver.openInputStream(uri)
        } catch (e: Exception) {
            null
        } ?: throw ImageInputException("无法读取$label，请重新选择。")

        stream.use {
            try {
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = it.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > ImageLimits.MAX_INPUT_BYTES) {
                        throw ImageInputException(
                            "$label 超过 ${ImageLimits.MAX_INPUT_BYTES / 1024 / 1024}MB 上限，请先压缩后再添加。"
                        )
                    }
                    out.write(buffer, 0, read)
                }
                if (out.size() == 0) throw ImageInputException("$label 内容为空，请重新选择。")
                return out.toByteArray()
            } catch (e: ImageInputException) {
                throw e
            } catch (e: Exception) {
                throw ImageInputException("读取$label 失败，请重新选择。")
            }
        }
    }

    private fun fromBytes(bytes: ByteArray): ImagePayload {
        val bitmap = decode(bytes)
        val flattened = flatten(bitmap)
        val scaled = scaleToFit(flattened)
        return encode(scaled)
    }

    private fun decode(bytes: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw ImageInputException("图片数据无法解析，请换一张图片试试。")
        }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= ImageLimits.MAX_EDGE_PX) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw ImageInputException("图片解码失败，请换一张图片试试。")
        return applyExifRotation(decoded, bytes)
    }

    private fun applyExifRotation(bitmap: Bitmap, bytes: ByteArray): Bitmap {
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    /** JPEG 不支持透明，先把透明区域铺成白色，避免发出去变成黑块。 */
    private fun flatten(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        return out
    }

    private fun scaleToFit(bitmap: Bitmap): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= ImageLimits.MAX_EDGE_PX) return bitmap
        return scale(bitmap, ImageLimits.MAX_EDGE_PX)
    }

    private fun scale(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= 0 || longest == maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / longest
        val width = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    private fun encode(bitmap: Bitmap): ImagePayload {
        var current = bitmap
        var quality = ImageLimits.JPEG_QUALITY
        repeat(6) {
            val bytes = compress(current, quality)
            if (bytes.size <= ImageLimits.MAX_ENCODED_BYTES) {
                return ImagePayload(
                    mime = "image/jpeg",
                    base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                    width = current.width,
                    height = current.height,
                )
            }
            current = scale(current, (max(current.width, current.height) * 0.75f).roundToInt())
            quality = (quality - 6).coerceAtLeast(60)
        }
        throw ImageInputException(
            "图片压缩后仍然超过 ${ImageLimits.MAX_ENCODED_BYTES / 1024}KB，请换一张更简单的图片。"
        )
    }

    private fun compress(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    companion object {
        /** 设置页多模态测试用的 128×128 纯色 PNG，仅 257 字节，任何视觉模型都能接受。 */
        const val TEST_PNG_BASE64 =
            "iVBORw0KGgoAAAANSUhEUgAAAIAAAACACAIAAABMXPacAAAAyElEQVR42u3RQQ0AAAjEsJOGNKQhDRnwaDIFa6pHh8UCAAAEAIAAABAAAAIAQAAACAAAAQAgAAAEAIAAABAAAAIAQAAACAAAAQAgAAAEAIAAABAAAAIAQAAACAAAAQAgAAAEAIAAABAAAAIAQAAACAAAAQAAwAUAAAQAgAAAEAAAAgBAAAAIAAABACAAAAQAgAAAEAAAAgBAAAAIAAABACAAAAQAgAAAEAAAAgBAAAAIAAABACAAAAQAgAAAEAAAAgBAAAAIwIcWRmIFoZah+J4AAAAASUVORK5CYII="

        fun testSample(): ImagePayload = ImagePayload(
            mime = "image/png",
            base64 = TEST_PNG_BASE64,
            width = 128,
            height = 128,
        )
    }
}
