package com.moduleforge.app.web

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.webkit.WebChromeClient
import androidx.core.content.FileProvider
import java.io.File

/** 文件选择/拍照请求：intent 交给系统，cameraUri 用于拍照结果没有 data 的情况。 */
data class FileChooserRequest(
    val intent: Intent,
    val cameraUri: Uri? = null,
)

/**
 * `<input type="file">` 的原生实现。
 *
 * 不实现 WebChromeClient.onShowFileChooser 时，点击文件选择框会静默无反应——
 * 这就是「上传按钮点了没反应」的根因，与模块本身的 JS 无关。
 */
class FileChooserHost(private val context: Context) {

    val authority: String get() = "${context.packageName}.fileprovider"

    fun build(params: WebChromeClient.FileChooserParams): FileChooserRequest {
        val accepts = params.acceptTypes.filter { it.isNotBlank() }
        val multiple = params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val wantsImage = accepts.isEmpty() || accepts.any { it == "*/*" || it.startsWith("image/") }

        // accept="image/*" capture：走系统拍照，输出到 FileProvider 提供的缓存文件
        if (params.isCaptureEnabled && wantsImage) {
            val file = createCameraFile()
            val uri = FileProvider.getUriForFile(context, authority, file)
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            return FileChooserRequest(intent, uri)
        }

        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = accepts.singleOrNull() ?: "*/*"
            if (accepts.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, accepts.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        }
        return FileChooserRequest(intent)
    }

    /** 用户取消返回 null；多选返回全部 Uri；拍照返回 EXTRA_OUTPUT 指定的 Uri。 */
    fun resultUris(resultCode: Int, data: Intent?, cameraUri: Uri?): Array<Uri>? {
        if (resultCode != Activity.RESULT_OK) return null
        val clip = data?.clipData
        if (clip != null && clip.itemCount > 0) {
            return Array(clip.itemCount) { index -> clip.getItemAt(index).uri }
        }
        val single = data?.data ?: cameraUri
        return single?.let { arrayOf(it) }
    }

    fun createCameraFile(): File {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        return File.createTempFile("capture_", ".jpg", dir)
    }
}
