package com.moduleforge.app.web

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.webkit.MimeTypeMap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URLDecoder

/** 一次待保存的文件：id 用来把结果回传给页面。 */
data class SaveRequest(
    val id: String,
    val fileName: String,
    val mime: String,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is SaveRequest && other.id == id && other.fileName == fileName && other.bytes.contentEquals(bytes)

    override fun hashCode(): Int = id.hashCode() * 31 + bytes.contentHashCode()
}

/**
 * 下载/保存的纯逻辑：文件名清洗、data URL 解码、本地 assets 读取、MIME 判断、写文件。
 *
 * WebView 的 DownloadManager 处理不了 `blob:`，外链又被沙箱禁止，
 * 所以统一由这里把内容变成字节，再走 SAF 让用户选保存位置。
 */
class DownloadHost(
    private val context: Context,
    private val moduleDir: File,
    private val assetHost: String,
) {

    fun sanitizeName(raw: String?, fallback: String = "download", mime: String = ""): String {
        var name = (raw ?: "").trim().substringAfterLast('/').substringAfterLast('\\')
        name = name.replace(Regex("[\\\\:*?\"<>|\\u0000-\\u001f]"), "_").trim('.', ' ')
        if (name.isBlank() || name == "." || name == "..") name = fallback
        if (name.length > 100) {
            val ext = name.substringAfterLast('.', "")
            val base = name.substringBeforeLast('.', name).take(80)
            name = if (ext.isBlank()) base else "$base.$ext"
        }
        if (!name.contains('.')) {
            extensionForMime(mime)?.let { name = "$name.$it" }
        }
        return name
    }

    fun extensionForMime(mime: String): String? {
        val clean = mime.substringBefore(';').trim().lowercase()
        if (clean.isBlank()) return null
        return MimeTypeMap.getSingleton().getExtensionFromMimeType(clean)
            ?: FALLBACK_EXTENSIONS[clean]
    }

    fun mimeFromName(name: String): String =
        MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

    fun fileNameFromDisposition(disposition: String?): String? {
        val value = disposition ?: return null
        val encoded = Regex("filename\\*\\s*=\\s*[^']*''([^;]+)", RegexOption.IGNORE_CASE)
            .find(value)?.groupValues?.getOrNull(1)
        if (encoded != null) {
            return runCatching { URLDecoder.decode(encoded.trim().trim('"'), "UTF-8") }.getOrNull()
        }
        return Regex("filename\\s*=\\s*\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
            .find(value)?.groupValues?.getOrNull(1)?.trim()
    }

    /** data: URL → (mime, 字节)；格式不合法返回 null。 */
    fun decodeDataUrl(url: String): Pair<String, ByteArray>? {
        if (!url.startsWith("data:", ignoreCase = true)) return null
        val comma = url.indexOf(',')
        if (comma < 0) return null
        val meta = url.substring(5, comma)
        val payload = url.substring(comma + 1)
        val mime = meta.substringBefore(';').ifBlank { "text/plain" }
        return try {
            val bytes = if (meta.contains(";base64", ignoreCase = true)) {
                val clean = payload.replace(Regex("\\s"), "")
                if (clean.isEmpty() || !Regex("^[A-Za-z0-9+/]*={0,2}$").matches(clean)) {
                    return null
                }
                Base64.decode(clean, Base64.DEFAULT)
            } else {
                URLDecoder.decode(payload, "UTF-8").toByteArray(Charsets.UTF_8)
            }
            mime to bytes
        } catch (e: Exception) {
            null
        }
    }

    /** 同源静态文件（a[download] 没有 blob）：从模块目录读出来。 */
    fun resolveAsset(url: String): Pair<String, ByteArray>? {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        if (uri.host != assetHost) return null
        val path = uri.path ?: return null
        if (!path.startsWith("/module/")) return null
        val relative = path.removePrefix("/module/")
        if (relative.isBlank() || relative.contains("..")) return null
        val file = File(moduleDir, relative)
        if (!file.isFile || file.length() > MAX_FILE_BYTES) return null
        return runCatching { file.name to file.readBytes() }.getOrNull()
    }

    fun isExternalRemote(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return (scheme == "http" || scheme == "https") && uri.host != assetHost
    }

    @Throws(IOException::class)
    fun write(uri: Uri, bytes: ByteArray) {
        val stream = context.contentResolver.openOutputStream(uri)
            ?: throw IOException("无法写入所选位置")
        stream.use { it.write(bytes) }
    }

    companion object {
        const val MAX_FILE_BYTES = 64L * 1024 * 1024

        /** MimeTypeMap 在部分环境（含单元测试）取不到扩展名时的兜底。 */
        private val FALLBACK_EXTENSIONS = mapOf(
            "image/png" to "png",
            "image/jpeg" to "jpg",
            "image/gif" to "gif",
            "image/webp" to "webp",
            "application/pdf" to "pdf",
            "text/plain" to "txt",
            "text/html" to "html",
            "text/csv" to "csv",
            "application/json" to "json",
            "application/zip" to "zip",
            "audio/mpeg" to "mp3",
            "video/mp4" to "mp4",
        )
    }
}

/**
 * 分片接收页面传来的 base64（大文件按块过桥），拼成完整字节后交给 SAF。
 */
class SaveBuffer {

    private class Entry(val name: String, val mime: String, val out: ByteArrayOutputStream)

    private val entries = HashMap<String, Entry>()

    @Synchronized
    fun start(id: String, name: String, mime: String) {
        entries[id] = Entry(name, mime, ByteArrayOutputStream())
    }

    /** 返回错误文案；null 表示这一块解码成功。 */
    @Synchronized
    fun chunk(id: String, base64: String): String? {
        val entry = entries[id] ?: return "保存会话不存在"
        if (entry.out.size() > DownloadHost.MAX_FILE_BYTES) {
            entries.remove(id)
            return "文件过大，无法保存"
        }
        return try {
            entry.out.write(Base64.decode(base64, Base64.DEFAULT))
            null
        } catch (e: Exception) {
            entries.remove(id)
            "文件数据无法解码"
        }
    }

    @Synchronized
    fun end(id: String): SaveRequest? {
        val entry = entries.remove(id) ?: return null
        val bytes = entry.out.toByteArray()
        if (bytes.isEmpty()) return null
        return SaveRequest(id, entry.name, entry.mime, bytes)
    }

    @Synchronized
    fun abort(id: String) {
        entries.remove(id)
    }
}
