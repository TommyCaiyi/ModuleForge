package com.moduleforge.app.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 索引写入的串行化：`persist` 必须是「读当前列表 → 算新列表 → 写盘 → 更新 StateFlow」的临界区。
 *
 * 回归背景：写入改成 suspend + IO 之后，两个协程会各拿一份 `_modules.value` 快照分别计算，
 * 后写覆盖先写 —— 典型场景就是「进入运行页记录使用时间」与「信息页改名」并发时，
 * 用户刚改的名字会在界面上闪回或消失，磁盘上也一样。
 */
@RunWith(RobolectricTestRunner::class)
class ModulePersistConcurrencyTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val repo = ModuleRepository(app)

    private fun seed() {
        repo.saveAll(
            listOf(
                Module(
                    id = "m1",
                    name = "原来的名字",
                    description = "",
                    requirement = "",
                    createdAt = 1L,
                    updatedAt = 1L,
                    emoji = "✅",
                )
            )
        )
        repo.writeHtml("m1", "<html><body>v1</body></html>")
    }

    @Test
    fun `concurrent rename and usage marking keep memory and disk consistent`() = runBlocking {
        seed()
        // 用真实的 IO 调度器制造并发（与线上行为一致）
        val vm = AppViewModel(app)
        vm.awaitInitialLoad()

        repeat(40) { round ->
            val rename = launch(Dispatchers.Default) {
                vm.renameModule("m1", "第 ${round} 次改名", "", "✅")
            }
            val use = launch(Dispatchers.Default) { vm.markModuleUsed("m1") }
            joinAll(rename, use)
        }

        val inMemory = vm.modules.value.single()
        val onDisk = ModuleRepository(app).loadAll().single()

        assertEquals("内存与磁盘必须完全一致", inMemory, onDisk)
        assertEquals("最后一次改名不能被并发的使用记录覆盖", "第 39 次改名", onDisk.name)
        assertNotNull("使用时间也不能被改名覆盖丢失", onDisk.lastUsedAt)
        assertTrue("改名后不能再是「使用记录未知」", !onDisk.usageUntracked)
    }

    @Test
    fun `concurrent deletes and renames never resurrect a deleted module`() = runBlocking {
        seed()
        val vm = AppViewModel(app)
        vm.awaitInitialLoad()

        val rename = launch(Dispatchers.Default) { vm.renameModule("m1", "改名中", "", "✅") }
        val delete = launch(Dispatchers.Default) { vm.deleteModule("m1") }
        joinAll(rename, delete)

        val onDisk = ModuleRepository(app).loadAll()
        assertEquals("删除后索引里不能再出现该模块", emptyList<Module>(), onDisk)
        assertEquals(emptyList<Module>(), vm.modules.value)
    }
}
