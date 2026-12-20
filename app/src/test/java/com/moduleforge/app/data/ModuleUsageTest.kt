package com.moduleforge.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 清理页分组边界：互不重叠，刚好 7 / 30 / 90 天归入「更久未用」的区间。
 */
class ModuleUsageTest {

    private val now = 1_700_000_000_000L

    private fun module(
        id: String,
        daysAgo: Long? = null,
        untracked: Boolean = false,
    ): Module = Module(
        id = id,
        name = id,
        description = "",
        requirement = "",
        createdAt = now - 400 * ModuleUsage.DAY_MS,
        updatedAt = now - 400 * ModuleUsage.DAY_MS,
        lastUsedAt = daysAgo?.let { now - it * ModuleUsage.DAY_MS },
        usageUntracked = untracked,
    )

    private fun bucket(daysAgo: Long?): ModuleUsage.Bucket =
        ModuleUsage.bucketOf(module("x", daysAgo), now)

    @Test
    fun `boundary of seven days goes to the older bucket`() {
        assertEquals(ModuleUsage.Bucket.USED_RECENTLY, bucket(6))
        assertEquals(ModuleUsage.Bucket.UNUSED_7_30, bucket(7))
        assertEquals(ModuleUsage.Bucket.UNUSED_7_30, bucket(29))
        assertEquals(ModuleUsage.Bucket.UNUSED_30_90, bucket(30))
    }

    @Test
    fun `boundary of thirty and ninety days`() {
        assertEquals(ModuleUsage.Bucket.UNUSED_30_90, bucket(89))
        assertEquals(ModuleUsage.Bucket.UNUSED_90_PLUS, bucket(90))
        assertEquals(ModuleUsage.Bucket.UNUSED_90_PLUS, bucket(365))
    }

    @Test
    fun `never used and untracked are different buckets`() {
        assertEquals(ModuleUsage.Bucket.NEVER_USED, bucket(null))
        // 旧数据即使带着可疑的时间，只要没有可信记录就归为未知，绝不按天数猜
        val legacy = module("legacy", daysAgo = 200, untracked = true)
        assertEquals(ModuleUsage.Bucket.UNTRACKED, ModuleUsage.bucketOf(legacy, now))
    }

    @Test
    fun `groups are disjoint and keep every module exactly once`() {
        val modules = listOf(
            module("d90", 90),
            module("d30", 30),
            module("d7", 7),
            module("recent", 1),
            module("never"),
            module("legacy", untracked = true),
        )

        val groups = ModuleUsage.group(modules, now)

        assertEquals(modules.size, groups.sumOf { it.modules.size })
        assertEquals(listOf("d90"), groups.first { it.bucket == ModuleUsage.Bucket.UNUSED_90_PLUS }.modules.map { it.id })
        assertEquals(listOf("d30"), groups.first { it.bucket == ModuleUsage.Bucket.UNUSED_30_90 }.modules.map { it.id })
        assertEquals(listOf("d7"), groups.first { it.bucket == ModuleUsage.Bucket.UNUSED_7_30 }.modules.map { it.id })
        assertEquals(listOf("never"), groups.first { it.bucket == ModuleUsage.Bucket.NEVER_USED }.modules.map { it.id })
        assertEquals(listOf("legacy"), groups.first { it.bucket == ModuleUsage.Bucket.UNTRACKED }.modules.map { it.id })
        assertEquals(listOf("recent"), groups.first { it.bucket == ModuleUsage.Bucket.USED_RECENTLY }.modules.map { it.id })
        assertTrue(groups.all { it.title.isNotBlank() })
    }

    @Test
    fun `older modules come first inside the same bucket`() {
        val modules = listOf(
            module("least-old", 100),
            module("oldest", 200),
            module("middle", 150),
        )

        val group = ModuleUsage.group(modules, now).first { it.bucket == ModuleUsage.Bucket.UNUSED_90_PLUS }

        assertEquals(listOf("oldest", "middle", "least-old"), group.modules.map { it.id })
    }
}
