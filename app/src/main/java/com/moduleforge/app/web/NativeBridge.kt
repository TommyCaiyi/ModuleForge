package com.moduleforge.app.web

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * 注入到 WebView 的 window.native 桥：
 *  - 键值存储按模块隔离，存到 App 私有 SharedPreferences
 *  - toast 在主线程弹出提示
 *  - 剪贴板读写（WebView 的 navigator.clipboard 读不到系统剪贴板，见 [ClipboardBridge]）
 */
class NativeBridge(
    context: Context,
    private val moduleId: String,
    private val aiHost: AiHost,
    private val isForeground: () -> Boolean,
    private val onSaveRequest: (SaveRequest) -> Unit = {},
    private val onSaveError: (String, String) -> Unit = { _, _ -> },
    private val evaluate: (String) -> Unit,
) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("module_kv_$moduleId", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 保存相关的回调一律切主线程。
     *
     * `@JavascriptInterface` 方法跑在 WebView 的 JavaBridge 线程，而接收方要改排队状态、
     * 弹 SAF（`startActivityForResult` / `ActivityResultLauncher.launch` 只能在主线程）。
     * 不切线程时两次并发保存可能同时通过 `!saving` 判断，弹两个对话框并覆盖 pending。
     */
    private fun postToMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    @JavascriptInterface
    fun getItem(key: String): String? {
        if (key.isEmpty()) return null
        return prefs.getString(key, null)
    }

    @JavascriptInterface
    fun setItem(key: String, value: String) {
        if (key.isEmpty()) return
        prefs.edit().putString(key, value).apply()
    }

    @JavascriptInterface
    fun removeItem(key: String) {
        prefs.edit().remove(key).apply()
    }

    @JavascriptInterface
    fun clear() {
        prefs.edit().clear().apply()
    }

    @JavascriptInterface
    fun keys(): String {
        val array = JSONArray()
        prefs.all.keys.sorted().forEach { array.put(it) }
        return array.toString()
    }

    @JavascriptInterface
    fun toast(message: String) {
        if (message.isBlank()) return
        mainHandler.post {
            Toast.makeText(appContext, message.take(200), Toast.LENGTH_SHORT).show()
        }
    }

    @JavascriptInterface
    fun moduleId(): String = moduleId

    @JavascriptInterface
    fun aiStart(id: String, requestJson: String) {
        aiHost.start(id, requestJson, evaluate)
    }

    @JavascriptInterface
    fun aiCancel(id: String) {
        aiHost.cancel(id)
    }

    /**
     * 读系统剪贴板，结果经 `__mfClipboardDone(id, ok, text)` 回传。
     * 只在应用前台执行：Android 10+ 后台读剪贴板会被系统拒绝，提前给出明确错误而不是空串。
     */
    @JavascriptInterface
    fun clipboardRead(id: String) {
        if (id.isBlank()) return
        postToMain {
            if (!isForeground()) {
                clipboardCallback(id, false, "应用不在前台，无法读取剪贴板")
                return@postToMain
            }
            val manager = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (manager == null) {
                clipboardCallback(id, false, "当前系统没有可用的剪贴板服务")
                return@postToMain
            }
            val text = try {
                val clip = manager.primaryClip
                if (clip == null || clip.itemCount == 0) {
                    ""
                } else {
                    clip.getItemAt(0).coerceToText(appContext)?.toString().orEmpty()
                }
            } catch (e: SecurityException) {
                clipboardCallback(id, false, "系统拒绝了剪贴板读取：${e.message ?: "应用可能不在前台"}")
                return@postToMain
            } catch (e: Exception) {
                clipboardCallback(id, false, "读取剪贴板失败：${e.message ?: "未知错误"}")
                return@postToMain
            }
            clipboardCallback(id, true, text)
        }
    }

    /** 写系统剪贴板，结果经 `__mfClipboardDone(id, ok, message)` 回传。 */
    @JavascriptInterface
    fun clipboardWrite(id: String, text: String) {
        if (id.isBlank()) return
        postToMain {
            val manager = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (manager == null) {
                clipboardCallback(id, false, "当前系统没有可用的剪贴板服务")
                return@postToMain
            }
            try {
                manager.setPrimaryClip(ClipData.newPlainText("愿望魔方", text))
            } catch (e: Exception) {
                clipboardCallback(id, false, "写入剪贴板失败：${e.message ?: "未知错误"}")
                return@postToMain
            }
            clipboardCallback(id, true, text)
        }
    }

    private fun clipboardCallback(id: String, ok: Boolean, payload: String) {
        evaluate(
            "window.__mfClipboardDone && window.__mfClipboardDone(" +
                "${JSONObject.quote(id)}, $ok, ${JSONObject.quote(payload)})"
        )
    }

    private val saveBuffer = SaveBuffer()

    /** 一次性保存：id 用于把结果回传给页面。 */
    @JavascriptInterface
    fun saveFile(id: String, name: String, mime: String, base64: String) {
        saveBuffer.start(id, name, mime)
        val error = saveBuffer.chunk(id, base64)
        if (error != null) {
            saveBuffer.abort(id)
            postToMain { onSaveError(id, error) }
            return
        }
        val request = saveBuffer.end(id)
        if (request == null) postToMain { onSaveError(id, "没有可保存的内容") } else postToMain { onSaveRequest(request) }
    }

    @JavascriptInterface
    fun saveStart(id: String, name: String, mime: String) {
        saveBuffer.start(id, name, mime)
    }

    @JavascriptInterface
    fun saveChunk(id: String, base64: String) {
        val error = saveBuffer.chunk(id, base64)
        if (error != null) {
            saveBuffer.abort(id)
            postToMain { onSaveError(id, error) }
        }
    }

    @JavascriptInterface
    fun saveEnd(id: String) {
        val request = saveBuffer.end(id)
        if (request == null) postToMain { onSaveError(id, "没有可保存的内容") } else postToMain { onSaveRequest(request) }
    }

    @JavascriptInterface
    fun saveAbort(id: String) {
        saveBuffer.abort(id)
    }
}
