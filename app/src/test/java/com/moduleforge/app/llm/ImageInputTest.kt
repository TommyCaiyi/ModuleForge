package com.moduleforge.app.llm

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageInputTest {

    private val payload = ImagePayload(
        mime = "image/jpeg",
        base64 = "QUJD",
        width = 100,
        height = 80,
    )

    @Test
    fun `user content stays a plain string without images`() {
        val content = VisionMessages.userContent("做一个番茄钟", emptyList())
        assertTrue(content is String)
        assertEquals("做一个番茄钟", content)
    }

    @Test
    fun `user content becomes multimodal array with images`() {
        val content = VisionMessages.userContent("参考这张截图", listOf(payload)) as JSONArray
        assertEquals(2, content.length())
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertEquals("参考这张截图", content.getJSONObject(0).getString("text"))
        val image = content.getJSONObject(1)
        assertEquals("image_url", image.getString("type"))
        assertEquals(
            "data:image/jpeg;base64,QUJD",
            image.getJSONObject("image_url").getString("url"),
        )
        assertEquals("data:image/jpeg;base64,QUJD", payload.dataUrl)
    }

    @Test
    fun `image rejection hints are recognized`() {
        assertTrue(VisionMessages.indicatesImageRejection("The model does not support image input."))
        assertTrue(VisionMessages.indicatesImageRejection("""{"error":"invalid image_url"}"""))
        assertTrue(VisionMessages.indicatesImageRejection("该模型不支持多模态输入"))
        assertFalse(VisionMessages.indicatesImageRejection("""{"error":"unsupported response_format"}"""))
        assertFalse(VisionMessages.indicatesImageRejection("""{"error":"invalid_api_key"}"""))
    }

    @Test
    fun `image rejection message names model and suggests vision models`() {
        val message = VisionMessages.imageUnsupportedMessage("deepseek-v4.1-flash", "not support image")
        assertTrue(message.contains("deepseek-v4.1-flash"))
        assertTrue(message.contains("不支持图片输入"))
        assertTrue(message.contains("qwen-vl-plus"))
        assertTrue(message.contains("not support image"))
    }

    @Test
    fun `bridge keeps text and image parts`() {
        val messages = JSONArray().put(
            JSONObject().put("role", "user").put(
                "content",
                JSONArray()
                    .put(JSONObject().put("type", "text").put("text", "图里是什么"))
                    .put(
                        JSONObject().put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/png;base64,QUJD"))
                    ),
            )
        )

        val sanitized = BridgeImages.sanitizeMessages(messages)
        val content = sanitized.getJSONObject(0).getJSONArray("content")
        assertEquals(2, content.length())
        assertEquals("图里是什么", content.getJSONObject(0).getString("text"))
        assertEquals(
            "data:image/png;base64,QUJD",
            content.getJSONObject(1).getJSONObject("image_url").getString("url"),
        )
        assertTrue(VisionMessages.hasImage(sanitized))
    }

    @Test
    fun `bridge keeps plain string content`() {
        val messages = JSONArray().put(
            JSONObject().put("role", "user").put("content", "你好")
        )
        val sanitized = BridgeImages.sanitizeMessages(messages)
        assertEquals("你好", sanitized.getJSONObject(0).getString("content"))
        assertFalse(VisionMessages.hasImage(sanitized))
    }

    @Test
    fun `bridge rejects network image urls`() {
        val messages = JSONArray().put(
            JSONObject().put("role", "user").put(
                "content",
                JSONArray().put(
                    JSONObject().put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "https://example.com/a.png"))
                ),
            )
        )
        val error = runCatching { BridgeImages.sanitizeMessages(messages) }.exceptionOrNull()
        assertTrue(error is ChatException)
        assertTrue(error!!.message.orEmpty().contains("data URL"))
    }

    @Test
    fun `bridge rejects more than four images`() {
        val parts = JSONArray()
        repeat(5) {
            parts.put(
                JSONObject().put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/png;base64,QUJD"))
            )
        }
        val messages = JSONArray().put(
            JSONObject().put("role", "user").put("content", parts)
        )
        val error = runCatching { BridgeImages.sanitizeMessages(messages) }.exceptionOrNull()
        assertTrue(error is ChatException)
        assertTrue(error!!.message.orEmpty().contains("最多"))
    }

    @Test
    fun `bridge rejects unknown content part`() {
        val messages = JSONArray().put(
            JSONObject().put("role", "user").put(
                "content",
                JSONArray().put(JSONObject().put("type", "audio").put("data", "...")),
            )
        )
        val error = runCatching { BridgeImages.sanitizeMessages(messages) }.exceptionOrNull()
        assertTrue(error is ChatException)
        assertTrue(error!!.message.orEmpty().contains("text / image_url"))
    }

    @Test
    fun `bridge rejects unsupported role`() {
        val messages = JSONArray().put(JSONObject().put("role", "tool").put("content", "x"))
        val error = runCatching { BridgeImages.sanitizeMessages(messages) }.exceptionOrNull()
        assertTrue(error is ChatException)
        assertTrue(error!!.message.orEmpty().contains("system"))
    }
}
