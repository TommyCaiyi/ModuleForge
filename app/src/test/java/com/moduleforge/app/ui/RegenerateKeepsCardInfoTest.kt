package com.moduleforge.app.ui

import kotlinx.coroutines.Dispatchers
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.data.Module
import com.moduleforge.app.data.ModuleRepository
import com.moduleforge.app.llm.GeneratedModule
import com.moduleforge.app.llm.GenerationProgress
import com.moduleforge.app.llm.ImagePayload
import com.moduleforge.app.llm.ModuleGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import android.os.Looper
import java.io.File

@RunWith(RobolectricTestRunner::class)
class RegenerateKeepsCardInfoTest {

    private class FakeGenerator(private val result: GeneratedModule) : ModuleGenerator() {
        override suspend fun generateStream(
            settings: LlmSettings,
            requirement: String,
            previousHtml: String?,
            previousUsesAi: Boolean?,
            previousEmoji: String?,
            images: List<ImagePayload>,
            fusionDescription: Boolean,
            onProgress: (GenerationProgress) -> Unit,
        ): GeneratedModule = result
    }

    @Test
    fun `regenerate keeps name description and order`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "modules").deleteRecursively()
        val repo = ModuleRepository(app)
        val now = System.currentTimeMillis()
        repo.saveAll(
            listOf(
                Module("b", "第二个", "第二个说明", "", now, now),
                Module("a", "我的清单", "原来的说明", "旧需求", now, now, emoji = "✅"),
            )
        )
        repo.writeHtml("a", "<html><body>old</body></html>")

        val vm = AppViewModel(
            app,
            io = Dispatchers.Unconfined,
            generator = FakeGenerator(
                GeneratedModule(
                    name = "模型起的新名字",
                    description = "模型写的新说明",
                    html = "<!DOCTYPE html><html><body>new</body></html>",
                    emoji = "📅",
                )
            ),
        )

        vm.generate("改成支持分类", "a")
        awaitGeneration(vm)

        val updated = vm.modules.value.first { it.id == "a" }
        assertEquals("我的清单", updated.name)
        assertEquals("原来的说明", updated.description)
        assertEquals(listOf("b", "a"), vm.modules.value.map { it.id })
        assertTrue(vm.readHtml("a").contains("new"))

        val reloaded = ModuleRepository(app).loadAll()
        assertEquals(listOf("b", "a"), reloaded.map { it.id })
        assertEquals("我的清单", reloaded.first { it.id == "a" }.name)
        assertEquals("原来的说明", reloaded.first { it.id == "a" }.description)
    }

    /** 落盘在 IO 线程：等 generate 真正结束再断言。 */
    private fun awaitGeneration(vm: AppViewModel): GenState {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            val state = vm.genState.value
            if (state !is GenState.Running) return state
            Thread.sleep(5)
        }
        return vm.genState.value
    }
}
