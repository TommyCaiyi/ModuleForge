package com.moduleforge.app.ui

import kotlinx.coroutines.Dispatchers
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.CachedRecommendation
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.data.RecommendationCache
import com.moduleforge.app.data.WishHistoryStore
import com.moduleforge.app.data.WishOutcome
import com.moduleforge.app.llm.GeneratedModule
import com.moduleforge.app.llm.GenerationException
import com.moduleforge.app.llm.GenerationProgress
import com.moduleforge.app.llm.ImagePayload
import com.moduleforge.app.llm.LocalWishTemplates
import com.moduleforge.app.llm.MatchOutcome
import com.moduleforge.app.llm.MatchProgress
import com.moduleforge.app.llm.ModuleCandidate
import com.moduleforge.app.llm.ModuleGenerator
import com.moduleforge.app.llm.RecommendationResult
import com.moduleforge.app.llm.WishAdvisor
import com.moduleforge.app.llm.WishContext
import com.moduleforge.app.data.WishEntry
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime

/** 愿望历史结果落盘、推荐缓存复用与刷新、空历史/未配置兜底。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class WishRecommendationFlowTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val now = LocalDateTime.of(2026, 12, 17, 14, 32)

    @Before
    fun clearStorage() {
        File(app.filesDir, "modules").deleteRecursively()
        File(app.filesDir, "wish").deleteRecursively()
    }

    @Test
    fun `successful matched and failed wishes are recorded with their outcome`() {
        val success = newViewModel(FakeGenerator())
        success.startWish("做一个喝水提醒")
        awaitCondition { success.genState.value is GenState.Success }
        assertEquals(WishOutcome.SUCCESS, WishHistoryStore(app).loadAll().single().outcome)

        File(app.filesDir, "modules").deleteRecursively()
        File(app.filesDir, "wish").deleteRecursively()
        seedModule("mod-focus", "番茄钟")
        val matched = newViewModel(
            FakeGenerator().apply { outcome = MatchOutcome.Hit("mod-focus", "番茄钟", "已有计时") }
        )
        matched.startWish("专注计时")
        awaitCondition { matched.matchState.value is MatchState.Hit }
        assertEquals(WishOutcome.MATCHED, WishHistoryStore(app).loadAll().single().outcome)

        File(app.filesDir, "modules").deleteRecursively()
        File(app.filesDir, "wish").deleteRecursively()
        val failed = newViewModel(FakeGenerator().apply { error = GenerationException("服务不可用") })
        failed.startWish("做一个喝水提醒")
        awaitCondition { failed.genState.value is GenState.Error }
        assertEquals(WishOutcome.FAILED, WishHistoryStore(app).loadAll().single().outcome)
    }

    @Test
    fun `re-entering within ten minutes reuses the batch and requests again after ten minutes`() {
        WishHistoryStore(app).append("做一个喝水提醒", at = 1L)
        val advisor = FakeAdvisor()
        var clock = now
        val vm = newViewModel(FakeGenerator(), advisor) { clock }

        vm.ensureRecommendations()
        awaitCondition { advisor.calls == 1 && !vm.recommendations.value.loading }

        // 同一次停留内的重组/旋转重建不会重复请求
        vm.ensureRecommendations()
        vm.ensureRecommendations()
        assertEquals(1, advisor.calls)

        // 离开 9 分钟后回来：直接复用上次推荐，不发请求，也不闪骨架
        vm.onHomeLeft()
        clock = now.plusMinutes(9)
        vm.ensureRecommendations()
        assertEquals(1, advisor.calls)
        assertFalse(vm.recommendations.value.loading)
        assertEquals(listOf("做一个测试愿望"), vm.recommendations.value.items)
        assertTrue(vm.recommendations.value.fromAi)

        // 满 10 分钟后回来：才自动请求
        vm.onHomeLeft()
        clock = now.plusMinutes(10)
        vm.ensureRecommendations()
        awaitCondition { advisor.calls == 2 }
    }

    @Test
    fun `entering shows a skeleton and replaces it when the request completes`() {
        WishHistoryStore(app).append("做一个喝水提醒", at = 1L)
        val gate = CompletableDeferred<Unit>()
        val advisor = FakeAdvisor().apply {
            result = RecommendationResult(listOf("想记录今天的花销"), fromAi = true)
            this.gate = gate
        }
        val vm = newViewModel(FakeGenerator(), advisor) { now }

        vm.ensureRecommendations()
        awaitCondition { advisor.calls == 1 && vm.recommendations.value.loading }
        // 请求未完成：旧条目清空，只保留与条目数一致的骨架
        assertTrue(vm.recommendations.value.items.isEmpty())
        assertEquals(3, vm.recommendations.value.skeletonCount)
        assertFalse(vm.recommendations.value.fromAi)
        // 加载中重复进入不会叠加请求
        vm.ensureRecommendations()
        assertEquals(1, advisor.calls)

        gate.complete(Unit)
        awaitCondition { !vm.recommendations.value.loading }
        assertEquals(listOf("想记录今天的花销"), vm.recommendations.value.items)
        assertTrue(vm.recommendations.value.fromAi)
    }

    @Test
    fun `re-entering on a new day still requests a new batch`() {
        WishHistoryStore(app).append("做一个喝水提醒", at = 1L)
        val advisor = FakeAdvisor()
        var clock = now
        val vm = newViewModel(FakeGenerator(), advisor) { clock }

        vm.ensureRecommendations()
        awaitCondition { advisor.calls == 1 }
        vm.onHomeLeft()

        clock = now.plusDays(1)
        vm.ensureRecommendations()
        awaitCondition { advisor.calls == 2 }
    }

    @Test
    fun `empty history and missing key fall back locally without calling the model`() {
        val advisor = FakeAdvisor()
        val vm = newViewModel(FakeGenerator(), advisor) { now }
        vm.ensureRecommendations()

        assertEquals(0, advisor.calls)
        assertFalse(vm.recommendations.value.loading)
        assertEquals(3, vm.recommendations.value.items.size)
        assertTrue(vm.recommendations.value.notice.orEmpty().contains("还没有愿望记录"))

        WishHistoryStore(app).append("做一个喝水提醒", at = 1L)
        val noKeyAdvisor = FakeAdvisor()
        val noKey = AppViewModel(
            app, FakeGenerator(), noKeyAdvisor, nowProvider = { now }, io = Dispatchers.Unconfined
        )
        noKey.saveSettings(LlmSettings())
        noKey.ensureRecommendations()
        assertEquals(0, noKeyAdvisor.calls)
        assertTrue(noKey.recommendations.value.notice.orEmpty().contains("未配置 API Key"))
    }

    @Test
    fun `first recorded wish enables an ai recommendation on the next home visit`() {
        val advisor = FakeAdvisor()
        val vm = newViewModel(FakeGenerator(), advisor) { now }
        vm.ensureRecommendations()
        assertEquals(0, advisor.calls)

        vm.startWish("做一个喝水提醒")
        awaitCondition { vm.genState.value is GenState.Success }

        // 生成成功后离开首页，再回来时重新请求推荐
        vm.onHomeLeft()
        vm.ensureRecommendations()
        awaitCondition { advisor.calls == 1 }
        assertTrue(vm.recommendations.value.fromAi)
    }

    @Test
    fun `manual refresh requests the model again and replaces the shown batch`() {
        WishHistoryStore(app).append("做一个喝水提醒", at = 1L)
        val advisor = FakeAdvisor().apply {
            result = RecommendationResult(listOf("旧的模型推荐"), fromAi = true)
        }
        val vm = newViewModel(FakeGenerator(), advisor) { now }
        vm.ensureRecommendations()
        awaitCondition { advisor.calls == 1 && vm.recommendations.value.items == listOf("旧的模型推荐") }

        advisor.result = RecommendationResult(listOf("新的模型推荐"), fromAi = true)
        vm.refreshRecommendations()
        awaitCondition { advisor.calls == 2 && vm.recommendations.value.items == listOf("新的模型推荐") }

        assertTrue(vm.recommendations.value.fromAi)
        assertEquals(listOf("新的模型推荐"), RecommendationCache(app).load()?.suggestions)
    }

    @Test
    fun `failed refresh keeps the previous ai batch and never falls back to local`() {
        WishHistoryStore(app).append("做一个喝水提醒", at = 1L)
        val advisor = FakeAdvisor().apply {
            result = RecommendationResult(listOf("旧的模型推荐"), fromAi = true)
        }
        val vm = newViewModel(FakeGenerator(), advisor) { now }
        vm.ensureRecommendations()
        awaitCondition { advisor.calls == 1 && vm.recommendations.value.items == listOf("旧的模型推荐") }

        val local = LocalWishTemplates.forContext(WishContext.from(now))
        advisor.result = RecommendationResult(
            suggestions = local,
            fromAi = false,
            notice = "推荐请求超时，已用本地建议代替。",
        )
        vm.refreshRecommendations()
        awaitCondition { advisor.calls == 2 && !vm.recommendations.value.loading }

        assertEquals(listOf("旧的模型推荐"), vm.recommendations.value.items)
        assertTrue(vm.recommendations.value.fromAi)
        assertTrue(vm.recommendations.value.notice.orEmpty().contains("刷新失败"))
        assertFalse(vm.recommendations.value.items == local)
    }

    @Test
    fun `local fallback only appears when no ai batch has ever succeeded`() {
        WishHistoryStore(app).append("做一个喝水提醒", at = 1L)
        val local = LocalWishTemplates.forContext(WishContext.from(now))
        val advisor = FakeAdvisor().apply {
            result = RecommendationResult(
                suggestions = local,
                fromAi = false,
                notice = "推荐暂时不可用，已用本地建议代替：网络请求失败。",
            )
        }
        val vm = newViewModel(FakeGenerator(), advisor) { now }
        vm.ensureRecommendations()
        awaitCondition { advisor.calls == 1 && !vm.recommendations.value.loading }

        assertEquals(local, vm.recommendations.value.items)
        assertFalse(vm.recommendations.value.fromAi)
        assertTrue(vm.recommendations.value.notice.orEmpty().contains("本地建议"))
    }

    @Test
    fun `failed refresh does not overwrite the cached successful batch`() {
        WishHistoryStore(app).append("做一个喝水提醒", at = 1L)
        val advisor = FakeAdvisor().apply {
            result = RecommendationResult(listOf("缓存里的模型推荐"), fromAi = true)
        }
        val vm = newViewModel(FakeGenerator(), advisor) { now }
        vm.ensureRecommendations()
        awaitCondition { advisor.calls == 1 }

        advisor.result = RecommendationResult(
            suggestions = LocalWishTemplates.forContext(WishContext.from(now)),
            fromAi = false,
            notice = "推荐请求超时，已用本地建议代替。",
        )
        vm.refreshRecommendations()
        awaitCondition { advisor.calls == 2 && !vm.recommendations.value.loading }

        val cached = RecommendationCache(app).load()
        assertEquals(listOf("缓存里的模型推荐"), cached?.suggestions)
        assertTrue(cached?.fromAi == true)

        // 同一时段重新进首页，会再次请求；请求失败时用缓存里的成功推荐恢复
        val reopenedAdvisor = FakeAdvisor().apply {
            result = RecommendationResult(
                suggestions = LocalWishTemplates.forContext(WishContext.from(now)),
                fromAi = false,
                notice = "推荐请求超时，已用本地建议代替。",
            )
        }
        val reopenClock = now.plusMinutes(11)
        val reopened = newViewModel(FakeGenerator(), reopenedAdvisor) { reopenClock }
        reopened.ensureRecommendations()
        awaitCondition { reopenedAdvisor.calls == 1 && !reopened.recommendations.value.loading }
        assertEquals(listOf("缓存里的模型推荐"), reopened.recommendations.value.items)
        assertTrue(reopened.recommendations.value.fromAi)
    }

    @Test
    fun `cache refuses to save local fallback over a successful batch`() {
        val cache = RecommendationCache(app)
        cache.save(
            CachedRecommendation(
                suggestions = listOf("成功的模型推荐"),
                createdAt = 1L,
                dayKey = "2026-12-17",
                slotKey = "AFTERNOON",
                fromAi = true,
            )
        )
        cache.save(
            CachedRecommendation(
                suggestions = listOf("本地建议"),
                createdAt = 2L,
                dayKey = "2026-12-17",
                slotKey = "AFTERNOON",
                fromAi = false,
            )
        )

        assertEquals(listOf("成功的模型推荐"), cache.load()?.suggestions)
    }

    @Test
    fun `process restart within ten minutes shows the cached batch without request or skeleton`() {
        WishHistoryStore(app).append("做一个喝水提醒", at = 1L)
        val first = FakeAdvisor().apply {
            result = RecommendationResult(listOf("缓存里的模型推荐"), fromAi = true)
        }
        val vm = newViewModel(FakeGenerator(), first) { now }
        vm.ensureRecommendations()
        awaitCondition { first.calls == 1 && vm.recommendations.value.items == listOf("缓存里的模型推荐") }

        // 模拟进程重启：只靠磁盘里的推荐与 lastAttemptAt，构造完成首帧就该有内容
        val second = FakeAdvisor()
        val restarted = newViewModel(FakeGenerator(), second) { now.plusMinutes(3) }
        assertEquals(listOf("缓存里的模型推荐"), restarted.recommendations.value.items)
        assertFalse(restarted.recommendations.value.loading)
        assertTrue(restarted.recommendations.value.fromAi)

        restarted.ensureRecommendations()
        assertEquals("10 分钟内不得再请求", 0, second.calls)
        assertEquals(listOf("缓存里的模型推荐"), restarted.recommendations.value.items)
        assertFalse(restarted.recommendations.value.loading)
    }

    @Test
    fun `last attempt time persists even when there is no successful batch`() {
        val cache = RecommendationCache(app)
        assertEquals(0L, cache.lastAttemptAt())

        cache.markAttempt(123_456L)

        assertEquals(123_456L, RecommendationCache(app).lastAttemptAt())
        // 只有请求时间、没有成功推荐：节流时间保留，推荐缓存仍为空
        assertTrue(RecommendationCache(app).load() == null)
    }

    private fun newViewModel(
        generator: ModuleGenerator,
        advisor: WishAdvisor = FakeAdvisor(),
        nowProvider: () -> LocalDateTime = { now },
    ): AppViewModel {
        val vm = AppViewModel(app, generator, advisor, nowProvider, io = Dispatchers.Unconfined)
        vm.saveSettings(LlmSettings(apiKey = "sk-test-key"))
        return vm
    }

    private fun awaitCondition(timeoutMs: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(5)
        }
        assertTrue("等待状态变化超时", condition())
    }

    private fun seedModule(id: String, name: String) {
        val root = File(app.filesDir, "modules").apply { mkdirs() }
        File(root, id).mkdirs()
        File(root, "$id/index.html").writeText("<!DOCTYPE html><html><body>$name</body></html>")
        val nowMillis = System.currentTimeMillis()
        val indexFile = File(root, "index.json")
        val array = if (indexFile.exists()) {
            runCatching { JSONArray(indexFile.readText()) }.getOrDefault(JSONArray())
        } else {
            JSONArray()
        }
        array.put(
            JSONObject().apply {
                put("id", id)
                put("name", name)
                put("description", "")
                put("requirement", "测试需求")
                put("createdAt", nowMillis)
                put("updatedAt", nowMillis)
            }
        )
        indexFile.writeText(array.toString())
    }

    private class FakeAdvisor : WishAdvisor() {
        var calls = 0
        var gate: CompletableDeferred<Unit>? = null
        var result = RecommendationResult(listOf("做一个测试愿望"), fromAi = true)

        override suspend fun recommend(
            settings: LlmSettings,
            history: List<WishEntry>,
            context: WishContext,
        ): RecommendationResult {
            calls++
            gate?.await()
            return result
        }
    }

    private class FakeGenerator : ModuleGenerator() {
        var outcome: MatchOutcome = MatchOutcome.None
        var error: Exception? = null

        override suspend fun matchExistingModule(
            settings: LlmSettings,
            requirement: String,
            modules: List<ModuleCandidate>,
            onProgress: (MatchProgress) -> Unit,
        ): MatchOutcome {
            onProgress(MatchProgress(elapsedMs = 10, receivedChars = 1))
            return outcome
        }

        override suspend fun generateStream(
            settings: LlmSettings,
            requirement: String,
            previousHtml: String?,
            previousUsesAi: Boolean?,
            previousEmoji: String?,
            images: List<ImagePayload>,
            fusionDescription: Boolean,
            onProgress: (GenerationProgress) -> Unit,
        ): GeneratedModule {
            error?.let { throw it }
            onProgress(GenerationProgress(contentChars = 8))
            return GeneratedModule(
                name = "新魔方",
                description = "按愿望生成",
                html = "<!DOCTYPE html><html><body>generated</body></html>",
            )
        }
    }
}
