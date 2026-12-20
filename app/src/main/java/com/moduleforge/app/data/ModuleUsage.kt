package com.moduleforge.app.data

/**
 * 清理页的分组规则：按「多久没用过」把模块分到互不重叠的区间。
 *
 * 互不重叠很重要：如果做成「7 天以上 / 30 天以上 / 90 天以上」的累计分组，
 * 一个 100 天没用的模块会同时出现在三组里，勾选与数量都会混乱。
 *
 * 边界归属：刚好 7 天 → 「7–30 天」；刚好 30 天 → 「30–90 天」；刚好 90 天 → 「90 天以上」。
 */
object ModuleUsage {

    const val DAY_MS = 24L * 60L * 60L * 1000L

    enum class Bucket {
        /** 最近 7 天内用过：不列入清理候选。 */
        USED_RECENTLY,
        UNUSED_7_30,
        UNUSED_30_90,
        UNUSED_90_PLUS,
        NEVER_USED,
        /** 升级前的旧数据 / 外部导入：没有可信的使用记录。 */
        UNTRACKED,
    }

    data class Group(
        val bucket: Bucket,
        val title: String,
        val modules: List<Module>,
    )

    fun titleOf(bucket: Bucket): String = when (bucket) {
        Bucket.UNUSED_90_PLUS -> "90 天以上未使用"
        Bucket.UNUSED_30_90 -> "30–90 天未使用"
        Bucket.UNUSED_7_30 -> "7–30 天未使用"
        Bucket.USED_RECENTLY -> "7 天内使用过"
        Bucket.NEVER_USED -> "从未使用"
        Bucket.UNTRACKED -> "使用记录未知"
    }

    fun bucketOf(module: Module, now: Long): Bucket {
        // 先判「无记录」：旧数据即使 updatedAt 很旧，也不能当成「从未使用」或按天数猜测
        if (module.usageUntracked) return Bucket.UNTRACKED
        val lastUsed = module.lastUsedAt ?: return Bucket.NEVER_USED
        val elapsedDays = (now - lastUsed).coerceAtLeast(0L) / DAY_MS
        return when {
            elapsedDays >= 90 -> Bucket.UNUSED_90_PLUS
            elapsedDays >= 30 -> Bucket.UNUSED_30_90
            elapsedDays >= 7 -> Bucket.UNUSED_7_30
            else -> Bucket.USED_RECENTLY
        }
    }

    /** 分组结果固定按「越久没用越靠前」排列，组内也按最后使用时间从旧到新。 */
    fun group(modules: List<Module>, now: Long): List<Group> = buildList {
        listOf(
            Bucket.UNUSED_90_PLUS,
            Bucket.UNUSED_30_90,
            Bucket.UNUSED_7_30,
            Bucket.NEVER_USED,
            Bucket.UNTRACKED,
            Bucket.USED_RECENTLY,
        ).forEach { bucket ->
            val items = modules
                .filter { bucketOf(it, now) == bucket }
                .sortedWith(
                    compareBy(
                        { it.lastUsedAt ?: Long.MAX_VALUE },
                        { it.createdAt },
                        { it.id },
                    )
                )
            add(Group(bucket = bucket, title = titleOf(bucket), modules = items))
        }
    }
}
