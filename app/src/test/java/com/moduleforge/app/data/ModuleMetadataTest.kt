package com.moduleforge.app.data

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ModuleMetadataTest {

    @Test
    fun `usesAI survives repository round trip and old data defaults to false`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val repo = ModuleRepository(context)
        val now = System.currentTimeMillis()
        val modules = listOf(
            Module("a", "带 AI", "", "", now, now, usesAI = true),
            Module("b", "普通", "", "", now, now),
        )
        repo.saveAll(modules)

        val loaded = repo.loadAll()
        assertEquals(2, loaded.size)
        assertTrue(loaded[0].usesAI)
        assertFalse(loaded[1].usesAI)
    }

    @Test
    fun `emoji defaults for legacy data and survives round trip`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val root = File(app.filesDir, "modules").apply { mkdirs() }
        root.deleteRecursively()
        root.mkdirs()
        File(root, "index.json").writeText(
            """[{"id":"old","name":"旧模块","description":"","requirement":"","createdAt":1,"updatedAt":2}]"""
        )
        val repo = ModuleRepository(app)
        assertEquals(ModuleEmoji.DEFAULT, repo.loadAll().single().emoji)

        val updated = repo.loadAll().map { it.copy(emoji = "📅") }
        repo.saveAll(updated)
        assertEquals("📅", repo.loadAll().single().emoji)
    }
}
