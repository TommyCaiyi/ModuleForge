package com.moduleforge.app.llm

import org.json.JSONArray
import org.json.JSONObject

/** 一张准备发给大模型的图片：已压到合理分辨率与体积，并完成 base64 编码。 */
data class ImagePayload(
    val mime: String,
    val base64: String,
    val width: Int = 0,
    val height: Int = 0,
) {
    val dataUrl: String get() = "data:$mime;base64,$base64"

    /** 解码后的近似字节数，用于体积校验与提示。 */
    val approxBytes: Int get() = base64.length * 3 / 4
}

/** 图片输入的统一限制，UI 提示与原生校验共用同一组常量。 */
object ImageLimits {
    const val MAX_IMAGES = 4

    /** 单张原图上限，超过直接拒绝，避免把超大文件读进内存。 */
    const val MAX_INPUT_BYTES = 10 * 1024 * 1024

    /** 压缩后的长边上限。 */
    const val MAX_EDGE_PX = 1024

    const val JPEG_QUALITY = 82

    /** 压缩后单张上限，base64 后约 0.9MB。 */
    const val MAX_ENCODED_BYTES = 700 * 1024

    /** 页面通过桥传入的 data URL 字符上限（解码前）。 */
    const val MAX_DATA_URL_CHARS = 1_000_000

    val MIME_TYPES = setOf(
        "image/jpeg",
        "image/jpg",
        "image/png",
        "image/webp",
        "image/gif",
        "image/bmp",
        "image/heic",
        "image/heif",
    )

    fun isSupportedMime(mime: String): Boolean = mime.trim().lowercase() in MIME_TYPES
}

/** 图片读取/压缩/编码失败，message 可直接展示。 */
class ImageInputException(message: String) : Exception(message)

/**
 * OpenAI 兼容的多模态消息构造。
 *
 * 文本请求保持 `content` 为字符串（与旧版完全一致）；
 * 带图片时改成数组：[{type:text,text:...}, {type:image_url,image_url:{url:data:...}}]。
 */
object VisionMessages {

    fun userContent(text: String, images: List<ImagePayload>): Any {
        if (images.isEmpty()) return text
        return JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", text))
            images.forEach { put(imagePart(it)) }
        }
    }

    fun imagePart(payload: ImagePayload): JSONObject = JSONObject().apply {
        put("type", "image_url")
        put("image_url", JSONObject().put("url", payload.dataUrl))
    }

    /** 请求里是否已经带有图片内容。 */
    fun hasImage(messages: JSONArray): Boolean {
        for (i in 0 until messages.length()) {
            val content = messages.optJSONObject(i)?.opt("content") as? JSONArray ?: continue
            for (j in 0 until content.length()) {
                if (content.optJSONObject(j)?.optString("type") == "image_url") return true
            }
        }
        return false
    }

    private val IMAGE_REJECT_HINTS = listOf(
        "image_url",
        "image input",
        "input image",
        "unsupported image",
        "invalid image",
        "image format",
        "image size",
        "multimodal",
        "multi-modal",
        "vision",
        "图片",
        "多模态",
    )

    /**
     * 判断 400/415 响应是否在说「不支持图片」。
     * 只在请求确实带图时使用，避免把普通参数错误误判成多模态问题。
     */
    fun indicatesImageRejection(body: String): Boolean {
        val lower = body.lowercase()
        return IMAGE_REJECT_HINTS.any { lower.contains(it) }
    }

    /** 图片被拒时给用户的明确提示，与网络错误、鉴权错误区分开。 */
    fun imageUnsupportedMessage(model: String, body: String, limit: Int = 300): String =
        buildString {
            append("当前模型「")
            append(model.ifBlank { "未知模型" })
            append("」不支持图片输入（多模态）。")
            append("\n可在「设置」里换用 qwen-vl-plus、qwen2.5-vl-72b-instruct 等视觉模型，或去掉图片后重试。")
            if (body.isNotBlank()) {
                append("\n响应片段：")
                append(body.take(limit))
            }
        }
}

/**
 * 页面经 `window.native.ai()` 传进来的消息校验。
 *
 * 只接受 system/user/assistant 三种角色；content 可以是字符串，
 * 也可以是 OpenAI 多模态数组（text / image_url），图片必须是 data URL，
 * 禁止 http(s) 外链——模块沙箱不允许页面直接访问网络，图片也必须走原生。
 */
object BridgeImages {

    fun sanitizeMessages(messages: JSONArray): JSONArray {
        val result = JSONArray()
        var imageCount = 0
        for (i in 0 until messages.length()) {
            val item = messages.optJSONObject(i)
                ?: throw ChatException("messages[$i] 不是合法对象。")
            val role = item.optString("role").ifBlank { "user" }
            if (role !in setOf("system", "user", "assistant")) {
                throw ChatException("不支持的消息角色：$role（仅支持 system / user / assistant）。")
            }
            val content = item.opt("content")
            val normalized = when (content) {
                is String -> content
                is JSONArray -> {
                    val parts = JSONArray()
                    for (j in 0 until content.length()) {
                        val part = content.optJSONObject(j)
                            ?: throw ChatException("messages[$i].content[$j] 不是合法对象。")
                        when (part.optString("type")) {
                            "text" -> parts.put(
                                JSONObject().put("type", "text")
                                    .put("text", part.optString("text"))
                            )

                            "image_url" -> {
                                imageCount++
                                if (imageCount > ImageLimits.MAX_IMAGES) {
                                    throw ChatException("一次最多传 ${ImageLimits.MAX_IMAGES} 张图片。")
                                }
                                val url = when (val raw = part.opt("image_url")) {
                                    is JSONObject -> raw.optString("url")
                                    is String -> raw
                                    else -> ""
                                }
                                parts.put(
                                    JSONObject().put("type", "image_url")
                                        .put("image_url", JSONObject().put("url", validImageUrl(url)))
                                )
                            }

                            else -> throw ChatException(
                                "不支持的 content 片段类型：${part.optString("type").ifBlank { "空" }}（仅支持 text / image_url）。"
                            )
                        }
                    }
                    parts
                }

                null -> ""
                else -> throw ChatException("messages[$i].content 必须是字符串或数组。")
            }
            result.put(JSONObject().put("role", role).put("content", normalized))
        }
        if (result.length() == 0) throw ChatException("messages 不能为空。")
        return result
    }

    private fun validImageUrl(url: String): String {
        val text = url.trim()
        if (text.isEmpty()) throw ChatException("图片地址不能为空。")
        if (!text.startsWith("data:image/", ignoreCase = true)) {
            throw ChatException("图片只支持 data URL（data:image/...;base64,...），模块内不能使用网络图片。")
        }
        if (text.length > ImageLimits.MAX_DATA_URL_CHARS) {
            throw ChatException(
                "图片过大（超过 ${ImageLimits.MAX_DATA_URL_CHARS / 1000}KB 的 data URL），请先压缩后再传。"
            )
        }
        return text
    }
}
