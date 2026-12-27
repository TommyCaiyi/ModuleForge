package com.moduleforge.app.llm

import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.data.WishEntry
import com.moduleforge.app.data.WishOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** 一天中的时段，用于把当前小时映射成可读上下文与本地兜底建议。 */
enum class TimeSlot(val label: String, val habit: String) {
    LATE_NIGHT("凌晨（00:00-04:59）", "深夜通常该休息了，适合助眠、复盘或安排明天"),
    EARLY_MORNING("清晨（05:00-07:59）", "清晨适合唤醒身体、早餐与出门准备"),
    MORNING("上午（08:00-10:59）", "上午精力集中，适合工作、学习与推进待办"),
    NOON("中午（11:00-12:59）", "中午适合午餐、午休与短暂放松"),
    AFTERNOON("下午（13:00-16:59）", "下午容易疲倦，适合提神、推进待办与下午茶"),
    EVENING("傍晚（17:00-18:59）", "傍晚下班或放学，适合晚餐、通勤与放松"),
    NIGHT("晚上（19:00-23:59）", "晚上适合复盘、家务、娱乐与睡前准备");

    companion object {
        fun fromHour(hour: Int): TimeSlot = when (hour) {
            in 0..4 -> LATE_NIGHT
            in 5..7 -> EARLY_MORNING
            in 8..10 -> MORNING
            in 11..12 -> NOON
            in 13..16 -> AFTERNOON
            in 17..18 -> EVENING
            else -> NIGHT
        }
    }
}

/** 四季，用于提示当下生活习惯上的差异。 */
enum class Season(val label: String, val habit: String) {
    SPRING("春季", "春季昼夜温差大，适合踏青、换季收纳与花粉防护"),
    SUMMER("夏季", "夏季炎热、昼长夜短，注意防晒补水与午后避暑"),
    AUTUMN("秋季", "秋季干燥、早晚转凉，注意润燥补水与户外散步"),
    WINTER("冬季", "冬季寒冷、昼短夜长，注意保暖、室内活动与早睡");

    companion object {
        fun fromMonth(month: Int): Season = when (month) {
            in 3..5 -> SPRING
            in 6..8 -> SUMMER
            in 9..11 -> AUTUMN
            else -> WINTER
        }
    }
}

/**
 * 推荐时使用的「当下」上下文：本地时间、星期、是否工作日、季节与时段。
 *
 * 工作日按周一至周五计算，不含法定节假日调休（App 没有日历数据）。
 */
data class WishContext(
    val now: LocalDateTime,
    val slot: TimeSlot,
    val season: Season,
    val weekday: Int,
    val isWorkday: Boolean,
    val dayKey: String,
    val slotKey: String,
) {
    val hour: Int get() = now.hour
    val minute: Int get() = now.minute

    val weekdayLabel: String
        get() = WEEKDAY_LABELS[(weekday - 1).coerceIn(0, 6)]

    val dayTypeLabel: String get() = if (isWorkday) "工作日" else "周末"

    fun describe(): String = buildString {
        append("当前本地时间：")
        append(now.format(TIME_FORMAT))
        append("（")
        append(slot.label)
        append("）\n星期：")
        append(weekdayLabel)
        append("（")
        append(dayTypeLabel)
        append("）\n季节：")
        append(season.label)
        append("\n时段习惯：")
        append(slot.habit)
        append("\n季节习惯：")
        append(season.habit)
        append("\n")
        append(
            if (isWorkday) {
                "今天是工作日，推荐偏工作、学习与效率类的小工具。"
            } else {
                "今天是周末，推荐偏休闲、家务、出行与兴趣类的小工具。"
            }
        )
    }

    companion object {
        private val TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private val DATE_KEY_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        private val WEEKDAY_LABELS = arrayOf(
            "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日",
        )

        fun from(now: LocalDateTime = LocalDateTime.now()): WishContext {
            val weekday = now.dayOfWeek.value
            val slot = TimeSlot.fromHour(now.hour)
            return WishContext(
                now = now,
                slot = slot,
                season = Season.fromMonth(now.monthValue),
                weekday = weekday,
                isWorkday = weekday <= DayOfWeek.FRIDAY.value,
                dayKey = now.format(DATE_KEY_FORMAT),
                slotKey = slot.name,
            )
        }
    }
}

/** 一条推荐结果，[fromAi] 为 false 时表示用了本地时段模板兜底。 */
data class RecommendationResult(
    val suggestions: List<String>,
    val fromAi: Boolean,
    val notice: String? = null,
)

/**
 * 本地兜底模板：大模型不可用、未配置 Key 或还没有历史时，按当前时段、工作日/周末与季节
 * 给出 1-3 条第一人称需要短句，保证首页推荐卡片不会空白。
 */
object LocalWishTemplates {

    fun forContext(context: WishContext): List<String> {
        val lead = if (context.isWorkday) {
            when (context.slot) {
                TimeSlot.LATE_NIGHT -> "想快点入睡，明早别起不来"
                TimeSlot.EARLY_MORNING -> "想确认出门前东西都带齐了"
                TimeSlot.MORNING -> "想安排一下今天要做的工作"
                TimeSlot.NOON -> "想提醒自己午休别睡过头"
                TimeSlot.AFTERNOON -> "想让自己下午更专注一点"
                TimeSlot.EVENING -> "想记住下班路上要办的事"
                TimeSlot.NIGHT -> "想复盘今天的工作，列好明天三件事"
            }
        } else {
            when (context.slot) {
                TimeSlot.LATE_NIGHT -> "想周末睡个够，好好补补觉"
                TimeSlot.EARLY_MORNING -> "想找点周末早餐的灵感"
                TimeSlot.MORNING -> "想安排周末出门要带的东西"
                TimeSlot.NOON -> "想决定周末中午吃什么"
                TimeSlot.AFTERNOON -> "想找几部周末下午看的电影"
                TimeSlot.EVENING -> "想安排周末晚上的聚会"
                TimeSlot.NIGHT -> "想简单回顾一下这个周末"
            }
        }
        val daily = when (context.slot) {
            TimeSlot.LATE_NIGHT -> "想听点白噪音帮助入睡"
            TimeSlot.EARLY_MORNING -> "想知道今天天气和该穿什么"
            TimeSlot.MORNING -> "想提醒自己多喝水、别久坐"
            TimeSlot.NOON -> "想记下今天中午花了多少钱"
            TimeSlot.AFTERNOON -> "想看看今天还剩多少事没做"
            TimeSlot.EVENING -> "想决定晚饭吃什么"
            TimeSlot.NIGHT -> "想打卡今天的习惯"
        }
        val seasonal = when (context.season) {
            Season.SPRING -> "想留意春季过敏和天气变化"
            Season.SUMMER -> "想提醒自己夏天注意防晒补水"
            Season.AUTUMN -> "想提醒自己秋天多喝水"
            Season.WINTER -> "想找点适合冬天的热饮"
        }
        return listOf(lead, daily, seasonal).distinct().take(3)
    }
}

/**
 * 「愿望推荐」：根据用户历史与当前时间单独发一次大模型请求，猜测用户此刻想做什么。
 *
 * 与生成/匹配共用同一套 Base URL、模型与 API Key，但提示词、请求参数和解析都独立，
 * 不启用联网搜索（推荐依据是用户自己的历史与作息，不需要检索网页），也不影响原有生成流程。
 * 任何失败（未配置、无历史、超时、HTTP 错误、解析为空）都回退到 [LocalWishTemplates]，
 * 并通过 [RecommendationResult.notice] 告诉用户为什么看到的是本地建议。
 */
open class WishAdvisor {

    private val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    open suspend fun recommend(
        settings: LlmSettings,
        history: List<WishEntry>,
        context: WishContext = WishContext.from(),
    ): RecommendationResult = withContext(Dispatchers.IO) {
        val fallback = LocalWishTemplates.forContext(context)
        if (settings.apiKey.isBlank()) {
            return@withContext RecommendationResult(
                suggestions = fallback,
                fromAi = false,
                notice = "未配置 API Key，先按当前时段给你几条本地建议。",
            )
        }
        if (history.isEmpty()) {
            return@withContext RecommendationResult(
                suggestions = fallback,
                fromAi = false,
                notice = "还没有愿望记录，先按当前时段给你几条本地建议。",
            )
        }
        try {
            val raw = withTimeout(RECOMMEND_TIMEOUT_MS) {
                request(settings, buildMessages(context, history))
            }
            var suggestions = parseSuggestions(raw)
            if (suggestions.isEmpty()) {
                // 解析不出结果时再要一次，明确要求只输出 JSON（不依赖 response_format）
                val retry = withTimeout(RECOMMEND_TIMEOUT_MS) {
                    request(settings, withJsonNudge(buildMessages(context, history)))
                }
                suggestions = parseSuggestions(retry)
            }
            if (suggestions.isEmpty()) {
                RecommendationResult(
                    suggestions = fallback,
                    fromAi = false,
                    notice = "推荐结果为空或格式不符，已用本地建议代替。",
                )
            } else {
                RecommendationResult(suggestions = suggestions, fromAi = true, notice = null)
            }
        } catch (e: TimeoutCancellationException) {
            RecommendationResult(
                suggestions = fallback,
                fromAi = false,
                notice = "推荐请求超时，已用本地建议代替。",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RecommendationResult(
                suggestions = fallback,
                fromAi = false,
                notice = "推荐暂时不可用，已用本地建议代替：${briefReason(e)}",
            )
        }
    }

    /** 供单测直接检查提示词内容。 */
    internal fun buildMessages(context: WishContext, history: List<WishEntry>): JSONArray {
        val system = """
            你是「愿望魔方」的推荐助手。用户会在首页用一句愿望描述自己当下的需要。
            请根据用户的愿望历史与当前时间，推测他此刻想做什么，给出 1-3 条第一人称、生活化的需要短句。

            要求：
            1. 每条都以「想」开头，是用户自己的需要，例如「想记录今天的花销」「想找一部周末晚上看的电影」，12-30 个汉字。
            2. 必须结合当前时段、星期与是否工作日、季节和作息习惯，不要泛泛而谈。
            3. 优先参考用户近期与高频愿望的偏好，但不要照抄，要给出当下更合适的具体需要。
            4. 禁止出现「魔方」「模块」「应用」「工具」「页面」这类产物词，也不要写「做一个」。
            5. 不要问问题，不要解释，不要输出 Markdown 代码块。
            输出必须是唯一的 JSON 对象，结构为：{"suggestions":["需要1","需要2","需要3"]}
        """.trimIndent()

        val user = buildString {
            appendLine(context.describe())
            appendLine()
            appendLine("用户最近的愿望（最多 10 条，按时间先后）：")
            val recent = recentHistory(history)
            if (recent.isEmpty()) {
                appendLine("（暂无）")
            } else {
                recent.forEach { entry ->
                    append("- ")
                    append(entryTime(entry.createdAt))
                    append("｜")
                    append(outcomeLabel(entry.outcome))
                    append("｜")
                    append(entry.text)
                    appendLine()
                }
            }
            appendLine()
            appendLine("用户反复提交的愿望（高频，最多 5 条）：")
            val frequent = frequentHistory(history)
            if (frequent.isEmpty()) {
                appendLine("（暂无重复提交）")
            } else {
                frequent.forEach { (text, count) ->
                    append("- ")
                    append(count)
                    append(" 次｜")
                    append(text)
                    appendLine()
                }
            }
            appendLine()
            append("请推测用户此刻想做什么，按约定输出 1-3 条第一人称需要短句的 JSON。")
        }

        return JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "system")
                    put("content", system)
                }
            )
            put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", user)
                }
            )
        }
    }

    /** 解析模型输出：优先 JSON（可带 Markdown 围栏），否则退化为逐行短句。 */
    internal fun parseSuggestions(raw: String): List<String> {
        // 容错：去代码围栏、去前后说明，再按首尾大括号截取
        val text = stripFence(raw).trim()
        if (text.isEmpty()) return emptyList()

        val json = extractJson(text)
        if (json != null) {
            val array = runCatching {
                if (json.startsWith("[")) {
                    JSONArray(json)
                } else {
                    val obj = JSONObject(json)
                    obj.optJSONArray("suggestions")
                        ?: obj.optJSONArray("items")
                        ?: obj.optJSONArray("wishes")
                        ?: obj.optJSONArray("recommendations")
                }
            }.getOrNull()
            if (array != null) {
                // 已经是约定的 JSON 结构：即使为空也直接返回，不再把整段 JSON 当短句解析
                return (0 until array.length())
                    .mapNotNull { cleanSuggestion(array.optString(it)) }
                    .distinct()
                    .take(MAX_SUGGESTIONS)
            }
        }

        // 模型没按 JSON 输出时，按行取可执行的短句，避免整条推荐直接作废
        return text.lineSequence()
            .mapNotNull { cleanSuggestion(it) }
            .distinct()
            .take(MAX_SUGGESTIONS)
            .toList()
    }

    /** 去掉 ```json 围栏与前后说明，只保留最外层 JSON 片段（首大括号到末大括号）。 */
    private fun stripFence(raw: String): String {
        var text = raw.trim()
        if (text.startsWith("```")) {
            text = text.removePrefix("```")
            if (text.startsWith("json", ignoreCase = true)) text = text.drop(4)
            text = text.removeSuffix("```").trim()
        }
        val objStart = text.indexOf('{')
        val arrStart = text.indexOf('[')
        val start = when {
            objStart < 0 -> arrStart
            arrStart < 0 -> objStart
            else -> minOf(objStart, arrStart)
        }
        if (start < 0) return text
        val close = if (text[start] == '[') ']' else '}'
        val end = text.lastIndexOf(close)
        return if (end > start) text.substring(start, end + 1) else text.substring(start)
    }

    private fun cleanSuggestion(raw: String): String? {        var text = raw.trim()
        if (text.isEmpty()) return null
        text = text.removePrefix("-").removePrefix("•").trim()
        text = text.replace(Regex("^\\d+[.、)]\\s*"), "")
        text = text.trim().trim('"', '\'', '“', '”', '「', '」')
        if (text.length !in MIN_SUGGESTION_LENGTH..MAX_SUGGESTION_LENGTH) return null
        return text
    }

    private fun recentHistory(history: List<WishEntry>): List<WishEntry> =
        history.sortedByDescending { it.createdAt }
            .distinctBy { it.text.trim() }
            .take(RECENT_LIMIT)
            .sortedBy { it.createdAt }

    private fun frequentHistory(history: List<WishEntry>): List<Pair<String, Int>> {
        val counts = history
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }
            .eachCount()
        return counts.entries
            .filter { it.value >= 2 }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(FREQUENT_LIMIT)
            .map { it.key to it.value }
    }

    private fun entryTime(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis)
            .atZone(ZoneId.systemDefault())
            .format(ENTRY_TIME_FORMAT)

    private fun outcomeLabel(outcome: WishOutcome): String = when (outcome) {
        WishOutcome.PENDING -> "进行中"
        WishOutcome.SUCCESS -> "已生成"
        WishOutcome.MATCHED -> "命中已有魔方"
        WishOutcome.FAILED -> "生成失败"
    }

    private fun briefReason(e: Exception): String {
        val reason = e.message?.replace('\n', ' ')?.trim().orEmpty()
        return when {
            reason.isEmpty() -> e.javaClass.simpleName
            // 保留服务端状态码与错误体，便于定位，不再只给一句笼统提示
            else -> reason.take(200)
        }
    }

    // ---------------------------------------------------------------- request

    private class ApiHttpException(val code: Int, val body: String) :
        Exception("HTTP $code: $body")

    private fun request(settings: LlmSettings, messages: JSONArray): String {
        val payload = JSONObject().apply {
            put("model", settings.model)
            put("messages", messages)
            put("stream", false)
            // 请求体不带 response_format / temperature：JSON 输出靠提示词约束 + 容错解析
        }
        val request = Request.Builder()
            .url(settings.endpoint)
            .addHeader("Authorization", "Bearer ${settings.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        val (code, body) = try {
            client.newCall(request).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        } catch (e: SocketTimeoutException) {
            throw Exception("请求超时", e)
        } catch (e: IOException) {
            throw Exception("网络请求失败：${e.message ?: "无法连接网络"}", e)
        }
        if (code !in 200..299) throw ApiHttpException(code, body)

        val json = JSONObject(body)
        val choice = json.optJSONArray("choices")?.optJSONObject(0)
        val message = choice?.optJSONObject("message")
        val content = message?.optString("content").orEmpty()
        val reasoning = message?.optString("reasoning_content").orEmpty()
        return content.ifBlank { reasoning }
    }

    /** 解析失败时补一句「只输出 JSON」再要一次。 */
    private fun withJsonNudge(messages: JSONArray): JSONArray = JSONArray().apply {
        for (i in 0 until messages.length()) put(messages.get(i))
        put(
            JSONObject().apply {
                put("role", "user")
                put("content", "上次输出无法解析。请只输出一个 JSON 对象，形如 {\"suggestions\":[\"想…\",\"想…\"]}，不要任何解释或代码块标记。")
            }
        )
    }

    /** 从可能带 Markdown 围栏或前后说明的文本里提取第一个 JSON 对象/数组。 */
    private fun extractJson(raw: String): String? {
        val text = raw.replace("\r\n", "\n")
        val objectStart = text.indexOf('{')
        val arrayStart = text.indexOf('[')
        val startsWithArray = arrayStart >= 0 && (objectStart < 0 || arrayStart < objectStart)
        val start = if (startsWithArray) arrayStart else objectStart
        if (start < 0) return null
        val open = text[start]
        val close = if (open == '[') ']' else '}'
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    private companion object {
        const val MAX_SUGGESTIONS = 3
        const val MIN_SUGGESTION_LENGTH = 4
        const val MAX_SUGGESTION_LENGTH = 40
        const val RECENT_LIMIT = 10
        const val FREQUENT_LIMIT = 5

        const val CONNECT_TIMEOUT_SECONDS = 15L
        const val READ_TIMEOUT_SECONDS = 25L
        const val WRITE_TIMEOUT_SECONDS = 15L
        const val RECOMMEND_TIMEOUT_MS = 25_000L

        val ENTRY_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

    }
}
