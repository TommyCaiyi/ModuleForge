package com.moduleforge.app.llm

import org.json.JSONObject

/**
 * DashScope 兼容模式的联网搜索档位。
 *
 * DashScope 的联网搜索是请求体顶层 `enable_search`；强制搜索需要额外的
 * `search_options.forced_search=true`，并非所有模型都支持。部分模型只接受
 * `enable_search`（是否搜索由模型自行决定），因此请求失败时要按档位逐级降级。
 */
enum class SearchMode {
    /** `enable_search=true` + `search_options.forced_search=true`，保证每次请求都检索。 */
    FORCED,

    /** 只带 `enable_search=true`，由模型决定是否检索。 */
    ENABLED,

    /** 完全不带联网搜索参数。 */
    OFF,
}

/** DashScope 联网搜索参数的统一构造、降级与提示文案。 */
object DashScopeSearch {

    fun apply(payload: JSONObject, mode: SearchMode) {
        when (mode) {
            SearchMode.FORCED -> {
                payload.put("enable_search", true)
                payload.put("search_options", JSONObject().put("forced_search", true))
            }

            SearchMode.ENABLED -> payload.put("enable_search", true)
            SearchMode.OFF -> Unit
        }
    }

    fun label(mode: SearchMode): String = when (mode) {
        SearchMode.FORCED -> "强制联网搜索（enable_search + forced_search）"
        SearchMode.ENABLED -> "联网搜索（enable_search，由模型决定是否检索）"
        SearchMode.OFF -> "不带联网搜索"
    }

    /** 服务端降级后的用户提示；强制搜索成功时没有提示。 */
    fun noticeFor(mode: SearchMode): String? = when (mode) {
        SearchMode.FORCED -> null
        SearchMode.ENABLED ->
            "当前模型不支持强制联网搜索，已降级为普通联网搜索（是否检索由模型决定）。"

        SearchMode.OFF ->
            "当前模型或服务端不支持联网搜索，本次未启用联网搜索。"
    }

    /**
     * 400 且报错指向搜索参数时，返回下一档；与搜索无关的 400 返回 null。
     */
    fun nextModeOnRejection(body: String, current: SearchMode): SearchMode? {
        val lower = body.lowercase()
        if (!lower.contains("search")) return null
        return when (current) {
            SearchMode.FORCED -> SearchMode.ENABLED
            SearchMode.ENABLED -> SearchMode.OFF
            SearchMode.OFF -> null
        }
    }
}
