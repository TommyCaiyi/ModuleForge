package com.moduleforge.app.llm

import com.moduleforge.app.data.LlmSettings
import org.json.JSONArray
import org.json.JSONObject

/**
 * 联网搜索的协议选择。
 *
 * 百炼文档（https://docs.bailian.console.aliyun.com/zh/model-studio/web-search）的结论：
 * Chat Completions 的 `enable_search` 只对 Qwen / DeepSeek 生效，GLM 与 Kimi 系列
 * 只支持 Responses（或 Anthropic）协议下 `tools:[{"type":"web_search"}]`。
 * 所以优先用 Responses + web_search，被拒再退回 Chat Completions + enable_search，
 * 最后降级为不带搜索的普通请求。选择结果按 endpoint|model 缓存。
 */
enum class ApiProtocol(val label: String) {
    RESPONSES_WEB_SEARCH("Responses + web_search"),
    CHAT_ENABLE_SEARCH("Chat Completions + enable_search"),
    CHAT_PLAIN("不带联网搜索"),
    ;

    companion object {
        val order = listOf(RESPONSES_WEB_SEARCH, CHAT_ENABLE_SEARCH, CHAT_PLAIN)
    }
}

/**
 * 协议协商与请求构造。不按厂商域名或模型名前缀分支，只看服务端接受哪种形态。
 */
object ApiProtocols {

    private val cache = HashMap<String, ApiProtocol>()

    fun cacheKey(settings: LlmSettings): String = "${settings.endpoint}|${settings.model}"

    fun initial(settings: LlmSettings): ApiProtocol =
        cache[cacheKey(settings)] ?: ApiProtocol.RESPONSES_WEB_SEARCH

    fun next(current: ApiProtocol): ApiProtocol? {
        val index = ApiProtocol.order.indexOf(current)
        return ApiProtocol.order.getOrNull(index + 1)
    }

    fun remember(settings: LlmSettings, protocol: ApiProtocol) {
        cache[cacheKey(settings)] = protocol
    }

    fun reset() = cache.clear()

    /** Responses 端点：把 Chat Completions 的路径换成 `/responses`。 */
    fun responsesUrl(settings: LlmSettings): String =
        settings.endpoint.removeSuffix("/chat/completions") + "/responses"

    /**
     * Responses 请求体：`model` + `input` + `tools:[{"type":"web_search"}]`。
     * 官方示例：`client.responses.create(model=..., input='...', tools=[{"type":"web_search"}])`。
     */
    fun responsesPayload(
        settings: LlmSettings,
        messages: JSONArray,
        stream: Boolean = false,
    ): JSONObject = JSONObject().apply {
        put("model", settings.model)
        put("input", toResponsesInput(messages))
        put("tools", JSONArray().put(JSONObject().put("type", "web_search")))
        put("stream", stream)
    }

    /** 对话消息转 Responses 的 `input`（system/user 用 input_text，assistant 用 output_text）。 */
    internal fun toResponsesInput(messages: JSONArray): JSONArray = JSONArray().apply {
        for (i in 0 until messages.length()) {
            val message = messages.optJSONObject(i) ?: continue
            val role = message.optString("role")
            val text = message.optString("content")
            if (text.isBlank()) continue
            put(
                JSONObject().apply {
                    put("role", role)
                    put(
                        "content",
                        JSONArray().put(
                            JSONObject().apply {
                                put("type", if (role == "assistant") "output_text" else "input_text")
                                put("text", text)
                            }
                        ),
                    )
                }
            )
        }
    }

    /**
     * 从 Responses 响应体取正文：`output_text` 优先，否则拼接 `output[].content[].text`。
     */
    fun responsesText(body: String): String? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        json.optString("output_text").takeIf { it.isNotBlank() }?.let { return it }
        val output = json.optJSONArray("output") ?: return null
        val text = StringBuilder()
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            if (item.optString("type") != "message") continue
            val content = item.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.optJSONObject(j) ?: continue
                val value = part.optString("text")
                if (value.isNotBlank()) text.append(value)
            }
        }
        return text.toString().ifBlank { null }
    }

    /** Chat Completions 的搜索字段：enable_search + search_options.search_strategy。 */
    fun chatSearchPayload(payload: JSONObject) {
        payload.put("enable_search", true)
        payload.put(
            "search_options",
            JSONObject().apply {
                put("search_strategy", "max")
                put("forced_search", true)
            },
        )
    }

    /** 搜索不可用时的提示，带真实原因（HTTP 状态 + 响应片段）。 */
    fun notice(protocol: ApiProtocol, rejection: String?): String? =
        when {
            protocol != ApiProtocol.CHAT_PLAIN -> null
            rejection != null -> "联网搜索不可用，已改为普通生成：$rejection"
            else -> "当前服务端不支持联网搜索，本次为普通生成。"
        }
}
