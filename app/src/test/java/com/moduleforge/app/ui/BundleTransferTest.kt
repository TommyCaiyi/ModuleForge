package com.moduleforge.app.ui

import kotlinx.coroutines.Dispatchers
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleBundle
import com.moduleforge.app.data.ModuleRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
 * 整库导入 / 导出的端到端行为：合并规则、重名改名、失败回滚。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class BundleTransferTest {

    private val app: android.app.Application
        get() = ApplicationProvider.getApplicationContext()

    private val root: File
        get() = File(app.filesDir, "modules")

    @Before
    fun clear() {
        root.deleteRecursively()
        File(app.cacheDir, "bundle").deleteRecursively()
    }

    @Test
    fun `export all writes one bundle with every module`() = runBlocking {
        seed("m1", "番茄钟", "25 分钟专注", "<html><body>focus</body></html>")
        seed("m2", "记账本", "记录收支", "<html><body>ledger</body></html>")
        val vm = newViewModel()
        val sink = ByteArrayOutputStream()
        val uri = shadowSink(sink)

        val result = vm.exportAllTo(uri).getOrThrow()

        assertEquals(2, result.count)
        assertEquals(0, result.skipped)
        val bytes = sink.toByteArray()
        assertTrue(ModuleBundle.isBundle(bytes))
        val parsed = ModuleBundle.parse(bytes)
        assertEquals(listOf("番茄钟", "记账本"), parsed.map { it.name })
        assertTrue(parsed[0].html.contains("focus"))
    }

    @Test
    fun `export skips modules without page source`() = runBlocking {
        seed("m1", "番茄钟", "25 分钟专注", "<html><body>focus</body></html>")
        seed("empty", "空模块", "", "")
        val vm = newViewModel()
        val sink = ByteArrayOutputStream()

        val result = vm.exportAllTo(shadowSink(sink)).getOrThrow()

        assertEquals(1, result.count)
        assertEquals(1, result.skipped)
    }

    @Test
    fun `import bundle merges modules and renames conflicts`() = runBlocking {
        seed("keep", "记账本", "记录收支", "<html><body>old</body></html>")
        val bundle = ModuleBundle.build(
            listOf(
                module("keep", "记账本", "<html><body>new</body></html>") to
                    "<html><body>new</body></html>",
                module("incoming", "日历", "<html><body>calendar</body></html>") to
                    "<html><body>calendar</body></html>",
            )
        )
        val file = writeBundle(bundle)
        val vm = newViewModel()

        val outcome = vm.importFrom(Uri.fromFile(file)).getOrThrow()

        assertTrue(outcome is ImportOutcome.Bundle)
        outcome as ImportOutcome.Bundle
        assertEquals(2, outcome.added)
        assertEquals(1, outcome.renamed)
        assertEquals(listOf("记账本", "记账本 (2)", "日历"), vm.modules.value.map { it.name })
        // 原模块内容保持不变，导入的是新目录
        assertEquals("keep", vm.modules.value[0].id)
        assertEquals("<html><body>old</body></html>", ModuleRepository(app).readHtml("keep"))
        val imported = vm.modules.value[1]
        assertEquals("<html><body>new</body></html>", ModuleRepository(app).readHtml(imported.id))
        // 落盘后重新加载仍是同样结果
        assertEquals(vm.modules.value.map { it.id }, newViewModel().modules.value.map { it.id })
    }

    @Test
    fun `import bundle of a single module also works`() = runBlocking {
        seed("keep", "番茄钟", "", "<html><body>focus</body></html>")
        val bundle = ModuleBundle.build(
            listOf(module("other", "倒计时", "<html><body>timer</body></html>") to "<html><body>timer</body></html>")
        )
        val vm = newViewModel()

        val outcome = vm.importFrom(Uri.fromFile(writeBundle(bundle))).getOrThrow()

        assertTrue(outcome is ImportOutcome.Bundle)
        assertEquals(listOf("番茄钟", "倒计时"), vm.modules.value.map { it.name })
    }

    @Test
    fun `single module export writes full json and round trips`() = runBlocking {
        val html = "<!DOCTYPE html><html><head><title>番茄钟</title></head>" +
            "<body><h1>专注</h1></body></html>"
        val repo = ModuleRepository(app)
        repo.writeHtml("focus", html)
        val original = Module(
            id = "focus",
            name = "番茄钟",
            description = "25 分钟专注",
            requirement = "做一个番茄钟",
            createdAt = 1_600_000_000_000L,
            updatedAt = 1_650_000_000_000L,
            usesAI = true,
            emoji = "🍅",
            lastUsedAt = 1_700_000_000_000L,
            usageUntracked = false,
        )
        repo.saveAll(listOf(original))
        val vm = newViewModel()
        val sink = ByteArrayOutputStream()

        vm.exportModuleTo(shadowSink(sink), "focus").getOrThrow()

        // 产物是与整库导出同一套结构的 JSON，只装一条
        val bytes = sink.toByteArray()
        assertTrue(ModuleBundle.isBundle(bytes))
        val entry = ModuleBundle.parse(bytes).single()
        assertEquals(original.id, entry.id)
        assertEquals(original.lastUsedAt, entry.lastUsedAt)
        assertFalse(entry.usageUntracked)
        assertEquals(html, entry.html)

        // 删掉再导入：索引字段与源码逐项还原
        vm.deleteModule("focus")
        assertTrue(vm.modules.value.isEmpty())

        val outcome = vm.importFrom(Uri.fromFile(writeJson(bytes))).getOrThrow()

        assertTrue(outcome is ImportOutcome.Bundle)
        assertEquals(original, vm.modules.value.single())
        assertEquals(html, ModuleRepository(app).readHtml("focus"))
    }

    @Test
    fun `single json import with conflicted id gets a new id`() = runBlocking {
        val html = "<html><body>focus</body></html>"
        seed("focus", "番茄钟", "25 分钟专注", html)
        val vm = newViewModel()
        val sink = ByteArrayOutputStream()
        vm.exportModuleTo(shadowSink(sink), "focus").getOrThrow()

        vm.importFrom(Uri.fromFile(writeJson(sink.toByteArray()))).getOrThrow()

        assertEquals(2, vm.modules.value.size)
        assertEquals("focus", vm.modules.value[0].id)
        val imported = vm.modules.value[1]
        assertNotEquals("focus", imported.id)
        assertEquals("番茄钟 (2)", imported.name)
        assertEquals(html, ModuleRepository(app).readHtml(imported.id))
    }

    @Test
    fun `single html import is still available`() = runBlocking {
        val file = File(app.cacheDir, "one.html")
        file.writeText("<html><head><title>手写模块</title></head><body>hi</body></html>")
        val vm = newViewModel()

        val outcome = vm.importFrom(Uri.fromFile(file)).getOrThrow()

        assertTrue(outcome is ImportOutcome.Single)
        outcome as ImportOutcome.Single
        assertEquals("手写模块", outcome.module.name)
        assertEquals(listOf("手写模块"), vm.modules.value.map { it.name })
    }

    @Test
    fun `invalid bundle keeps library untouched`() = runBlocking {
        seed("keep", "记账本", "记录收支", "<html><body>old</body></html>")
        val before = File(root, "index.json").readText()
        val broken = ModuleBundle.build(
            listOf(module("bad", "坏模块", "not html") to "not html")
        )
        val vm = newViewModel()

        val failure = vm.importFrom(Uri.fromFile(writeBundle(broken))).exceptionOrNull()

        assertNotNull(failure)
        assertTrue(failure!!.message.orEmpty().contains("坏模块"))
        assertEquals(listOf("记账本"), vm.modules.value.map { it.name })
        assertEquals(before, File(root, "index.json").readText())
        assertFalse(File(root, "bad").exists())
    }

    @Test
    fun `write failure rolls back already written modules`() = runBlocking {
        seed("keep", "记账本", "记录收支", "<html><body>old</body></html>")
        val before = File(root, "index.json").readText()
        // 占住第二个模块的目录名：让它无法建目录，写入必然失败
        File(root, "blocked").writeText("占位文件")
        val bundle = ModuleBundle.build(
            listOf(
                module("ok", "能写的模块", "<html><body>ok</body></html>") to
                    "<html><body>ok</body></html>",
                module("blocked", "写不进去的模块", "<html><body>no</body></html>") to
                    "<html><body>no</body></html>",
            )
        )
        val vm = newViewModel()

        val failure = vm.importFrom(Uri.fromFile(writeBundle(bundle))).exceptionOrNull()

        assertNotNull(failure)
        // 已经写进去的第一个模块目录被回滚删除，索引恢复原文
        assertFalse(File(root, "ok").exists())
        assertEquals(before, File(root, "index.json").readText())
        assertEquals(listOf("记账本"), vm.modules.value.map { it.name })
    }

    private fun module(id: String, name: String, html: String) = Module(
        id = id,
        name = name,
        description = "说明 $name",
        requirement = "需求 $name",
        createdAt = 1L,
        updatedAt = 2L,
        usesAI = html.contains("native.ai"),
        emoji = "🧩",
    )

    private fun writeBundle(content: String): File {
        val dir = File(app.cacheDir, "bundle").apply { mkdirs() }
        val file = File(dir, "bundle-${System.nanoTime()}.json")
        file.writeText(content)
        return file
    }

    private fun writeJson(bytes: ByteArray): File {
        val dir = File(app.cacheDir, "bundle").apply { mkdirs() }
        val file = File(dir, "single-${System.nanoTime()}.json")
        file.writeBytes(bytes)
        return file
    }

    /** 用一个可断言的输出流顶替 SAF 目标，避免依赖真实的 content:// provider。 */
    private fun shadowSink(sink: ByteArrayOutputStream): Uri {
        val uri = Uri.parse("content://moduleforge.test/export-${System.nanoTime()}")
        shadowOf(app.contentResolver).registerOutputStream(uri, sink)
        return uri
    }

    private fun seed(id: String, name: String, description: String, html: String) {
        val repo = ModuleRepository(app)
        val now = System.currentTimeMillis()
        repo.writeHtml(id, html)
        val existing = repo.loadAll()
        repo.saveAll(
            existing + Module(
                id = id,
                name = name,
                description = description,
                requirement = "",
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    private fun newViewModel(): AppViewModel =
        AppViewModel(app, Dispatchers.Unconfined)
}
