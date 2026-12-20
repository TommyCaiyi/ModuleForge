package com.moduleforge.app.web

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.llm.BridgeImages
import com.moduleforge.app.llm.ChatClient
import com.moduleforge.app.llm.ChatException
import com.moduleforge.app.llm.ImageInputException
import com.moduleforge.app.llm.ImagePreparer
import com.moduleforge.app.llm.VisionMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 模块内 `window.native.ai()` 的原生执行端。
 *
 * 页面只会传 messages（文本或多模态 content 数组），Base URL / 模型 / API Key 全部留在原生侧，
 * Key 不会出现在页面 JS 里；页面本身仍然不能直接访问网络，图片只能走 data URL。
 *
 * 取消语义（1.3.0 验收修正）：`cancel` 是「用户主动中止」，按正常结束处理 —— 不向页面派发
 * `__mfAiError`，也不派发 `__mfAiDone`。取消用一次性令牌（[Run.cancelled]）+ 主线程投递前复核
 * 双重门控：已在途的合批增量、以及取消副作用（OkHttp 关连接抛出的 `Socket closed`）都不会再落到页面。
 */
class AiHost(
    context: Context?,
    private val settingsProvider: () -> LlmSettings,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = ChatClient()
    private val preparer = context?.let { ImagePreparer(it.applicationContext) }
    private val jobs = ConcurrentHashMap<String, Job>()
    private val runs = ConcurrentHashMap<String, Run>()
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 一次请求的取消令牌：`cancelled` 一旦置位，本请求的所有回调都不再投递。 */
    private class Run {
        @Volatile
        var cancelled = false
    }

    fun start(id: String, requestJson: String, evaluate: (String) -> Unit) {
        if (id.isBlank()) return
        // 同 id 重开：先把上一轮标记为取消，再取消协程，避免旧一轮的晚到增量串到新一轮
        runs.remove(id)?.cancelled = true
        jobs.remove(id)?.cancel()
        val run = Run()
        runs[id] = run
        jobs[id] = scope.launch {
            val buffer = StringBuilder()
            var lastFlush = 0L

            /** 投递到页面：主线程执行前再复核一次令牌，取消后完全不投递。 */
            fun deliver(script: String) {
                mainHandler.post { if (!run.cancelled) evaluate(script) }
            }

            fun flush() {
                if (run.cancelled) return
                val chunk = synchronized(buffer) {
                    if (buffer.isEmpty()) return
                    buffer.toString().also { buffer.setLength(0) }
                }
                deliver("window.__mfAiDelta && window.__mfAiDelta(${quote(id)}, ${quote(chunk)})")
            }
            try {
                val messages = prepareMessages(requestJson)

                val text = client.complete(settingsProvider(), messages) { delta ->
                    if (run.cancelled) return@complete
                    val shouldFlush: Boolean
                    synchronized(buffer) {
                        buffer.append(delta)
                        val now = System.currentTimeMillis()
                        shouldFlush = now - lastFlush >= 60
                        if (shouldFlush) lastFlush = now
                    }
                    if (shouldFlush) flush()
                }
                // 取消按正常结束处理：不补发残留增量，也不派发 done / error
                if (run.cancelled) return@launch
                flush()
                deliver("window.__mfAiDone && window.__mfAiDone(${quote(id)}, ${quote(text)})")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 取消会关闭连接，OkHttp 抛出的 Socket closed 属于取消副作用，不能当成错误报给页面
                if (run.cancelled) return@launch
                val message = (e as? ChatException)?.message
                    ?: e.message?.takeIf { it.isNotBlank() }
                    ?: "调用失败，请重试。"
                deliver("window.__mfAiError && window.__mfAiError(${quote(id)}, ${quote(message)})")
            } finally {
                jobs.remove(id)
                runs.remove(id, run)
            }
        }
    }

    /**
     * 校验页面传来的 messages，并把其中的图片统一重新压缩编码。
     * 页面只能传 data URL，且单张压缩后不超过 700KB。
     */
    private suspend fun prepareMessages(requestJson: String): JSONArray {
        val request = runCatching { JSONObject(requestJson) }.getOrElse {
            throw ChatException("请求参数不合法：${requestJson.take(200)}")
        }
        val array = request.optJSONArray("messages")
            ?: throw ChatException("messages 不能为空。")
        val messages = BridgeImages.sanitizeMessages(array)
        if (preparer != null && VisionMessages.hasImage(messages)) {
            withContext(Dispatchers.IO) { recompressImages(messages, preparer) }
        }
        return messages
    }

    private fun recompressImages(messages: JSONArray, preparer: ImagePreparer) {
        for (i in 0 until messages.length()) {
            val content = messages.getJSONObject(i).opt("content") as? JSONArray ?: continue
            for (j in 0 until content.length()) {
                val part = content.optJSONObject(j) ?: continue
                if (part.optString("type") != "image_url") continue
                val image = part.optJSONObject("image_url") ?: continue
                val prepared = try {
                    preparer.normalizeDataUrl(image.optString("url"))
                } catch (e: ImageInputException) {
                    throw ChatException(e.message ?: "图片处理失败。")
                }
                image.put("url", prepared.dataUrl)
            }
        }
    }

    fun cancel(id: String) {
        // 先置令牌再取消协程：保证取消之后产生的任何回调（含 OkHttp 的 Socket closed）都不再投递
        runs.remove(id)?.cancelled = true
        jobs.remove(id)?.cancel()
    }

    fun cancelAll() {
        runs.values.forEach { it.cancelled = true }
        jobs.values.forEach { it.cancel() }
        runs.clear()
        jobs.clear()
    }

    fun shutdown() {
        cancelAll()
        scope.cancel()
    }

    private fun quote(value: String): String = JSONObject.quote(value)
}
