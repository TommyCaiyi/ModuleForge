package com.moduleforge.app.ui

import kotlinx.coroutines.Dispatchers
import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.ModuleBundle
import com.moduleforge.app.data.ModuleId
import com.moduleforge.app.data.ModuleRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 导入链路对 id 的处理：恶意 id（`..` / 路径分隔符 / 空串 / 超长）必须被拒绝，
 * 换成新分配的合法 id，落盘位置只能停在模块根目录之内。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class ImportIdSecurityTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val root: File get() = File(app.filesDir, "modules")

    @Before
    fun clear() {
        root.deleteRecursively()
        File(app.filesDir, "shared_prefs").deleteRecursively()
        File(app.filesDir, "keep").deleteRecursively()
        File(app.cacheDir, "bundle").deleteRecursively()
    }

    private fun bundleWith(id: String): File {
        val raw = """
            {"format":"${ModuleBundle.FORMAT}","version":1,"exportedAt":1,"count":1,"modules":[
              {"id":"$id","name":"危险模块","description":"","requirement":"","createdAt":1,"updatedAt":2,
               "usesAI":false,"emoji":"🧩","html":"<!DOCTYPE html><html><body>evil</body></html>"}
            ]}
        """.trimIndent()
        val dir = File(app.cacheDir, "bundle").apply { mkdirs() }
        return File(dir, "evil-${System.nanoTime()}.json").apply { writeText(raw) }
    }

    @Test
    fun `traversal ids are replaced with a safe id on import`() = runBlocking {
        val vm = AppViewModel(app, Dispatchers.Unconfined)
        val marker = File(app.filesDir, "keep/marker.txt").apply {
            parentFile!!.mkdirs()
            writeText("keep")
        }

        listOf("../keep", "../../shared_prefs", "..", "a/b", "a\\b", "", "x".repeat(120)).forEach { bad ->
            val outcome = vm.importFrom(Uri.fromFile(bundleWith(bad))).getOrThrow()
            assertTrue(outcome is ImportOutcome.Bundle)
        }

        val imported = vm.modules.value
        assertEquals(7, imported.size)
        imported.forEach { assertTrue("导入后的 id 必须合法：${it.id}", ModuleId.isValid(it.id)) }
        assertTrue("模块目录之外的文件不能被写入或删除", marker.exists())
        assertFalse("不能把模块目录写到 filesDir 根下", File(app.filesDir, "keep/index.html").exists())
        // HTML 内容落在合法的模块目录里
        imported.forEach { module ->
            assertEquals(
                "<!DOCTYPE html><html><body>evil</body></html>",
                ModuleRepository(app).readHtml(module.id),
            )
        }
    }

    @Test
    fun `valid uuid id is preserved across import`() = runBlocking {
        val uuid = "0f7b3a52-2b1a-4a0e-8f5b-1f2c3d4e5f60"
        val outcome = AppViewModel(app, Dispatchers.Unconfined).importFrom(Uri.fromFile(bundleWith(uuid))).getOrThrow()

        assertTrue(outcome is ImportOutcome.Bundle)
        assertEquals(uuid, AppViewModel(app, Dispatchers.Unconfined).modules.value.single().id)
    }

    @Test
    fun `plan merge re-identifies entries with unsafe ids`() {
        val plan = ModuleBundle.planMerge(
            existing = emptyList(),
            entries = listOf(
                ModuleBundle.Entry(
                    id = "../shared_prefs",
                    name = "危险",
                    description = "",
                    requirement = "",
                    createdAt = 1L,
                    updatedAt = 1L,
                    usesAI = false,
                    emoji = "🧩",
                    html = "<html><body>x</body></html>",
                )
            ),
            newId = { "fresh-id" },
        )

        assertEquals("fresh-id", plan.modules.single().id)
        assertEquals(1, plan.reidentified)
    }
}
