package com.moduleforge.app.ui

import kotlinx.coroutines.Dispatchers
import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleRepository
import com.moduleforge.app.web.AiHost
import com.moduleforge.app.web.NativeBridge
import com.moduleforge.app.web.RenderCompatStore
import com.moduleforge.app.web.RenderStrategy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 删除模块必须把它按 id 存在宿主侧的数据一起清掉：
 * `module_kv_<id>` 与渲染兼容策略。否则合集往返（id 原样保留）重新导入后旧数据会「复活」。
 */
@RunWith(RobolectricTestRunner::class)
class DeleteModuleCleanupTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val host by lazy { AiHost(app) { LlmSettings() } }
    private val now = System.currentTimeMillis()

    private fun prepareModule(id: String, name: String = "我的清单") {
        File(app.filesDir, "modules").deleteRecursively()
        val repo = ModuleRepository(app)
        repo.saveAll(listOf(Module(id, name, "说明", "需求", now, now)))
        repo.writeHtml(id, "<!DOCTYPE html><html><body>old</body></html>")
    }

    private fun bridge(id: String) = NativeBridge(app, id, host, isForeground = { true }) {}

    @Test
    fun `delete clears kv and render cache of that module`() = runBlocking {
        prepareModule("m1")
        bridge("m1").setItem("score", "42")
        RenderCompatStore(app).remember("m1", RenderStrategy.SMALL_BUFFER)

        AppViewModel(app, Dispatchers.Unconfined).deleteModule("m1")

        assertNull(bridge("m1").getItem("score"))
        assertEquals(RenderStrategy.NATIVE, RenderCompatStore(app).strategyOf("m1"))
        assertTrue(ModuleRepository(app).loadAll().isEmpty())
    }

    @Test
    fun `reimporting the same id does not revive old data`() = runBlocking {
        prepareModule("m1")
        bridge("m1").setItem("score", "42")
        RenderCompatStore(app).remember("m1", RenderStrategy.SMALL_BUFFER)
        val vm = AppViewModel(app, Dispatchers.Unconfined)

        // 先整库导出（合集里保留模块 id），再删除，再把同一份合集导回来：id 会原样复活
        val sink = ByteArrayOutputStream()
        val uri = Uri.parse("content://moduleforge.test/export-${System.nanoTime()}")
        shadowOf(app.contentResolver).registerOutputStream(uri, sink)
        vm.exportAllTo(uri).getOrThrow()

        vm.deleteModule("m1")

        val file = File(app.cacheDir, "reimport-${System.nanoTime()}.json")
        file.writeBytes(sink.toByteArray())
        vm.importFrom(Uri.fromFile(file)).getOrThrow()

        assertEquals(listOf("m1"), vm.modules.value.map { it.id })
        assertNull(bridge("m1").getItem("score"))
        assertEquals(RenderStrategy.NATIVE, RenderCompatStore(app).strategyOf("m1"))
    }

    @Test
    fun `delete keeps other modules data`() = runBlocking {
        File(app.filesDir, "modules").deleteRecursively()
        val repo = ModuleRepository(app)
        repo.saveAll(
            listOf(
                Module("m1", "清单", "说明", "需求", now, now),
                Module("m2", "账本", "说明", "需求", now, now),
            )
        )
        repo.writeHtml("m1", "<!DOCTYPE html><html><body>a</body></html>")
        repo.writeHtml("m2", "<!DOCTYPE html><html><body>b</body></html>")
        bridge("m1").setItem("score", "42")
        bridge("m2").setItem("score", "7")
        RenderCompatStore(app).remember("m1", RenderStrategy.SMALL_BUFFER)
        RenderCompatStore(app).remember("m2", RenderStrategy.WEBGL1)

        AppViewModel(app, Dispatchers.Unconfined).deleteModule("m1")

        assertNull(bridge("m1").getItem("score"))
        assertEquals("7", bridge("m2").getItem("score"))
        assertEquals(RenderStrategy.NATIVE, RenderCompatStore(app).strategyOf("m1"))
        assertEquals(RenderStrategy.WEBGL1, RenderCompatStore(app).strategyOf("m2"))
        assertEquals(listOf("m2"), ModuleRepository(app).loadAll().map { it.id })
    }
}
