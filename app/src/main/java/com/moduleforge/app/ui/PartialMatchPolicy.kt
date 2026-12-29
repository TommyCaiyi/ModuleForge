package com.moduleforge.app.ui

import com.moduleforge.app.llm.MatchCandidate

/**
 * 部分命中卡片的推荐规则与文案。纯函数，界面与单测共用同一套判断。
 */
object PartialMatchPolicy {

    /** 覆盖率到这个比例才把「融合改造」作为主推荐。 */
    const val REDO_THRESHOLD = 60

    fun prefersRedo(candidate: MatchCandidate): Boolean = candidate.coverage >= REDO_THRESHOLD

    fun recommendation(candidate: MatchCandidate): String = if (prefersRedo(candidate)) {
        "覆盖率 ${candidate.coverage}%，建议融合改造这个魔方"
    } else {
        "匹配度不高（仅覆盖 ${candidate.coverage}%），建议直接新建"
    }

    /** 一句话讲清覆盖差异：已覆盖哪些、缺口哪些。 */
    fun coverageLine(candidate: MatchCandidate): String {
        val covered = candidate.covered
        val missing = candidate.missing
        return when {
            covered.isEmpty() && missing.isEmpty() -> candidate.reason.ifBlank { "未能判断具体覆盖点" }
            covered.isEmpty() -> "未覆盖：${missing.joinToString("、")}"
            missing.isEmpty() -> "已覆盖：${covered.joinToString("、")}"
            else -> "已覆盖：${covered.joinToString("、")}；缺口：${missing.joinToString("、")}"
        }
    }

    fun nextIndex(current: Int, size: Int): Int = if (size <= 0) 0 else (current + 1).mod(size)
}
