package com.moduleforge.app.llm

/**
 * 「改需求」时旧源码如何进入提示词。
 *
 * 旧的实现直接 `previousHtml.take(60000)`：单文件 HTML 通常把功能逻辑放在末尾的 `<script>` 里，
 * 按字符从头截断恰好会把脚本砍掉，模型拿不到已有实现，只能按新需求重写，旧功能静默消失；
 * 而系统提示词又允许模块做到 100KB，60KB 的参考上限与它自相矛盾。
 *
 * 现在的策略：
 *  - 常规尺寸（≤ [HARD_LIMIT_CHARS]）整段原样发送，不再按字符截断；
 *  - 只是偏大（> [LARGE_SOURCE_CHARS]）时给出可见提示，说明已完整发送、以及上下文不足的后果；
 *  - 只有异常大、必然超出任何模型上下文时（> [HARD_LIMIT_CHARS]）才截断，
 *    并且保留开头与结尾（结构 + 脚本），同时返回可见提示，写明被省略的字数及影响。
 */
object PreviousHtmlPolicy {

    /** 与系统提示词里的「单文件体积控制在 100KB 以内」对齐，超过它说明旧文件已经偏大。 */
    const val LARGE_SOURCE_CHARS = 100_000

    /**
     * 单条提示词里旧源码的硬上限（字符数）。按 UTF-8 与常见分词粗算已是十万级 token，
     * 超过 DashScope 各模型（64K～128K tokens）的输入预算，整条请求只会直接失败。
     */
    const val HARD_LIMIT_CHARS = 300_000

    /** 截断时保留尾部这么多字符：单文件模块的交互逻辑基本都在末尾的 `<script>` 里。 */
    private const val TAIL_RESERVE_CHARS = 150_000

    data class Prepared(
        /** 真正放进提示词的旧源码。 */
        val text: String,
        /** 需要展示给用户的提示；没有风险时为 null。 */
        val notice: String?,
    )

    fun prepare(previousHtml: String): Prepared {
        if (previousHtml.length <= HARD_LIMIT_CHARS) {
            val notice = if (previousHtml.length > LARGE_SOURCE_CHARS) {
                "旧模块源码较大（${previousHtml.length} 字），本次已完整发送、未做截断；" +
                    "如果模型上下文不足，生成可能失败或超时，可重试或把需求拆小。"
            } else {
                null
            }
            return Prepared(text = previousHtml, notice = notice)
        }

        val headChars = HARD_LIMIT_CHARS - TAIL_RESERVE_CHARS
        val omitted = previousHtml.length - HARD_LIMIT_CHARS
        val text = buildString {
            append(previousHtml.take(headChars))
            appendLine()
            appendLine("<!-- 中间省略 $omitted 字：超出单次请求上限 -->")
            append(previousHtml.takeLast(TAIL_RESERVE_CHARS))
        }
        return Prepared(
            text = text,
            notice = "旧模块源码异常大（${previousHtml.length} 字，超过单次请求上限 $HARD_LIMIT_CHARS 字），" +
                "本次只发送了开头和结尾各约 ${headChars / 1000}K 字，中间省略 $omitted 字；" +
                "被省略部分的界面与脚本改动不会被保留，建议先拆分模块再改需求。",
        )
    }
}
