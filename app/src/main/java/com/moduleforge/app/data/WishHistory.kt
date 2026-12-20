package com.moduleforge.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 一次许愿提交的结果：进行中、生成成功、命中已有模块、失败。 */
enum class WishOutcome {
    PENDING,
    SUCCESS,
    MATCHED,
    FAILED,
}

/** 首页的一次许愿记录。只保存文本、时间与结果，不包含图片或模块 HTML。 */
data class WishEntry(
    val id: String,
    val text: String,
    val createdAt: Long,
    val outcome: WishOutcome = WishOutcome.PENDING,
)

/**
 * 愿望提交历史，供「愿望推荐」分析近期与高频偏好。
 *
 * 每次在首页提交愿望都会先落一条 [WishOutcome.PENDING] 记录，流程结束后更新为
 * 成功 / 命中已有模块 / 失败；取消或中途离开则保留为进行中，仍代表用户提交过这个愿望。
 * 历史只保留最近 [MAX_ENTRIES] 条，避免文件无限增长。
 */
class WishHistoryStore(context: Context) {

    private val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
    private val file = File(dir, FILE_NAME)
    private val json = AtomicJsonFile(file)

    @Synchronized
    fun loadAll(): List<WishEntry> {
        val raw = when (val read = json.read { text -> runCatching { JSONArray(text) }.isSuccess }) {
            is AtomicJsonFile.Read.Ok -> read.text
            else -> return emptyList()
        }
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val result = ArrayList<WishEntry>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id")
            val text = obj.optString("text").trim()
            if (id.isBlank() || text.isBlank()) continue
            result.add(
                WishEntry(
                    id = id,
                    text = text,
                    createdAt = obj.optLong("createdAt", 0L),
                    outcome = outcomeOf(obj.optString("outcome")),
                )
            )
        }
        return result
    }

    /** 追加一条提交记录；调用方需保证 [text] 非空。 */
    @Synchronized
    fun append(
        text: String,
        at: Long = System.currentTimeMillis(),
        outcome: WishOutcome = WishOutcome.PENDING,
    ): WishEntry {
        val cleaned = text.trim().take(MAX_TEXT_LENGTH)
        require(cleaned.isNotBlank()) { "愿望文本不能为空" }
        val entry = WishEntry(
            id = UUID.randomUUID().toString(),
            text = cleaned,
            createdAt = at,
            outcome = outcome,
        )
        val list = (loadAll() + entry).takeLast(MAX_ENTRIES)
        save(list)
        return entry
    }

    /** 更新某次提交的结果；记录不存在时忽略。 */
    @Synchronized
    fun updateOutcome(id: String, outcome: WishOutcome) {
        val list = loadAll()
        if (list.none { it.id == id }) return
        save(list.map { if (it.id == id) it.copy(outcome = outcome) else it })
    }

    @Synchronized
    fun clear() {
        file.delete()
    }

    private fun save(entries: List<WishEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("text", entry.text)
                    put("createdAt", entry.createdAt)
                    put("outcome", entry.outcome.name)
                }
            )
        }
        json.write(array.toString())
    }

    private fun outcomeOf(raw: String): WishOutcome =
        WishOutcome.entries.firstOrNull { it.name == raw } ?: WishOutcome.PENDING

    companion object {
        const val MAX_ENTRIES = 200
        private const val MAX_TEXT_LENGTH = 500
        private const val DIR_NAME = "wish"
        private const val FILE_NAME = "history.json"
    }
}
