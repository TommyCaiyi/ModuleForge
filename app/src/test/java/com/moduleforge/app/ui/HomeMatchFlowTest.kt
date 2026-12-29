package com.moduleforge.app.ui

import kotlinx.coroutines.Dispatchers
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.moduleforge.app.data.LlmSettings
import com.moduleforge.app.llm.GenerationException
import com.moduleforge.app.llm.GenerationProgress
import com.moduleforge.app.llm.GeneratedModule
import com.moduleforge.app.llm.ImagePayload
import com.moduleforge.app.llm.MatchOutcome
import com.moduleforge.app.llm.MatchCandidate
import com.moduleforge.app.llm.MatchProgress
import com.moduleforge.app.llm.ModuleCandidate
import com.moduleforge.app.llm.ModuleGenerator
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

/**
 * 首页许愿流程：先匹配现成模块，再决定是否生成。
 * 覆盖命中、未命中、跳过、匹配失败降级、模块库为空、未配置 Key 这几条路径。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class HomeMatchFlowTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearStorage() {
        File(app.filesDir, "modules").deleteRecursively()
    }

    // ------------------------------------------------------------ 命中

    @Test
    fun `hit stops before generating and keeps the target module`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply {
            outcome = MatchOutcome.Hit("mod-focus", "番茄钟", "已有专注计时")
        }
        val vm = newViewModel(fake)

        vm.startWish("想要一个能帮我专注 25 分钟的工具")

        awaitCondition { vm.matchState.value is MatchState.Hit }
        val hit = vm.matchState.value as MatchState.Hit
        assertEquals("mod-focus", hit.moduleId)
        assertEquals("番茄钟", hit.moduleName)
        // 命中结果带着本次提交的原文：点「打开这个魔方」时复制的是它，不是模块名或摘要
        assertEquals("想要一个能帮我专注 25 分钟的工具", hit.wish)
        assertEquals(1, fake.matchCalls)
        // 命中就不生成：既不新增模块，也不进入生成状态
        assertEquals(0, fake.generateCalls)
        assertTrue(vm.genState.value is GenState.Idle)
        assertEquals(1, vm.modules.value.size)
    }

    // ------------------------------------------------------------ 部分命中

    private fun partial(vararg specs: Triple<String, Int, List<String>>): MatchOutcome.Partial =
        MatchOutcome.Partial(
            specs.map { (id, coverage, missing) ->
                MatchCandidate(
                    moduleId = id,
                    moduleName = if (id == "mod-focus") "番茄钟" else "记账本",
                    reason = "能覆盖一部分",
                    covered = listOf("专注计时"),
                    missing = missing,
                    coverage = coverage,
                )
            }
        )

    @Test
    fun `partial match shows the card and does not generate`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        seedModule(id = "mod-ledger", name = "记账本", description = "记录收支")
        val fake = FakeGenerator().apply {
            outcome = partial(
                Triple("mod-focus", 70, listOf("统计报表")),
                Triple("mod-ledger", 30, listOf("专注计时", "休息提醒")),
            )
        }
        val vm = newViewModel(fake)

        vm.startWish("专注计时，还要能出统计报表")

        awaitCondition { vm.matchState.value is MatchState.Partial }
        val state = vm.matchState.value as MatchState.Partial
        assertEquals(0, state.index)
        assertEquals(2, state.candidates.size)
        assertEquals("mod-focus", state.current.moduleId)
        assertEquals(0, fake.generateCalls)
    }

    @Test
    fun `switching candidate keeps all three actions on the new candidate`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        seedModule(id = "mod-ledger", name = "记账本", description = "记录收支")
        val fake = FakeGenerator().apply {
            outcome = partial(
                Triple("mod-focus", 70, listOf("统计报表")),
                Triple("mod-ledger", 30, listOf("专注计时")),
            )
        }
        val vm = newViewModel(fake)
        vm.startWish("专注计时，还要能出统计报表")
        awaitCondition { vm.matchState.value is MatchState.Partial }

        vm.switchMatchCandidate()
        assertEquals("mod-ledger", (vm.matchState.value as MatchState.Partial).current.moduleId)

        vm.redoWithMatchCandidate()

        awaitCondition { fake.generateCalls == 1 }
        assertTrue(fake.lastPreviousHtml.orEmpty().contains("记账本"))
    }

    @Test
    fun `create from the card generates a brand new module`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply {
            outcome = partial(Triple("mod-focus", 30, listOf("统计报表")))
        }
        val vm = newViewModel(fake)
        vm.startWish("专注计时，还要能出统计报表")
        awaitCondition { vm.matchState.value is MatchState.Partial }

        vm.createFromMatchCandidate()

        awaitCondition { fake.generateCalls == 1 }
        assertEquals(null, fake.lastPreviousHtml)
        assertEquals(false, fake.lastFusionFlag)
    }

    @Test
    fun `opening the candidate does not generate`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply {
            outcome = partial(Triple("mod-focus", 70, listOf("统计报表")))
        }
        val vm = newViewModel(fake)
        vm.startWish("专注计时，还要能出统计报表")
        awaitCondition { vm.matchState.value is MatchState.Partial }

        vm.markMatchOpened()

        assertTrue(vm.matchState.value is MatchState.Idle)
        assertEquals(0, fake.generateCalls)
    }

    @Test
    fun `fusion redo takes the description from the same single response`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply {
            outcome = partial(Triple("mod-focus", 70, listOf("统计报表")))
            generatedDescription = "专注计时与统计报表一体的效率工具"
        }
        val vm = newViewModel(fake)
        vm.startWish("专注计时，还要能出统计报表")
        awaitCondition { vm.matchState.value is MatchState.Partial }

        vm.redoWithMatchCandidate()

        awaitCondition { vm.genState.value is GenState.Success }
        // 只发一次生成请求，且带上了融合标记
        assertEquals(1, fake.generateCalls)
        assertEquals(true, fake.lastFusionFlag)
        assertEquals(
            "专注计时与统计报表一体的效率工具",
            vm.modules.value.first { it.id == "mod-focus" }.description,
        )
    }

    @Test
    fun `plain redo keeps the existing description`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply { generatedDescription = "模型随口给的新描述" }
        val vm = newViewModel(fake)

        vm.generate("加一个统计报表", "mod-focus")

        awaitCondition { vm.genState.value is GenState.Success }
        assertEquals(false, fake.lastFusionFlag)
        assertEquals("25 分钟专注计时", vm.modules.value.first { it.id == "mod-focus" }.description)
    }

    @Test
    fun `fusion without description keeps the old one and reports it`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply {
            outcome = partial(Triple("mod-focus", 70, listOf("统计报表")))
            generatedDescription = ""
        }
        val vm = newViewModel(fake)
        vm.startWish("专注计时，还要能出统计报表")
        awaitCondition { vm.matchState.value is MatchState.Partial }

        vm.redoWithMatchCandidate()

        awaitCondition { vm.genState.value is GenState.Success }
        val state = vm.genState.value as GenState.Success
        assertEquals("25 分钟专注计时", vm.modules.value.first { it.id == "mod-focus" }.description)
        assertTrue(state.notice.orEmpty().contains("未返回新的模块描述"))
    }

    @Test
    fun `unchecked resubmit while a hit is shown matches again and keeps the hit`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply {
            outcome = MatchOutcome.Hit("mod-focus", "番茄钟", "已有专注计时")
        }
        val vm = newViewModel(fake)

        vm.startWish("专注计时")
        awaitCondition { vm.matchState.value is MatchState.Hit }

        // 未勾选时再点一次仍然先匹配（不会自己变成「跳过」）
        vm.startWish("专注计时")

        awaitCondition { fake.matchCalls == 2 }
        assertEquals(2, fake.matchCalls)
        assertEquals(0, fake.generateCalls)
        assertTrue(vm.matchState.value is MatchState.Hit)
    }

    @Test
    fun `checked skip generates directly even when a module would match`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply {
            outcome = MatchOutcome.Hit("mod-focus", "番茄钟", "已有专注计时")
        }
        val vm = newViewModel(fake)
        assertFalse("默认不勾选", vm.skipMatching.value)

        vm.setSkipMatching(true)
        vm.startWish("专注计时")

        awaitCondition { vm.genState.value is GenState.Success }
        assertEquals(0, fake.matchCalls)
        assertEquals(1, fake.generateCalls)
        assertEquals(2, vm.modules.value.size)
        assertEquals(MatchState.Idle, vm.matchState.value)
    }

    @Test
    fun `skip choice is kept in memory across page resets`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val vm = newViewModel(FakeGenerator())

        vm.setSkipMatching(true)
        // 离开首页（onDispose 会重置生成/匹配状态）不应清掉勾选
        vm.resetGenState()

        assertTrue(vm.skipMatching.value)
    }

    // ------------------------------------------------------------ 未命中

    @Test
    fun `miss falls through to the original generation flow`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply { outcome = MatchOutcome.None }
        val vm = newViewModel(fake)

        vm.startWish("查明天会不会下雨")

        awaitCondition { vm.genState.value is GenState.Success }
        assertEquals(1, fake.matchCalls)
        assertEquals(1, fake.generateCalls)
        assertEquals("新魔方", vm.modules.value.first().name)
        assertEquals(MatchState.Idle, vm.matchState.value)
    }

    // ------------------------------------------------------------ 勾选 / 跳过

    @Test
    fun `toggling the box during matching does not interrupt the request`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val gate = CompletableDeferred<Unit>()
        val fake = FakeGenerator().apply {
            this.gate = gate
            outcome = MatchOutcome.None
        }
        val vm = newViewModel(fake)

        vm.startWish("查天气")
        awaitCondition { vm.matchState.value is MatchState.Running }

        // 匹配进行中勾选：当前请求继续跑，勾选只对下次点击生效
        vm.setSkipMatching(true)

        assertTrue(vm.matchState.value is MatchState.Running)
        assertEquals(0, fake.generateCalls)

        gate.complete(Unit)

        awaitCondition { vm.genState.value is GenState.Success }
        // 本次仍然走完了匹配（未命中后才生成）
        assertEquals(1, fake.matchCalls)
        assertEquals(1, fake.generateCalls)
        assertTrue(vm.skipMatching.value)
    }

    @Test
    fun `cancel matching goes back to editing without generating`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply { gate = CompletableDeferred() }
        val vm = newViewModel(fake)

        vm.startWish("专注计时")
        awaitCondition { vm.matchState.value is MatchState.Running }

        vm.cancelMatching()

        awaitCondition { vm.matchState.value is MatchState.Idle }
        assertEquals(0, fake.generateCalls)
        assertTrue(vm.genState.value is GenState.Idle)
    }

    // ------------------------------------------------------------ 匹配失败降级

    @Test
    fun `match failure keeps the user unblocked and can still generate`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply {
            error = GenerationException("网络请求失败：连接被中断。请检查网络后重试。")
        }
        val vm = newViewModel(fake)

        vm.startWish("专注计时")

        awaitCondition { vm.matchState.value is MatchState.Failed }
        val failed = vm.matchState.value as MatchState.Failed
        assertTrue(failed.message.contains("网络请求失败"))
        assertEquals(0, fake.generateCalls)
        assertTrue(vm.genState.value is GenState.Idle)

        // 失败后勾选「跳过匹配，直接生成」再点一次，可以继续生成
        vm.setSkipMatching(true)
        vm.startWish("专注计时")

        awaitCondition { vm.genState.value is GenState.Success }
        assertEquals(1, fake.generateCalls)
        assertEquals(1, fake.matchCalls)
    }

    @Test
    fun `retry after failure matches even when skip is checked`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply { error = GenerationException("匹配结果不是合法 JSON") }
        val vm = newViewModel(fake)

        vm.startWish("专注计时")
        awaitCondition { vm.matchState.value is MatchState.Failed }
        assertEquals(1, fake.matchCalls)

        fake.error = null
        fake.outcome = MatchOutcome.Hit("mod-focus", "番茄钟", "已有专注计时")
        // 「重试匹配」按按钮语义走匹配，即使勾了「跳过匹配」也照常匹配
        vm.setSkipMatching(true)
        vm.retryMatching("专注计时")

        awaitCondition { vm.matchState.value is MatchState.Hit }
        assertEquals(2, fake.matchCalls)
        assertEquals(0, fake.generateCalls)
    }

    @Test
    fun `unparsable match answer degrades to a retryable failure`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        // 用真实解析器验证「模型没按约定输出」不会把用户卡住
        val fake = FakeGenerator().apply { parseFailure = true }
        val vm = newViewModel(fake)

        vm.startWish("专注计时")

        awaitCondition { vm.matchState.value is MatchState.Failed }
        assertTrue((vm.matchState.value as MatchState.Failed).message.contains("暂时无法判断"))
        assertEquals(0, fake.generateCalls)
    }

    // ------------------------------------------------------------ 模块库为空 / 未配置 Key

    @Test
    fun `empty library generates without any match request`() {
        val fake = FakeGenerator()
        val vm = newViewModel(fake)

        vm.startWish("查明天会不会下雨")

        awaitCondition { vm.genState.value is GenState.Success }
        assertEquals(0, fake.matchCalls)
        assertEquals(1, fake.generateCalls)
    }

    @Test
    fun `missing api key skips matching and keeps the existing key error`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val vm = newViewModel(ModuleGenerator())
        vm.saveSettings(LlmSettings(apiKey = ""))

        vm.startWish("专注计时")

        awaitCondition { vm.genState.value is GenState.Error }
        val error = (vm.genState.value as GenState.Error).message
        assertTrue("应当沿用原有的 Key 提示", error.contains("API Key"))
        assertEquals(MatchState.Idle, vm.matchState.value)
    }

    // ------------------------------------------------------------ 提示过期

    @Test
    fun `editing the wish clears an outdated hit notice`() {
        seedModule(id = "mod-focus", name = "番茄钟", description = "25 分钟专注计时")
        val fake = FakeGenerator().apply {
            outcome = MatchOutcome.Hit("mod-focus", "番茄钟", "已有专注计时")
        }
        val vm = newViewModel(fake)

        vm.startWish("专注计时")
        awaitCondition { vm.matchState.value is MatchState.Hit }

        vm.clearMatchNotice()
        assertEquals(MatchState.Idle, vm.matchState.value)
        // 只收起提示，不会顺手生成
        assertEquals(0, fake.generateCalls)
    }

    // ------------------------------------------------------------ helpers

    private fun newViewModel(fake: ModuleGenerator): AppViewModel {
        val vm = AppViewModel(app, fake, io = Dispatchers.Unconfined)
        // 匹配只在配置了 Key 时才发起，测试里给一个假 Key（不会真的联网）
        if (fake is FakeGenerator) vm.saveSettings(LlmSettings(apiKey = "sk-test-key"))
        return vm
    }

    /** viewModelScope 跑在主线程上，这里手动推进 Looper 直到条件成立。 */
    private fun awaitCondition(timeoutMs: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(5)
        }
        assertTrue("等待状态变化超时", condition())
    }

    private fun seedModule(id: String, name: String, description: String) {
        val root = File(app.filesDir, "modules").apply { mkdirs() }
        val dir = File(root, id).apply { mkdirs() }
        File(dir, "index.html").writeText("<!DOCTYPE html><html><body>$name</body></html>")
        val now = System.currentTimeMillis()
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
                put("description", description)
                put("requirement", "测试需求")
                put("createdAt", now)
                put("updatedAt", now)
            }
        )
        indexFile.writeText(array.toString())
    }

    private class FakeGenerator : ModuleGenerator() {
        var matchCalls = 0
        var generateCalls = 0
        var gate: CompletableDeferred<Unit>? = null
        var outcome: MatchOutcome = MatchOutcome.None
        var error: Exception? = null

        /** 模拟「模型输出不符合约定」，走真实的 JSON 解析失败路径。 */
        var parseFailure = false

        /** 模型在生成响应里给的描述；融合改造用它覆盖模块描述。 */
        var generatedDescription = "计时与统计一体的专注工具"
        var lastFusionFlag: Boolean? = null
        var lastPreviousHtml: String? = null

        override suspend fun matchExistingModule(
            settings: LlmSettings,
            requirement: String,
            modules: List<ModuleCandidate>,
            onProgress: (MatchProgress) -> Unit,
        ): MatchOutcome {
            matchCalls++
            onProgress(MatchProgress(elapsedMs = 120, receivedChars = 8))
            gate?.await()
            error?.let { throw it }
            if (parseFailure) return parseMatchOutcome("抱歉，我判断不了。", modules)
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
            generateCalls++
            lastFusionFlag = fusionDescription
            lastPreviousHtml = previousHtml
            onProgress(GenerationProgress(contentChars = 12, contentTail = "{\"name\":"))
            return GeneratedModule(
                name = "新魔方",
                description = generatedDescription,
                html = "<!DOCTYPE html><html><body>generated</body></html>",
            )
        }
    }
}
