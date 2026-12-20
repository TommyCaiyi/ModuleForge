package com.moduleforge.app.ui

import kotlinx.coroutines.Dispatchers
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleBundle
import com.moduleforge.app.data.ModuleRepository
import com.moduleforge.app.data.ModuleUsage
import com.moduleforge.app.web.AiHost
import com.moduleforge.app.web.NativeBridge
import com.moduleforge.app.web.RenderCompatStore
import com.moduleforge.app.web.RenderStrategy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * 最后使用时间的记录、持久化与旧数据迁移，以及批量删除的关联数据清理。
 */
@RunWith(RobolectricTestRunner::class)
class ModuleUsageTrackingTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val host by lazy { AiHost(app) { LlmSettings() } }
    private val now = System.currentTimeMillis()

    @Before
    fun clear() {
        File(app.filesDir, "modules").deleteRecursively()
    }

    private fun bridge(id: String) = NativeBridge(app, id, host, isForeground = { true }) {}

    @Test
    fun `marking used updates and persists last used time`() = runBlocking {
        ModuleRepository(app).saveAll(listOf(Module("m1", "清单", "", "", now, now)))
        val vm = AppViewModel(app, Dispatchers.Unconfined)

        vm.markModuleUsed("m1")

        val used = vm.modules.value.single()
        assertNotNull(used.lastUsedAt)
        assertFalse(used.usageUntracked)
        assertTrue(used.lastUsedAt!! >= now)
        // 已落盘：换一个仓库实例也能读到
        val reloaded = ModuleRepository(app).loadAll().single()
        assertEquals(used.lastUsedAt, reloaded.lastUsedAt)
        assertFalse(reloaded.usageUntracked)
        assertTrue(File(app.filesDir, "modules/index.json").readText().contains("lastUsedAt"))
    }

    @Test
    fun `legacy index without usage fields migrates to unknown not never used`() = runBlocking {
        val root = File(app.filesDir, "modules").apply { mkdirs() }
        File(root, "index.json").writeText(
            """[{"id":"old","name":"旧模块","description":"","requirement":"","createdAt":1,"updatedAt":2}]"""
        )
        val repo = ModuleRepository(app)

        val loaded = repo.loadAll().single()

        assertNull(loaded.lastUsedAt)
        assertTrue("旧数据必须标成使用记录未知", loaded.usageUntracked)
        // 迁移结果已经写回，再读一次不会被当成「从未使用」
        assertTrue(ModuleRepository(app).loadAll().single().usageUntracked)

        // 打开一次后就有真实记录
        val vm = AppViewModel(app, Dispatchers.Unconfined)
        vm.markModuleUsed("old")
        val used = vm.modules.value.single()
        assertNotNull(used.lastUsedAt)
        assertFalse(used.usageUntracked)

        // 升级后新建、从未打开的模块才算「从未使用」
        val fresh = Module("new", "新模块", "", "", now, now)
        repo.saveAll(listOf(used, fresh))
        val groups = ModuleUsage.group(repo.loadAll(), now + 1_000L)
        assertEquals(
            listOf("new"),
            groups.first { it.bucket == ModuleUsage.Bucket.NEVER_USED }.modules.map { it.id },
        )
        assertTrue(groups.first { it.bucket == ModuleUsage.Bucket.UNTRACKED }.modules.isEmpty())
    }

    @Test
    fun `imported module has no trusted usage record`() {
        val plan = ModuleBundle.planMerge(
            existing = emptyList(),
            entries = listOf(
                ModuleBundle.Entry(
                    id = "imported",
                    name = "导入的模块",
                    description = "",
                    requirement = "",
                    createdAt = 1L,
                    updatedAt = 2L,
                    usesAI = false,
                    emoji = "🧩",
                    html = "<!DOCTYPE html><html><body>ok</body></html>",
                )
            ),
            newId = { "new-id" },
        )

        val imported = plan.modules.single()
        assertTrue(imported.usageUntracked)
        assertNull(imported.lastUsedAt)
    }

    @Test
    fun `batch delete removes modules and clears their scoped data`() = runBlocking {
        val repo = ModuleRepository(app)
        repo.saveAll(
            listOf(
                Module("a", "清单", "", "", now, now, lastUsedAt = now),
                Module("b", "账本", "", "", now, now, lastUsedAt = now),
                Module("c", "日历", "", "", now, now, lastUsedAt = now),
            )
        )
        listOf("a", "b", "c").forEach { id ->
            repo.writeHtml(id, "<!DOCTYPE html><html><body>$id</body></html>")
            bridge(id).setItem("score", id)
            RenderCompatStore(app).remember(id, RenderStrategy.SMALL_BUFFER)
        }
        val vm = AppViewModel(app, Dispatchers.Unconfined)

        vm.deleteModules(listOf("a", "c"))

        assertEquals(listOf("b"), vm.modules.value.map { it.id })
        assertEquals(listOf("b"), ModuleRepository(app).loadAll().map { it.id })
        listOf("a", "c").forEach { id ->
            assertTrue("模块目录应被删除：$id", !File(app.filesDir, "modules/$id").exists())
            assertNull("KV 应被清除：$id", bridge(id).getItem("score"))
            assertEquals(RenderStrategy.NATIVE, RenderCompatStore(app).strategyOf(id))
        }
        assertEquals("b", bridge("b").getItem("score"))
        assertEquals(RenderStrategy.SMALL_BUFFER, RenderCompatStore(app).strategyOf("b"))
    }
}
