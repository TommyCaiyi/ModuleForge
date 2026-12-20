package com.moduleforge.app.data

/**
 * 跨层共用的文字长度上限。
 *
 * 以前这些数字散落在 `ModuleTransfer` / `ModuleBundle` / `AppViewModel` / `ModuleGenerator` 里
 * （例如「模块名最多 40 字」出现了四次），改一处很容易漏掉另一处，导致导入、重命名、
 * 重新生成三条链路的截断结果不一致。统一收在这里，只改常量不改行为。
 */
object ModuleLimits {

    /** 模块名上限（重命名、导入、模型生成三处共用）。 */
    const val NAME_LENGTH = 40

    /** 模块说明上限（列表卡片与信息页共用）。 */
    const val DESCRIPTION_LENGTH = 200

    /** 模型返回的说明文案上限：比用户可编辑的上限更短，避免卡片被长句撑开。 */
    const val GENERATED_DESCRIPTION_LENGTH = 120

    /** 愿望文本上限，与愿望历史一致。 */
    const val WISH_TEXT_LENGTH = 500
}
