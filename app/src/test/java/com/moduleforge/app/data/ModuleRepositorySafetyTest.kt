package com.moduleforge.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * 模块 id 的受限字符集，以及仓库层的路径兜底。
 *
 * 攻击面来自「导入任意 JSON」：id 会被拼成 `filesDir/modules/<id>` 目录名，
 * 未校验时 `../shared_prefs` 可以在模块目录之外建目录，删除该模块时连带删除任意目录。
 */
@RunWith(RobolectricTestRunner::class)
class ModuleRepositorySafetyTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val root by lazy { File(app.filesDir, "modules") }

    @Before
    fun clear() {
        root.deleteRecursively()
        root.mkdirs()
    }

    @Test
    fun `id validator only accepts limited charset`() {
        assertTrue(ModuleId.isValid("0f7b3a52-2b1a-4a0e-8f5b-1f2c3d4e5f60"))
        assertTrue(ModuleId.isValid("m1"))
        assertTrue(ModuleId.isValid("a_b-C9"))

        listOf(
            "", " ", "..", ".", "../shared_prefs", "a/b", "a\\b", "/data/data/x",
            "a\u0000b", "id with space", "a".repeat(ModuleId.MAX_LENGTH + 1),
        ).forEach { bad ->
            assertFalse("应判非法：$bad", ModuleId.isValid(bad))
        }
        assertEquals(null, ModuleId.sanitize("../etc"))
        assertEquals("ok_id", ModuleId.sanitize(" ok_id "))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `writing html with traversal id is rejected`() {
        ModuleRepository(app).writeHtml("../shared_prefs", "<html></html>")
    }

    @Test
    fun `deleting traversal id never touches outside directory`() {
        val outside = File(app.filesDir, "keep-me").apply { mkdirs() }
        val marker = File(outside, "data.txt").apply { writeText("keep") }
        val repo = ModuleRepository(app)

        // 全部非法写法都不允许落到模块根目录之外
        listOf("..", "../keep-me", "../../files", "/", "").forEach { repo.deleteModule(it) }

        assertTrue("目录外的数据必须原样保留", marker.exists())
        assertTrue(outside.isDirectory)
    }

    @Test
    fun `deleting one module keeps siblings`() {
        val repo = ModuleRepository(app)
        repo.writeHtml("a1", "<html><body>a</body></html>")
        repo.writeHtml("b1", "<html><body>b</body></html>")

        repo.deleteModule("a1")

        assertFalse(File(root, "a1").exists())
        assertTrue(File(root, "b1").exists())
    }

    @Test
    fun `corrupt index is quarantined and rebuilt from module directories`() {
        File(root, "index.json").writeText("""[{"id":"a1","name":"清单"""")
        File(root, "a1").apply { mkdirs() }
        File(File(root, "a1"), "index.html").writeText(
            "<!DOCTYPE html><html><head><title>记账本</title></head><body>x</body></html>"
        )

        val repo = ModuleRepository(app)
        val modules = repo.loadAll()

        assertEquals(1, modules.size)
        assertEquals("记账本", modules.single().name)
        assertTrue(modules.single().usageUntracked)
        assertTrue(
            "损坏文件必须被隔离保留",
            root.listFiles().orEmpty().any { it.name.startsWith("index.json.corrupt-") }
        )
        assertTrue(repo.lastIndexIssue is ModuleRepository.IndexIssue.RebuiltFromDisk)
        // 重建结果已落盘，下次启动直接可用
        assertEquals(1, ModuleRepository(app).loadAll().size)
    }

    @Test
    fun `corrupt index without any module keeps library empty and does not write over it`() {
        val file = File(root, "index.json")
        file.writeText("{not-json")

        val modules = ModuleRepository(app).loadAll()

        assertTrue(modules.isEmpty())
        assertEquals("损坏文件被隔离而不是被空库覆盖", false, file.exists())
        assertTrue(root.listFiles().orEmpty().any { it.name.startsWith("index.json.corrupt-") })
    }

    @Test
    fun `index recovers from backup when the main file is empty`() {
        val repo = ModuleRepository(app)
        repo.saveAll(listOf(Module("a1", "清单", "", "", 1L, 1L)))
        // 再写一次，把上一版留成 .bak
        repo.saveAll(listOf(Module("a1", "清单2", "", "", 1L, 1L)))
        File(root, "index.json").writeText("")

        val loaded = ModuleRepository(app).loadAll()

        assertEquals("清单", loaded.single().name)
    }

    @Test
    fun `legacy invalid id in index gets migrated with directory rename`() {
        val repo = ModuleRepository(app)
        File(root, "index.json").writeText(
            """[{"id":"../evil","name":"旧模块","description":"","requirement":"","createdAt":1,"updatedAt":2}]"""
        )

        val migrated = repo.loadAll().single()

        assertTrue(ModuleId.isValid(migrated.id))
        assertFalse("非法 id 不能被原样写回索引", repo.readIndexRaw().orEmpty().contains("../evil"))
    }
}
