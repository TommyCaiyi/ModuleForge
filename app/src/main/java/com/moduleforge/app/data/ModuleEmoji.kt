package com.moduleforge.app.data

/**
 * 模块图标（emoji）的取值规则：只接受单个 emoji，其它情况（缺失、中文、英文单词、多个 emoji、过长）
 * 一律回退到默认图标，避免模型偶尔跑偏把列表弄乱。
 */
object ModuleEmoji {

    const val DEFAULT = "🧩"

    fun sanitize(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return DEFAULT
        val points = text.codePoints().toArray()
        if (points.isEmpty() || points.size > 4) return DEFAULT
        var emojiCount = 0
        for (point in points) {
            when {
                // 变体选择符、零宽连接符、键帽组合、肤色修饰
                point == 0xFE0F || point == 0x200D || point == 0x20E3 -> Unit
                point in 0x1F3FB..0x1F3FF -> Unit
                isEmoji(point) -> emojiCount++
                else -> return DEFAULT
            }
        }
        return if (emojiCount == 1) text else DEFAULT
    }

    private fun isEmoji(codePoint: Int): Boolean =
        codePoint in 0x1F000..0x1FAFF ||
            codePoint in 0x2600..0x27BF ||
            codePoint in 0x2B00..0x2BFF ||
            codePoint in 0x2300..0x23FF ||
            codePoint in 0x1F1E6..0x1F1FF
}
