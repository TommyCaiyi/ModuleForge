package com.moduleforge.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 上一次生成的愿望推荐。
 *
 * [dayKey] 是本地日期（yyyy-MM-dd），[slotKey] 是时段（如 AFTERNOON），
 * 只有同一天、同一时段内才复用，跨天或跨时段都要重新生成。
 */
data class CachedRecommendation(
    val suggestions: List<String>,
    val createdAt: Long,
    val dayKey: String,
    val slotKey: String,
    val fromAi: Boolean,
    val notice: String? = null,
) {
    fun isFresh(dayKey: String, slotKey: String): Boolean =
        suggestions.isNotEmpty() && this.dayKey == dayKey && this.slotKey == slotKey
}

/** 推荐结果的本地缓存，与愿望历史放在同一私有目录。 */
class RecommendationCache(context: Context) {

    private val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
    private val file = File(dir, FILE_NAME)
    private val json = AtomicJsonFile(file)
    private val attemptFile = File(dir, ATTEMPT_FILE_NAME)
    private val attemptJson = AtomicJsonFile(attemptFile)

    /**
     * 上一次真正发起推荐请求的时间（毫秒）；从未请求过返回 0。
     * 单独存一个文件：请求失败时没有可缓存的推荐，但节流仍然要生效。
     */
    fun lastAttemptAt(): Long {
        val raw = when (val read = attemptJson.read { text -> runCatching { JSONObject(text) }.isSuccess }) {
            is AtomicJsonFile.Read.Ok -> read.text
            else -> return 0L
        }
        return runCatching { JSONObject(raw).optLong("lastAttemptAt", 0L) }.getOrDefault(0L)
    }

    fun markAttempt(at: Long) {
        runCatching { attemptJson.write(JSONObject().put("lastAttemptAt", at).toString()) }
    }

    fun load(): CachedRecommendation? {
        val raw = when (val read = json.read { text -> runCatching { JSONObject(text) }.isSuccess }) {
            is AtomicJsonFile.Read.Ok -> read.text
            else -> return null
        }
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val array = obj.optJSONArray("suggestions") ?: return null
        val items = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            val text = array.optString(i).trim()
            if (text.isNotEmpty()) items.add(text)
        }
        val dayKey = obj.optString("dayKey")
        val slotKey = obj.optString("slotKey")
        if (items.isEmpty() || dayKey.isBlank() || slotKey.isBlank()) return null
        return CachedRecommendation(
            suggestions = items,
            createdAt = obj.optLong("createdAt", 0L),
            dayKey = dayKey,
            slotKey = slotKey,
            fromAi = obj.optBoolean("fromAi", false),
            notice = obj.optString("notice").takeIf { it.isNotBlank() },
        )
    }

    /** 只缓存真正来自模型的推荐；本地兜底或失败结果不落盘，避免覆盖同段已成功的推荐。 */
    fun save(value: CachedRecommendation) {
        if (!value.fromAi || value.suggestions.isEmpty()) return
        val array = JSONArray()
        value.suggestions.forEach { array.put(it) }
        val tmp = JSONObject().apply {
            put("suggestions", array)
            put("createdAt", value.createdAt)
            put("dayKey", value.dayKey)
            put("slotKey", value.slotKey)
            put("fromAi", value.fromAi)
            value.notice?.let { put("notice", it) }
        }
        json.write(tmp.toString())
    }

    fun clear() {
        file.delete()
    }

    private companion object {
        const val DIR_NAME = "wish"
        const val FILE_NAME = "recommendation.json"
        const val ATTEMPT_FILE_NAME = "recommendation-attempt.json"
    }
}
