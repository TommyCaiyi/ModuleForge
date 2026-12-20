package com.moduleforge.app.llm

import com.moduleforge.app.data.CachedRecommendation
import com.moduleforge.app.data.WishEntry
import com.moduleforge.app.data.WishOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class WishAdvisorTest {

    private val now = LocalDateTime.of(2026, 12, 17, 14, 32)
    private val context = WishContext.from(now)

    private fun epoch(value: LocalDateTime): Long =
        value.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val history = listOf(
        WishEntry("a", "做一个喝水提醒", epoch(now.minusDays(1)), WishOutcome.SUCCESS),
        WishEntry("b", "做一个喝水提醒", epoch(now.minusDays(2)), WishOutcome.FAILED),
        WishEntry("c", "做一个周末电影清单", epoch(now.minusDays(3)), WishOutcome.MATCHED),
    )

    private fun promptText(): String {
        val messages = WishAdvisor().buildMessages(context, history)
        return (0 until messages.length())
            .joinToString("\n") { messages.getJSONObject(it).getString("content") }
    }

    @Test
    fun `context derives weekday workday season slot and cache keys`() {
        assertEquals(4, context.weekday)
        assertEquals("星期四", context.weekdayLabel)
        assertTrue(context.isWorkday)
        assertEquals(Season.WINTER, context.season)
        assertEquals(TimeSlot.AFTERNOON, context.slot)
        assertEquals("2026-12-17", context.dayKey)
        assertEquals("AFTERNOON", context.slotKey)

        val weekend = WishContext.from(LocalDateTime.of(2026, 12, 19, 9, 0))
        assertFalse(weekend.isWorkday)
        assertEquals("星期六", weekend.weekdayLabel)
        assertEquals(TimeSlot.MORNING, weekend.slot)
    }

    @Test
    fun `prompt asks for first-person needs and bans product words`() {
        val prompt = promptText()

        assertTrue(prompt.contains("第一人称"))
        assertTrue(prompt.contains("想记录今天的花销"))
        assertTrue(prompt.contains("禁止出现"))
        listOf("魔方", "模块", "应用", "工具", "页面").forEach { word ->
            assertTrue("提示词应禁止产物词「$word」", prompt.contains("「$word」"))
        }
        assertTrue(prompt.contains("不要写「做一个」"))
        assertTrue(prompt.contains("2026-12-17 14:32"))
        assertTrue(prompt.contains("星期四"))
        assertTrue(prompt.contains("工作日"))
        assertTrue(prompt.contains("冬季"))
        assertTrue(prompt.contains("下午"))
        assertTrue(prompt.contains("做一个喝水提醒"))
        assertTrue(prompt.contains("2 次"))
        assertTrue(prompt.contains("命中已有魔方"))
    }

    @Test
    fun `parses fenced json and caps at three`() {
        val raw = """
            好的：
            ```json
            {"suggestions":["想记录今天喝了几次水","想让自己下午更提神","想看看待办还剩多少","多余"]}
            ```
        """.trimIndent()

        val parsed = WishAdvisor().parseSuggestions(raw)

        assertEquals(3, parsed.size)
        assertEquals("想记录今天喝了几次水", parsed[0])
    }

    @Test
    fun `parses bare array and returns empty for unusable output`() {
        assertEquals(
            listOf("想安排今天要做的事", "想提醒自己多喝水"),
            WishAdvisor().parseSuggestions("""["- 想安排今天要做的事", "2. 想提醒自己多喝水"]"""),
        )
        assertTrue(WishAdvisor().parseSuggestions("").isEmpty())
        assertTrue(WishAdvisor().parseSuggestions("抱歉").isEmpty())
        assertTrue(WishAdvisor().parseSuggestions("""{"suggestions":[]}""").isEmpty())
    }

    @Test
    fun `local templates cover workday weekend and season`() {
        val workday = LocalWishTemplates.forContext(context)
        assertEquals(3, workday.size)
        assertTrue(workday.all { it.isNotBlank() })
        assertTrue(workday.first().contains("下午"))
        assertTrue(workday.any { it.contains("热饮") })

        val weekend = LocalWishTemplates.forContext(
            WishContext.from(LocalDateTime.of(2026, 12, 19, 9, 0))
        )
        assertTrue(weekend.first().contains("周末"))
        assertFalse(workday == weekend)
    }

    @Test
    fun `local templates are first-person needs without product words`() {
        val banned = listOf("魔方", "模块", "应用", "工具", "页面", "做一个")
        val contexts = mutableListOf<WishContext>()
        listOf(
            LocalDateTime.of(2026, 3, 18, 8, 0),
            LocalDateTime.of(2026, 7, 18, 13, 0),
            LocalDateTime.of(2026, 10, 18, 19, 0),
            LocalDateTime.of(2026, 12, 19, 23, 0),
        ).forEach { day ->
            for (hour in listOf(1, 7, 10, 12, 15, 19, 22)) {
                contexts += WishContext.from(day.withHour(hour))
            }
        }

        contexts.forEach { ctx ->
            LocalWishTemplates.forContext(ctx).forEach { item ->
                assertTrue("本地推荐应以「想」开头：$item", item.startsWith("想"))
                banned.forEach { word ->
                    assertFalse("本地推荐不能出现「$word」：$item", item.contains(word))
                }
            }
        }
    }

    @Test
    fun `cache is fresh only within the same day and time slot`() {
        val cached = CachedRecommendation(
            suggestions = listOf("做一个清单"),
            createdAt = 1L,
            dayKey = "2026-12-17",
            slotKey = "AFTERNOON",
            fromAi = true,
        )

        assertTrue(cached.isFresh("2026-12-17", "AFTERNOON"))
        assertFalse(cached.isFresh("2026-12-17", "EVENING"))
        assertFalse(cached.isFresh("2026-12-18", "AFTERNOON"))
    }
}
