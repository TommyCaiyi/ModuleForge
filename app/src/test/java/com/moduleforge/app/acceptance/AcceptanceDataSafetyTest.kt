package com.moduleforge.app.acceptance

import kotlinx.coroutines.Dispatchers
import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleBundle
import com.moduleforge.app.data.ModuleId
import com.moduleforge.app.data.ModuleRepository
import com.moduleforge.app.ui.AppViewModel
import com.moduleforge.app.ui.GenState
import com.moduleforge.app.ui.MatchState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 独立验收补充：索引恢复的用户可见提示、删除次序、HTML 导入的文件名边界、整库往返保真。
 *
 * 这些点交付源码的测试只覆盖到仓库层或纯函数层，没有覆盖从仓库到 ViewModel 的可见结果，
 * 因此单独补测；1.3.0 r3 起该用例包已合并进交付源码（`app/src/test/.../acceptance/`）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class AcceptanceDataSafetyTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val root: File get() = File(app.filesDir, "modules")

    @Before
    fun clear() {
        root.deleteRecursively()
        File(app.filesDir, "wish").deleteRecursively()
        File(app.cacheDir, "acceptance").deleteRecursively()
    }

    // ------------------------------------------------------------ 索引损坏 → 提示

    @Test
    fun `rebuilt index is announced to the user with module count`() {
        File(root, "a1").mkdirs()
        File(root, "a1/index.html").writeText(
            "<!DOCTYPE html><html><head><title>记账本</title></head><body>x</body></html>"
        )
        File(root, "index.json").writeText("""[{"id":"a1","name":"清单"""")

        val vm = AppViewModel(app, Dispatchers.Unconfined)

        val notice = vm.storageNotice.value
        assertNotNull("索引重建必须给出可见提示", notice)
        assertTrue("提示应说明按磁盘恢复的模块数：$notice", notice!!.contains("恢复 1 个"))
        assertEquals(1, vm.modules.value.size)
        assertEquals("记账本", vm.modules.value.single().name)
        assertTrue(
            "损坏现场应保留",
            root.listFiles().orEmpty().any { it.name.startsWith("index.json.corrupt-") }
        )
    }

    @Test
    fun `backup recovery is announced to the user`() {
        val repo = ModuleRepository(app)
        repo.saveAll(listOf(Module("a1", "清单", "", "", 1L, 1L)))
        repo.saveAll(listOf(Module("a1", "清单二", "", "", 1L, 1L)))
        File(root, "index.json").writeText("")

        val vm = AppViewModel(app, Dispatchers.Unconfined)

        val notice = vm.storageNotice.value
        assertNotNull(notice)
        assertTrue("应提示用备份恢复：$notice", notice!!.contains("备份恢复"))
        assertEquals("清单", vm.modules.value.single().name)
    }

    @Test
    fun `unrecoverable index is announced and never overwritten with empty library`() {
        root.mkdirs()
        val index = File(root, "index.json").apply { writeText("{broken") }

        val vm = AppViewModel(app, Dispatchers.Unconfined)

        val notice = vm.storageNotice.value
        assertNotNull(notice)
        assertTrue("应提示原文件已隔离：$notice", notice!!.contains("隔离"))
        assertTrue(vm.modules.value.isEmpty())
        assertFalse("绝不能用空库覆盖原索引", index.exists())
        assertTrue(root.listFiles().orEmpty().any { it.name.startsWith("index.json.corrupt-") })
    }

    // ------------------------------------------------------------ 删除次序

    @Test
    fun `batch delete aborts before touching directories when index write fails`() = runBlocking {
        seed("m1", "番茄钟", "<html><body>a</body></html>")
        seed("m2", "记账本", "<html><body>b</body></html>")
        val vm = AppViewModel(app, Dispatchers.Unconfined)
        assertEquals(2, vm.modules.value.size)

        // 让索引写入必然失败：把 index.json 换成一个非空目录（临时文件无法原子替换到目录）
        val index = File(root, "index.json")
        assertTrue(index.delete())
        File(index, "occupied").apply { parentFile!!.mkdirs(); writeText("x") }

        val failure = runCatching { vm.deleteModules(listOf("m1", "m2")) }.exceptionOrNull()

        assertNotNull("索引写失败必须抛出而不是静默继续", failure)
        assertTrue("模块目录不能先被删掉", File(root, "m1/index.html").exists())
        assertTrue("模块目录不能先被删掉", File(root, "m2/index.html").exists())
        assertEquals("内存列表保持原样", 2, vm.modules.value.size)
        assertTrue(
            "应给出保存失败提示：${vm.storageNotice.value}",
            vm.storageNotice.value.orEmpty().contains("保存失败"),
        )
    }

    // ------------------------------------------------------------ HTML 导入边界

    @Test
    fun `html import with traversal file name stays inside module root`() = runBlocking {
        val dir = File(app.cacheDir, "acceptance").apply { mkdirs() }
        val file = File(dir, "evil.html").apply {
            writeText("<html><head><title>正常标题</title></head><body>hi</body></html>")
        }
        val vm = AppViewModel(app, Dispatchers.Unconfined)

        val outcome = vm.importFrom(Uri.fromFile(file)).getOrThrow()

        val module = (outcome as com.moduleforge.app.ui.ImportOutcome.Single).module
        assertTrue("导入生成的 id 必须合法：${module.id}", ModuleId.isValid(module.id))
        assertEquals("正常标题", module.name)
        assertTrue("模块目录必须在 modules 下", File(root, module.id).isDirectory)
        assertFalse("不能在模块根目录之外产生文件", File(app.filesDir, "evil.html").exists())
    }

    // ------------------------------------------------------------ 整库往返保真

    @Test
    fun `full library export then import preserves ids order and usage fields`() = runBlocking {
        val repo = ModuleRepository(app)
        val htmlA = "<html><body>alpha</body></html>"
        val htmlB = "<html><body>beta</body></html>"
        repo.writeHtml("a1", htmlA)
        repo.writeHtml("b2", htmlB)
        repo.saveAll(
            listOf(
                Module(
                    id = "a1", name = "番茄钟", description = "专注", requirement = "做个番茄钟",
                    createdAt = 100L, updatedAt = 200L, usesAI = true, emoji = "🍅",
                    lastUsedAt = 300L, usageUntracked = false,
                ),
                Module(
                    id = "b2", name = "记账本", description = "记录", requirement = "做个账本",
                    createdAt = 400L, updatedAt = 500L, usesAI = false, emoji = "📒",
                    lastUsedAt = null, usageUntracked = false,
                ),
            )
        )
        val vm = AppViewModel(app, Dispatchers.Unconfined)

        val sink = ByteArrayOutputStream()
        val uri = Uri.parse("content://moduleforge.acceptance/export")
        shadowOf(app.contentResolver).registerOutputStream(uri, sink)
        val exported = vm.exportAllTo(uri).getOrThrow()
        assertEquals(2, exported.count)

        vm.deleteModules(listOf("a1", "b2"))
        assertTrue(vm.modules.value.isEmpty())

        val file = File(app.cacheDir, "acceptance/library.json").apply {
            parentFile!!.mkdirs()
            writeBytes(sink.toByteArray())
        }
        assertTrue(ModuleBundle.isBundle(sink.toByteArray()))
        val result = vm.importFrom(Uri.fromFile(file)).getOrThrow()
        assertEquals(2, (result as com.moduleforge.app.ui.ImportOutcome.Bundle).added)

        val restored = vm.modules.value
        assertEquals(listOf("a1", "b2"), restored.map { it.id })
        assertEquals("番茄钟", restored[0].name)
        assertEquals("做个番茄钟", restored[0].requirement)
        assertEquals(100L, restored[0].createdAt)
        assertEquals(200L, restored[0].updatedAt)
        assertEquals(true, restored[0].usesAI)
        assertEquals("🍅", restored[0].emoji)
        assertEquals(300L, restored[0].lastUsedAt)
        assertFalse(restored[0].usageUntracked)
        assertFalse("无使用记录不能被伪造成未知", restored[1].usageUntracked)
        assertEquals(null, restored[1].lastUsedAt)
        assertEquals(htmlA, ModuleRepository(app).readHtml("a1"))
        assertEquals(htmlB, ModuleRepository(app).readHtml("b2"))
    }

    private fun seed(id: String, name: String, html: String) {
        val repo = ModuleRepository(app)
        repo.writeHtml(id, html)
        val now = System.currentTimeMillis()
        repo.saveAll(
            repo.loadAll() + Module(id, name, "", "", now, now)
        )
    }

    @Suppress("unused")
    private fun assertIdle(vm: AppViewModel) {
        assertTrue(vm.genState.value is GenState.Idle)
        assertTrue(vm.matchState.value is MatchState.Idle)
    }
}
