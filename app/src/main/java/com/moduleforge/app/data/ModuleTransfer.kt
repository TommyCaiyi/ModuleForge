package com.moduleforge.app.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * 模块的 HTML 导入工具。
 *
 * 导出已改为 JSON 合集结构（见 [ModuleBundle]），这里只保留导入侧的校验与命名规则：
 * 读取浏览器/文件管理器带来的 .html 文件，做非空、HTML 识别与大小校验后入库。
 *
 * 全程使用 SAF（Uri），不申请存储权限。
 */
object ModuleTransfer {

    /** 导入文件大小上限：2 MB（生成的模块通常在 100 KB 以内）。 */
    const val MAX_IMPORT_BYTES = 2 * 1024 * 1024

    private const val MAX_NAME_LENGTH = ModuleLimits.NAME_LENGTH

    class ImportException(message: String) : Exception(message)

    data class PreparedImport(
        val name: String,
        val html: String,
    )

    /** 模块名清洗成合法文件名主干（不含扩展名），单模块 JSON 导出复用它。 */
    fun fileBaseName(moduleName: String): String = (sanitizeName(moduleName) ?: "module")
        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifBlank { "module" }

    // ---------------------------------------------------------------- 导入

    fun readBytes(resolver: ContentResolver, uri: Uri): ByteArray =
        readBytes(resolver, uri, MAX_IMPORT_BYTES)

    /**
     * @param maxBytes 读取上限；单模块导入用 [MAX_IMPORT_BYTES]，合集文件由调用方放宽。
     */
    fun readBytes(resolver: ContentResolver, uri: Uri, maxBytes: Int): ByteArray {
        val stream = try {
            resolver.openInputStream(uri)
        } catch (e: Exception) {
            throw ImportException("无法打开文件：${e.message ?: "没有读取权限"}")
        } ?: throw ImportException("无法打开文件：读取不到内容，请换一个文件试试。")

        stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = try {
                    input.read(buffer)
                } catch (e: IOException) {
                    throw ImportException("文件读取失败：${e.message ?: "IO 错误"}")
                }
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw ImportException(
                        "文件过大（超过 ${maxBytes / 1024 / 1024} MB），请选择更小的文件。"
                    )
                }
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }

    fun displayName(resolver: ContentResolver, uri: Uri): String? {
        val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
        return try {
            resolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && cursor.columnCount > 0) {
                    cursor.getString(0)
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            null
        } ?: uri.lastPathSegment
    }

    /**
     * 校验并整理导入内容：非空 → 像 HTML → 取模块名 → 补全为完整文档。
     */
    fun prepareImport(bytes: ByteArray, fileName: String?): PreparedImport {
        if (bytes.isEmpty()) throw ImportException("文件是空的，没有可导入的内容。")
        if (bytes.size > MAX_IMPORT_BYTES) {
            throw ImportException("文件过大（超过 ${MAX_IMPORT_BYTES / 1024 / 1024} MB），请选择更小的 HTML 文件。")
        }
        val text = decodeText(bytes)
        if (text.isBlank()) throw ImportException("文件内容为空，无法导入。")
        if (!looksLikeHtml(text)) {
            throw ImportException("这个文件看起来不是 HTML 页面，请选择 .html / .htm 文件。")
        }

        val name = sanitizeName(titleFromHtml(text))
            ?: sanitizeName(baseNameFromFileName(fileName))
            ?: "导入的模块"
        return PreparedImport(name = name, html = ensureDocument(text, name))
    }

    fun decodeText(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8)
        if (!utf8.contains('\uFFFD')) return utf8
        // 少数 Windows 环境导出的页面是 GBK 编码
        return runCatching { String(bytes, charset("GB18030")) }.getOrDefault(utf8)
    }

    fun looksLikeHtml(text: String): Boolean =
        HTML_TAG_PATTERN.containsMatchIn(text)

    fun titleFromHtml(html: String): String? {
        val match = TITLE_PATTERN.find(html) ?: return null
        val raw = match.groupValues[1]
            .replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
        return sanitizeName(raw)
    }

    fun baseNameFromFileName(fileName: String?): String? {
        val raw = fileName?.substringAfterLast('/')?.substringAfterLast('\\') ?: return null
        val withoutExtension = raw.replace(Regex("\\.(html?|xhtml)$", RegexOption.IGNORE_CASE), "")
        return sanitizeName(withoutExtension)
    }

    fun sanitizeName(name: String?): String? {
        if (name.isNullOrBlank()) return null
        val cleaned = name
            .replace(Regex("[\\p{Cntrl}]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('"', '\'', ' ')
        if (cleaned.isEmpty()) return null
        return cleaned.take(MAX_NAME_LENGTH)
    }

    /** 重名时自动加序号：「记账本」→「记账本 (2)」。 */
    fun uniqueName(base: String, existing: Set<String>): String {
        val name = sanitizeName(base) ?: "导入的模块"
        if (name !in existing) return name
        var index = 2
        while ("$name ($index)" in existing) index++
        return "$name ($index)"
    }

    private fun ensureDocument(html: String, title: String): String {
        if (html.contains("<html", ignoreCase = true)) return html
        return """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>${escapeHtml(title)}</title>
            </head>
            <body>
            $html
            </body>
            </html>
        """.trimIndent()
    }

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private val TITLE_PATTERN = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HTML_TAG_PATTERN = Regex(
        "<\\s*(?:!doctype\\s+html|html|head|body|div|p|span|script|style|button|input|h[1-6])\\b",
        RegexOption.IGNORE_CASE,
    )
}
