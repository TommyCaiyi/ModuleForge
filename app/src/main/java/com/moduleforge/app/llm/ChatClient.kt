package com.moduleforge.app.llm

import com.moduleforge.app.data.LlmSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/** 供模块调用的大模型错误，message 可直接展示在页面里。 */
class ChatException(message: String) : Exception(message)

/**
 * 模块内 `window.native.ai()` 使用的通用对话客户端。
 *
 * 与生成模块共用同一套约定：
 *  - OpenAI 兼容的 /chat/completions，stream=true，逐块累加 delta.content；
 *  - delta.content / reasoning_content 缺失或为 null 一律当空串（见 [textOf]），不进入累加文本；
 *  - 正文为空时回退 delta.reasoning_content / message.reasoning_content；
 *  - 服务端忽略 stream 直接返回整段 JSON 时按普通响应解析；
 *  - 错误区分「HTTP 错误 / 返回为空 / 内容不合法」，并带状态码与截断后的响应片段。
 */
class ChatClient(private val responsesReadSeconds: Long = RESPONSES_READ_SECONDS) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /** Responses 专用：连接 15s、读空闲 60s，超时立刻回退，不拖着主流程。 */
    private val responsesClient = OkHttpClient.Builder()
        .connectTimeout(RESPONSES_CONNECT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(responsesReadSeconds, TimeUnit.SECONDS)
        .writeTimeout(RESPONSES_CONNECT_SECONDS, TimeUnit.SECONDS)
        .build()

    suspend fun complete(
        settings: LlmSettings,
        messages: JSONArray,
        onDelta: (String) -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        if (settings.apiKey.isBlank()) {
            throw ChatException("还没有配置 API Key，请先在愿望魔方的「设置」里填写。")
        }
        if (messages.length() == 0) {
            throw ChatException("messages 不能为空。")
        }

        // 协议协商：Responses + web_search → Chat Completions + enable_search → 普通请求
        var protocol = ApiProtocols.initial(settings)
        var rejection: String? = null
        while (true) {
            try {
                val text = when (protocol) {
                    ApiProtocol.RESPONSES_WEB_SEARCH ->
                        if (VisionMessages.hasImage(messages)) throw HttpFailure(400, "带图片时跳过 Responses")
                        else sendResponses(settings, messages, onDelta)
                    ApiProtocol.CHAT_ENABLE_SEARCH -> sendChat(settings, messages, withSearch = true, onDelta)
                    ApiProtocol.CHAT_PLAIN -> sendChat(settings, messages, withSearch = false, onDelta)
                }
                ApiProtocols.remember(settings, protocol)
                return@withContext text
            } catch (e: NetworkFailure) {
                // 超时/断连：换下一种协议，且不写缓存
                val next = ApiProtocols.next(protocol)
                    ?: throw ChatException("网络请求失败：${e.message}。请检查网络后重试。")
                protocol = next
            } catch (e: HttpFailure) {
                if (e.code in setOf(400, 404, 415, 422) &&
                    VisionMessages.hasImage(messages) &&
                    VisionMessages.indicatesImageRejection(e.body)
                ) {
                    throw ChatException(VisionMessages.imageUnsupportedMessage(settings.model, e.body))
                }
                if (e.code == 401 || e.code == 403) {
                    throw ChatException("请求失败（HTTP ${e.code}）：${e.body.take(300)}")
                }
                val lower = e.body.lowercase()
                val canFallback = when (protocol) {
                    ApiProtocol.RESPONSES_WEB_SEARCH -> true
                    ApiProtocol.CHAT_ENABLE_SEARCH ->
                        e.code == 400 && SEARCH_HINTS.any { lower.contains(it) }
                    ApiProtocol.CHAT_PLAIN -> false
                }
                if (!canFallback) {
                    throw ChatException("请求失败（HTTP ${e.code}）：${e.body.take(300)}")
                }
                rejection = "HTTP ${e.code}：${e.body.take(160)}"
                protocol = ApiProtocols.next(protocol)
                    ?: throw ChatException("请求失败（$rejection）")
                ApiProtocols.remember(settings, protocol)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw ChatException("请求失败，请重试。")
    }

    private class HttpFailure(val code: Int, val body: String) : Exception("HTTP $code: $body")

    private class NetworkFailure(detail: String) : Exception(detail)

    /**
     * Responses 协议（流式）：解析 `response.output_text.delta` 增量，边到边回调；
     * 服务端忽略 stream 返回整包 JSON 时也能解析。
     */
    private fun sendResponses(
        settings: LlmSettings,
        messages: JSONArray,
        onDelta: (String) -> Unit,
    ): String {
        val payload = ApiProtocols.responsesPayload(settings, messages, stream = true)
        val request = Request.Builder()
            .url(ApiProtocols.responsesUrl(settings))
            .addHeader("Authorization", "Bearer ${settings.apiKey}")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        try {
            responsesClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw HttpFailure(resp.code, resp.body?.string().orEmpty())
                val body = resp.body ?: throw HttpFailure(resp.code, "空响应")
                val contentType = resp.header("Content-Type").orEmpty()
                if (contentType.contains("application/json", ignoreCase = true)) {
                    val text = ApiProtocols.responsesText(body.string())
                        ?: throw HttpFailure(resp.code, "Responses 响应里没有正文")
                    onDelta(text)
                    return text
                }
                val source = body.source()
                val text = StringBuilder()
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val event = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    val type = event.optString("type")
                    val delta = event.optString("delta")
                    if (type.contains("output_text") && delta.isNotEmpty()) {
                        text.append(delta)
                        onDelta(delta)
                    } else if (type == "response.completed" && text.isEmpty()) {
                        event.optJSONObject("response")?.optString("output_text")
                            ?.takeIf { it.isNotBlank() }?.let { text.append(it) }
                    }
                }
                val result = text.toString()
                if (result.isBlank()) throw HttpFailure(resp.code, "Responses 流里没有正文")
                return result
            }
        } catch (e: SocketTimeoutException) {
            throw NetworkFailure("Responses 读取超时（${responsesReadSeconds}s 没有新数据）")
        } catch (e: IOException) {
            throw NetworkFailure("Responses 网络错误：${e.message ?: "连接被中断"}")
        }
    }

    /** Chat Completions（流式）；[withSearch] 为真时附加 enable_search + search_strategy。 */
    private suspend fun sendChat(
        settings: LlmSettings,
        messages: JSONArray,
        withSearch: Boolean,
        onDelta: (String) -> Unit,
    ): String {
        val payload = JSONObject().apply {
            put("model", settings.model)
            put("messages", messages)
            put("stream", true)
            if (withSearch) ApiProtocols.chatSearchPayload(this)
        }
        val request = Request.Builder()
            .url(settings.endpoint)
            .addHeader("Authorization", "Bearer ${settings.apiKey}")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        // 页面取消 / 卸载时立刻掐断连接，而不是等流读完
        val call = client.newCall(request)
        val watcher = CoroutineScope(currentCoroutineContext())
            .launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
        try {
            val response = try {
                call.execute()
            } catch (e: SocketTimeoutException) {
                throw ChatException("请求超时，请重试。")
            } catch (e: IOException) {
                throw ChatException("网络请求失败：${e.message ?: "未知错误"}")
            }
            return response.use { resp ->
                if (!resp.isSuccessful) {
                    throw HttpFailure(resp.code, resp.body?.string().orEmpty())
                }
                val source = resp.body?.source()
                    ?: throw ChatException("模型返回为空，请重试。")
                val contentType = resp.header("Content-Type").orEmpty()
                readStream(source, contentType, onDelta)
            }
        } finally {
            watcher.cancel()
        }
    }

    private fun execute(request: Request): Pair<Int, String> = try {
        client.newCall(request).execute().use { resp ->
            resp.code to resp.body?.string().orEmpty()
        }
    } catch (e: SocketTimeoutException) {
        throw ChatException("请求超时，请重试。")
    } catch (e: IOException) {
        throw ChatException("网络请求失败：${e.message ?: "未知错误"}")
    }

    /**
     * 逐行读取响应体：SSE 每收到一个完整事件就立刻回调，不再等整包读完。
     *
     * 首字延迟与超时都因此作用在「单次 read」上，而不是整个包：服务端边生成边推送时，
     * 页面能立刻显示第一段文字；长时间没有新数据才会触发 120s 读超时。
     */
    private fun readStream(
        source: BufferedSource,
        contentType: String,
        onDelta: (String) -> Unit,
    ): String {
        val firstLine = source.readUtf8Line()
            ?: throw ChatException("模型返回为空，请重试。")
        val looksSse = contentType.contains("text/event-stream", ignoreCase = true) ||
            firstLine.trimStart().startsWith("data:")
        return if (looksSse) {
            readSse(source, firstLine, onDelta)
        } else {
            readPlain(source.readUtf8(), firstLine, onDelta)
        }
    }

    private fun readSse(
        source: BufferedSource,
        firstLine: String,
        onDelta: (String) -> Unit,
    ): String {
        val content = StringBuilder()
        val reasoning = StringBuilder()
        val dataLines = StringBuilder()

        // 返回 true 表示这个事件是流结束标记：服务端发完 [DONE] 不一定关连接，
        // 不主动跳出就会一直等到 120s 读超时（页面表现为「最后一个字出来了但 done 不来」）
        fun handleEvent(raw: String): Boolean {
            val data = raw.trim()
            if (data == "[DONE]") return true
            if (data.isEmpty()) return false
            val obj = runCatching { JSONObject(data) }.getOrNull() ?: return false
            if (obj.has("error")) {
                val err = obj.optJSONObject("error")
                throw ChatException("服务端返回错误：${(err?.optString("message") ?: obj.optString("error")).take(300)}")
            }
            val choice = obj.optJSONArray("choices")?.optJSONObject(0) ?: return false
            val delta = choice.optJSONObject("delta")
            val piece = textOf(delta, "content")
            if (piece.isNotEmpty()) {
                content.append(piece)
                onDelta(piece)
            }
            val thought = textOf(delta, "reasoning_content")
            if (thought.isNotEmpty()) reasoning.append(thought)
            return false
        }

        fun feed(line: String): Boolean {
            when {
                line.isBlank() -> {
                    if (dataLines.isNotEmpty()) {
                        val done = handleEvent(dataLines.toString())
                        dataLines.setLength(0)
                        if (done) return true
                    }
                }

                line.startsWith("data:") -> {
                    if (dataLines.isNotEmpty()) dataLines.append('\n')
                    dataLines.append(line.removePrefix("data:").trimStart())
                }
            }
            return false
        }

        if (!feed(firstLine)) {
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (feed(line)) break
            }
        }
        if (dataLines.isNotEmpty()) handleEvent(dataLines.toString())

        return finishSse(content.toString(), reasoning.toString(), onDelta)
    }

    private fun finishSse(content: String, reasoning: String, onDelta: (String) -> Unit): String {
        if (content.isNotBlank()) return content
        if (reasoning.isNotBlank()) {
            onDelta(reasoning)
            return reasoning
        }
        throw ChatException("模型返回为空，请重试。")
    }

    private fun readPlain(rest: String, firstLine: String, onDelta: (String) -> Unit): String {
        val body = firstLine + rest
        val obj = runCatching { JSONObject(body) }.getOrNull()
            ?: throw ChatException("返回内容不是合法 JSON：${body.take(300)}")
        if (obj.has("error")) {
            val err = obj.optJSONObject("error")
            throw ChatException("服务端返回错误：${(err?.optString("message") ?: obj.optString("error")).take(300)}")
        }
        val message = obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            ?: throw ChatException("返回里没有 choices：${body.take(300)}")
        val content = textOf(message, "content")
        if (content.isNotBlank()) {
            onDelta(content)
            return content
        }
        val reasoning = textOf(message, "reasoning_content")
        if (reasoning.isNotBlank()) {
            onDelta(reasoning)
            return reasoning
        }
        throw ChatException("模型返回为空，请重试。")
    }

    /**
     * 取 JSON 里的文本字段：缺失、显式 null、非字符串都当空串。
     *
     * 不能用 `optString`：Android 自带的 org.json 对 `"content": null` 会返回字面量 `"null"`，
     * 思考型模型每个只带 reasoning_content 的分片都是 `"content": null`，累加起来就是满屏 `null`。
     */
    private fun textOf(obj: JSONObject?, key: String): String {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return ""
        return obj.opt(key) as? String ?: ""
    }

    companion object {
        /** 服务端拒绝联网搜索参数时的报错关键字。 */
        private val SEARCH_HINTS =
            listOf("enable_search", "search_options", "search_strategy", "web_search", "search")

        private const val RESPONSES_CONNECT_SECONDS = 15L
        private const val RESPONSES_READ_SECONDS = 60L

        private const val CONNECT_TIMEOUT_SECONDS = 20L
        private const val READ_TIMEOUT_SECONDS = 120L
        private const val WRITE_TIMEOUT_SECONDS = 20L
    }
}
