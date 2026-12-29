package com.moduleforge.app.ui

import com.moduleforge.app.llm.MatchCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 部分命中卡片的推荐位与覆盖差异文案。 */
class PartialMatchPolicyTest {

    private fun candidate(coverage: Int) = MatchCandidate(
        moduleId = "mod-focus",
        moduleName = "番茄钟",
        reason = "能计时",
        covered = listOf("专注计时"),
        missing = listOf("统计报表", "多设备同步"),
        coverage = coverage,
    )

    @Test
    fun `high coverage recommends redo`() {
        assertTrue(PartialMatchPolicy.prefersRedo(candidate(60)))
        assertTrue(PartialMatchPolicy.recommendation(candidate(85)).contains("融合改造"))
        assertFalse(PartialMatchPolicy.recommendation(candidate(85)).contains("建议直接新建"))
    }

    @Test
    fun `low coverage admits the weak match and recommends creating`() {
        assertFalse(PartialMatchPolicy.prefersRedo(candidate(59)))
        val text = PartialMatchPolicy.recommendation(candidate(20))
        assertTrue(text.contains("匹配度不高"))
        assertTrue(text.contains("建议直接新建"))
    }

    @Test
    fun `coverage line explains covered and missing points`() {
        assertEquals(
            "已覆盖：专注计时；缺口：统计报表、多设备同步",
            PartialMatchPolicy.coverageLine(candidate(60)),
        )
    }

    @Test
    fun `candidate index cycles`() {
        assertEquals(1, PartialMatchPolicy.nextIndex(0, 3))
        assertEquals(0, PartialMatchPolicy.nextIndex(2, 3))
        assertEquals(0, PartialMatchPolicy.nextIndex(0, 0))
    }
}
