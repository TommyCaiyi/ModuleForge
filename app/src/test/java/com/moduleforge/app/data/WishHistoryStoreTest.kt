package com.moduleforge.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class WishHistoryStoreTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearStorage() {
        File(app.filesDir, "wish").deleteRecursively()
    }

    @Test
    fun `submitted wishes persist text time and outcome across store instances`() {
        WishHistoryStore(app).append("做一个喝水提醒", at = 1_700_000_000_000L)

        val reloaded = WishHistoryStore(app).loadAll().single()
        assertEquals("做一个喝水提醒", reloaded.text)
        assertEquals(1_700_000_000_000L, reloaded.createdAt)
        assertEquals(WishOutcome.PENDING, reloaded.outcome)
    }

    @Test
    fun `outcome is updated when the wish finishes`() {
        val store = WishHistoryStore(app)
        val entry = store.append("做一个番茄钟", at = 1L)
        store.updateOutcome(entry.id, WishOutcome.SUCCESS)

        assertEquals(WishOutcome.SUCCESS, WishHistoryStore(app).loadAll().single().outcome)
    }

    @Test
    fun `keeps only the most recent entries`() {
        val store = WishHistoryStore(app)
        repeat(WishHistoryStore.MAX_ENTRIES + 5) { store.append("愿望-$it", at = it.toLong()) }

        val all = store.loadAll()
        assertEquals(WishHistoryStore.MAX_ENTRIES, all.size)
        assertEquals("愿望-5", all.first().text)
    }

    @Test
    fun `blank wish is rejected and unknown outcome falls back to pending`() {
        runCatching { WishHistoryStore(app).append("   ") }
            .let { assertTrue(it.isFailure) }

        File(app.filesDir, "wish").mkdirs()
        File(app.filesDir, "wish/history.json").writeText(
            """[{"id":"a","text":"做一个清单","createdAt":1,"outcome":"WHATEVER"}]"""
        )
        assertEquals(WishOutcome.PENDING, WishHistoryStore(app).loadAll().single().outcome)
    }
}
