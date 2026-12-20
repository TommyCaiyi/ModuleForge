package com.moduleforge.app.web

import kotlin.math.abs
import kotlin.math.roundToInt

/** 一次像素取证后的处置决定。 */
sealed class RenderDecision {
    data class Pass(val strategy: RenderStrategy) : RenderDecision()
    data class Retry(val strategy: RenderStrategy) : RenderDecision()
    data class GiveUp(val reason: String) : RenderDecision()
    data class Unknown(val reason: String) : RenderDecision()
    data object Skipped : RenderDecision()
}

/** 单个策略的判定记录，用来告诉用户「试过哪几号、结果如何」。 */
data class RenderAttempt(
    val strategy: RenderStrategy,
    val dominantPct: Int,
    val offPct: Int,
    val flatPct: Int,
    val verdict: String,
    val bands: Int = 0,
) {
    fun line(): String =
        "S${strategy.id} ${strategy.title}：主色 $dominantPct% 异色 $offPct%" +
            " 平坦 $flatPct% 竖带 $bands → $verdict"
}

/**
 * 「像素判定 → 换下一号策略 → 重载 → 再判定」的状态机。
 *
 * 纯逻辑，不碰 Android API，单元测试里可以直接注入 PixelStats 走完整条链路：
 * 全同色 → 换策略；出现内容 → 停在这一号并记住。
 */
class RenderSession(
    val moduleId: String,
    savedStrategy: RenderStrategy,
    private val maxReloads: Int = 3,
) {
    var strategy: RenderStrategy = savedStrategy
        private set

    var reloads: Int = 0
        private set

    val attempts: MutableList<RenderAttempt> = mutableListOf()

    fun reset(savedStrategy: RenderStrategy) {
        strategy = savedStrategy
        reloads = 0
        attempts.clear()
    }

    fun observe(
        hasCanvas: Boolean,
        full: PixelStats?,
        center: PixelStats?,
    ): RenderDecision {
        if (full == null) {
            return RenderDecision.Unknown("取不到窗口像素")
        }
        if (full.blank) {
            return RenderDecision.Unknown("截图全透明（取证通道拿不到画面）")
        }
        if (!hasCanvas) {
            attempts += RenderAttempt(strategy, 0, 0, 0, "页面无画布")
            return RenderDecision.Skipped
        }
        val broken = full.noPicture || (center?.noPicture ?: false)
        val verdict = if (broken) "无画面" else "有画面"
        attempts += RenderAttempt(
            strategy = strategy,
            dominantPct = (full.dominantRatio * 100).roundToInt(),
            offPct = (full.offRatio * 100).roundToInt(),
            flatPct = (full.flatRatio * 100).roundToInt(),
            verdict = verdict,
            bands = full.bandCount,
        )
        if (!broken) return RenderDecision.Pass(strategy)

        val next = strategy.next()
        if (reloads >= maxReloads || next == null) {
            return RenderDecision.GiveUp(
                if (next == null) "策略已用尽（最深到 WebGL1）" else "已重载 $reloads 次仍同色",
            )
        }
        reloads++
        strategy = next
        return RenderDecision.Retry(next)
    }

    fun historyText(): String {
        if (attempts.isEmpty()) return "（尚未判定）"
        return attempts.joinToString("\n") { it.line() }
    }

    /**
     * 不推进策略、只记一条判定。
     *
     * 用于「转纯模式对照」和纯模式本轮的结论：这两次都不该动策略循环，
     * 但「策略历史」必须有内容 —— 1.2.19 真机上历史一直是「尚未判定」，就是因为这些
     * 判定被直接跳过了。
     */
    fun note(verdict: String, full: PixelStats? = null) {
        attempts += RenderAttempt(
            strategy = strategy,
            dominantPct = full?.let { (it.dominantRatio * 100).roundToInt() } ?: 0,
            offPct = full?.let { (it.offRatio * 100).roundToInt() } ?: 0,
            flatPct = full?.let { (it.flatRatio * 100).roundToInt() } ?: 0,
            verdict = verdict,
            bands = full?.bandCount ?: 0,
        )
    }
}

/**
 * 金丝雀可见、页面内容却看不见时：判断「藏」在哪一层。
 *
 * 只看 canvas 的祖先链（canvas 自己的 opacity/visibility 已经确认正常）：
 * display > visibility > opacity > filter > clip-path > transform > 动画停在起始帧 > 文字颜色。
 * 每一条都是「页面侧藏内容」的经典手法，也都对应一条宿主可执行的运行期样式覆盖。
 */
object PageHide {

    fun evaluate(chain: List<NodeStyle>, texts: List<TextStyle>): String {
        if (chain.isEmpty()) return ""
        val ancestors = chain.drop(1)
        ancestors.firstOrNull { it.display == "none" }?.let {
            return it.name + " display:none（整棵子树不参与布局）"
        }
        ancestors.firstOrNull { it.visibility == "hidden" || it.visibility == "collapse" }?.let {
            return it.name + " visibility=" + it.visibility + "（会继承给所有子节点，canvas 自己 visible 也没用）"
        }
        // 动画要排在 opacity 之前：停在起始帧的动画表现就是 opacity=0，
        // 先报 opacity 会把「动画没跑」误判成「页面写了透明」。
        chain.firstOrNull { node -> node.anims.any { it.stuck } }?.let { node ->
            val anims = node.anims.filter { it.stuck }.joinToString(",") { it.line() }
            return node.name + " 动画停在起始帧：" + anims
        }
        ancestors.firstOrNull { it.opacity <= 0.05f }?.let {
            return it.name + " opacity=" + it.opacity + "（透明度会乘到整棵子树上）"
        }
        ancestors.firstOrNull { it.filter.contains("opacity(0") }?.let {
            return it.name + " filter=" + it.filter + "（filter 把内容合成成透明）"
        }
        ancestors.firstOrNull { it.clipActive }?.let {
            return it.name + " clip-path=" + it.clip + "（把内容裁掉了）"
        }
        ancestors.firstOrNull { it.scaledToZero }?.let {
            return it.name + " transform=" + it.transform + "（缩放为 0，等于不可见）"
        }
        ancestors.firstOrNull { offscreen(it.transform) }?.let {
            return it.name + " transform=" + it.transform + "（被移到可视区外）"
        }
        val allTextHidden = texts.isNotEmpty() && texts.all {
            it.opacity <= 0.05f || it.visibility == "hidden" || colorAlphaZero(it.color)
        }
        if (allTextHidden) {
            return "文字元素全部不可见：" + texts.first().line()
        }
        return ""
    }

    /** 这条原因能不能用运行期样式覆盖修（文字颜色例外，只取证）。 */
    fun patchable(reason: String): Boolean =
        reason.isNotBlank() && !reason.startsWith("文字元素")

    private fun offscreen(transform: String): Boolean {
        val m = Regex("matrix\\(([^)]+)\\)").find(transform) ?: return false
        val parts = m.groupValues[1].split(',').mapNotNull { it.trim().toFloatOrNull() }
        if (parts.size < 6) return false
        return abs(parts[4]) > 2000f || abs(parts[5]) > 4000f
    }

    private fun colorAlphaZero(color: String): Boolean =
        color.startsWith("rgba(") && Regex(",\\s*0(\\.0+)?\\s*\\)\\s*$").containsMatchIn(color)
}

/**
 * 一次取证的全部信号。Toast 用 [compact]（必须短到一眼看完），诊断卡用 [details]。
 * 这些字段全部来自原生侧（PixelCopy、WebView API、PixelStats、宿主探针），不依赖页面自报。
 */
data class RenderEvidence(
    val strategy: RenderStrategy,
    val decision: String,
    val passed: Boolean,
    val pureMode: Boolean,
    val consoleVerified: Boolean,
    val hardwareAccelerated: Boolean,
    val layerType: String,
    val crashed: Boolean,
    val webViewVersion: String,
    val canvasCss: String,
    val canvasBuffer: String,
    val canvasPlacement: String,
    val glVendor: String,
    val glRenderer: String,
    val captureSource: String,
    val captureSize: String,
    val viewport: String,
    val sizes: List<String>,
    val dom: DomSnapshot?,
    val full: PixelStats?,
    val center: PixelStats?,
    val error: String,
    val history: List<RenderAttempt>,
    val note: String,
    val console: List<String>,
    /** 中心命中元素说的那句话：画布透明 / 被覆盖 / 没有画布。 */
    val mask: String = "",
    /** rAF 心跳、可见性、Promise 拒绝、three 加载线路。 */
    val loop: LoopSnapshot? = null,
    /** 9 宫格 elementFromPoint 明细。 */
    val hits: List<HitTest> = emptyList(),
    /** 缩略图自己的统计（同一张位图的缩小版），用来证明图和数字同源。 */
    val thumbStats: PixelStats? = null,
    /** 取证位图尺寸，例如 375x709。 */
    val imageSize: String = "",
    /** 缩略图复核结论。 */
    val consistency: String = "",
    /** 宿主侧渲染循环修复做了哪几步。 */
    val fixActions: List<String> = emptyList(),
    /** render 调用次数 / 三角形数。 */
    val render: RenderCounts? = null,
    /** 画布内部像素（drawImage 重采样），用来区分「没画」和「画了没显示」。 */
    val canvasPixels: CanvasPixels? = null,
    /** canvas / #app / body / html 的样式快照。 */
    val styles: StyleSnapshot? = null,
    /** 屏幕金丝雀：有=合成通，页面藏了内容；无=连注入的最顶层方块都没上屏。 */
    val canary: ScreenCapture.Canary? = null,
    /** 金丝雀不可见时逐项尝试的宿主修复记录。 */
    val canaryFix: List<String> = emptyList(),
    /** 金丝雀可见时，内容被藏在哪一层。 */
    val hideReason: String = "",
    /** 运行期样式覆盖的执行结果。 */
    val visiblePatch: String = "",
    /** 覆盖后再拍一次屏幕的结论。 */
    val screenAfterFix: String = "",
    /** 从 canvas 到 html 的祖先链。 */
    val chain: List<NodeStyle> = emptyList(),
    val texts: List<TextStyle> = emptyList(),
    val animTotal: Int = 0,
    /** 无条件解封的每步结果（命中的选择器 + 原始值）。 */
    val unseal: List<String> = emptyList(),
    /** 解封后屏幕像素结论（谁让内容出现 / 全部无效 / 正常画面未受影响）。 */
    val unsealScreen: String = "",
    /** 生效的步骤序号，-1 表示没有生效。 */
    val unsealWinner: Int = -1,
    /** 500ms 前后动画 currentTime 是否前进。 */
    val animAdvance: AnimAdvance? = null,
    /** 结构方案（独立 Activity + 裸 WebView）的结果。 */
    val barePath: String = "",
) {
    /** 一行紧凑状态：硬件加速 / 画布 / rAF / 同色异色 / 判定 / 最近错误。 */
    fun compact(): String {
        val stats = full
        return buildString {
            append("3D取证 S").append(strategy.id)
            if (pureMode) append("(纯)")
            append(" HW=").append(if (hardwareAccelerated) "1" else "0!")
            if (crashed) append(" 崩溃!")
            if (layerType.isNotBlank() && layerType != "none") append(" 层=").append(layerType)
            append(" 画布=").append(canvasCss).append('/').append(canvasBuffer)
            loop?.let { append(" rAF=").append(it.rafFrames).append('/').append(it.visibility) }
            if (stats != null) {
                append(" 同色").append(stats.percent(1f - stats.offRatio))
                append(" 异色").append(stats.percent(stats.offRatio))
                append(" 竖带").append(stats.bandCount)
            } else {
                append(" 像素=未取到")
            }
            append(" 判定=").append(decision)
            if (error.isNotBlank()) append(" 错误=").append(error.take(24))
        }
    }

    fun details(): String = buildString {
        appendLine("结果：$decision（${if (pureMode) "纯模式对照" else "现有模式"}，策略 S${strategy.id} ${strategy.title}）")
        appendLine(conclusion())
        appendLine("提示：缩略图与数字都是原生取证，不代表已修复；一张截图即可定性。")
        appendLine()
        appendLine("WebView：硬件加速=${if (hardwareAccelerated) "是" else "否（这是关键线索）"}" +
            " · 渲染层=${layerType.ifBlank { "无" }}" +
            " · 渲染进程崩溃=${if (crashed) "是" else "否"}")
        appendLine("内核：$webViewVersion")
        appendLine("控制台链路：${if (consoleVerified) "自检通过" else "自检未收到（此前「没有 JS 错误」不可信）"}")
        appendLine("画布：CSS $canvasCss · 缓冲 $canvasBuffer")
        if (canvasPlacement.isNotBlank()) appendLine("画布位置：$canvasPlacement")
        if (viewport.isNotBlank()) appendLine("页面视口：$viewport")
        if (sizes.isNotEmpty()) appendLine("WebView 尺寸变化：" + sizes.joinToString(" → "))
        appendLine("GL：$glVendor / $glRenderer")
        dom?.let { appendLine("DOM：" + it.line()) }

        appendLine()
        appendLine("｜像素（同一张位图 " + imageSize.ifBlank { captureSize } + "，区域=全帧）")
        full?.let {
            appendLine("判定依据：" + it.metrics())
            if (it.offRatio <= it.uniformOffRatio) appendLine("→ 整块同色（异色≤2%）：这就是「只剩一片颜色」的像素证据")
            val profile = it.profileText()
            if (profile.isNotBlank()) {
                appendLine("列偏差剖面：$profile（与主色的平均偏差 " + it.profileRange() + "）")
            }
            it.conflicts()?.let { c -> appendLine("⚠ 统计自相矛盾：$c") }
        } ?: appendLine("像素：未取到")
        center?.let {
            appendLine("中心区域：" + it.metrics())
        }
        thumbStats?.let {
            appendLine("缩略图复核：" + it.metrics())
        }
        if (consistency.isNotBlank()) appendLine(consistency)
        appendLine("截图：$captureSource $captureSize")

        appendLine()
        appendLine("｜渲染循环（宿主观测器，纯模式同样安装）")
        loop?.let {
            appendLine(it.line())
            appendLine("→ " + it.verdict())
            appendLine(it.resourceLine())
        } ?: appendLine("rAF：未取到（观测器未安装）")
        render?.let { appendLine("渲染调用：" + it.line()) }
            ?: appendLine("渲染调用：未取到（THREE 未加载或没构造过 WebGLRenderer）")
        if (fixActions.isNotEmpty()) appendLine("宿主修复：" + fixActions.joinToString(" → "))

        appendLine()
        appendLine("｜画布内部 vs 屏幕（区分「没画」和「画了没显示」）")
        canvasPixels?.let { appendLine(it.line()) }
            ?: appendLine("画布内部：未取到")
        full?.let {
            appendLine("屏幕：主色 " + it.hex() + " " + it.percent(it.dominantRatio) +
                " · 异色 " + it.percent(it.offRatio) +
                " · 竖带 " + it.bandCount + " → " + (if (it.noPicture) "同色" else "有内容"))
        }
        val canvasInternal = canvasPixels?.let { if (it.hasContent) "有内容" else if (it.captured) "同色" else "取不到" } ?: "取不到"
        val screenNow = full?.let { if (it.noPicture) "同色" else "有内容" } ?: "取不到"
        appendLine("对照：画布内部=$canvasInternal · 屏幕=$screenNow")

        appendLine()
        appendLine("｜金丝雀（页面里 40x40 纯红方块，z-index 最大）")
        canary?.let {
            appendLine(it.line())
            appendLine(
                "判读：" + if (it.present) "红块上屏了 → 合成链路通，是页面把内容藏了"
                else "红块也没上屏 → 连最顶层元素都看不见，问题在 WebView/合成层，不在页面",
            )
        } ?: appendLine("金丝雀：未取到")
        if (canaryFix.isNotEmpty()) {
            appendLine("金丝雀修复过程：")
            canaryFix.forEach { appendLine("  · $it") }
        }
        if (hideReason.isNotBlank()) appendLine("内容藏在哪：$hideReason")
        if (visiblePatch.isNotBlank()) appendLine("运行期样式覆盖：$visiblePatch")
        if (screenAfterFix.isNotBlank()) appendLine("覆盖后复测：$screenAfterFix")

        appendLine()
        appendLine("｜无条件解封（每页都跑，模块文件零改动）")
        if (unseal.isEmpty()) {
            appendLine("解封：未执行（页面没有画布，或抓屏可疑）")
        } else {
            unseal.forEach { appendLine("  · $it") }
        }
        if (unsealScreen.isNotBlank()) appendLine("解封结果：$unsealScreen")
        animAdvance?.let { appendLine(it.line()) }
        if (barePath.isNotBlank()) appendLine("结构方案：" + barePath)

        if (chain.isNotEmpty()) {
            appendLine()
            appendLine("｜canvas → html 祖先链（共 ${chain.size} 层，页面动画 ${animTotal} 个）")
            chain.forEach { appendLine(it.line()) }
        }
        if (texts.isNotEmpty()) {
            appendLine()
            appendLine("｜页面文字（前 ${texts.size} 个）")
            texts.forEach { appendLine(it.line()) }
        }

        styles?.let {
            appendLine()
            appendLine("｜布局与样式")
            appendLine(it.line())
            if (it.canvasExtras().isNotBlank()) appendLine(it.canvasExtras())
            if (it.htmlCollapsed) appendLine("→ html 高度=0：布局视口塌陷（命中测试与 vh 都不可信）")
        }

        appendLine()
        appendLine("｜命中的是谁（9 宫格 elementFromPoint）")
        if (mask.isNotBlank()) appendLine("结论：$mask")
        centerHitOrNull()?.let {
            appendLine(it.line())
            appendLine(it.chainLine())
        }
        if (hits.size > 1) {
            hits.drop(1).take(4).forEach { appendLine(it.line()) }
        }

        if (note.isNotBlank()) {
            appendLine()
            appendLine("备注：$note")
        }
        appendLine()
        appendLine("策略历史：")
        appendLine(
            if (history.isEmpty()) "（尚未判定）" else history.joinToString("\n") { it.line() },
        )
        if (error.isNotBlank()) {
            appendLine()
            appendLine("最近错误：$error")
        }
        if (console.isNotEmpty()) {
            appendLine()
            appendLine("最近事件：")
            append(console.takeLast(6).joinToString("\n"))
        }
    }

    private fun centerHitOrNull(): HitTest? = hits.firstOrNull()

    /**
     * 结论只写真机数据能确认的那一条；确认不了就明说「仅取证」。
     *
     * 判定顺序：先看像素能不能定性（有画面/没画面），再按「能直接解释空画面」的强弱排序
     * （崩溃 > 硬件加速 > 渲染循环 > 可见性 > 遮挡 > 画布自身透明）。
     */
    fun conclusion(): String = buildString {
        val stats = full
        append("【结论】")
        if (stats == null) {
            append("没取到像素，仅取证（不能据此改任何渲染参数）。")
            return@buildString
        }
        if (stats.blank) {
            append("截图全透明：取证通道没拿到画面，仅取证。")
            return@buildString
        }
        if (stats.noPicture) {
            append("像素确认：整块同色 ").append(stats.hex())
                .append("（异色 ").append(stats.percent(stats.offRatio))
                .append("，竖带 ").append(stats.bandCount)
                .append("）→ 3D 区域确实没有画出东西。")
        } else {
            append("像素确认：画面里有颜色/竖带结构（异色 ").append(stats.percent(stats.offRatio))
                .append("，竖带 ").append(stats.bandCount).append("），不是「一片颜色」。")
        }
        val reason = when {
            crashed -> "渲染进程崩溃"
            !hardwareAccelerated -> "WebView 硬件加速被关掉（WebGL 不可用）"
            // 解封是逐像素验证过的：这一条比任何样式推断都硬
            unsealWinner >= 0 -> "无条件解封第 " + (unsealWinner + 1) + " 步（" +
                (RevealPlan.Step.of(unsealWinner)?.title ?: "?") + "）让内容出现：页面把内容藏了，" +
                "宿主已修（$unsealScreen）"
            unsealScreen.contains("全部无效") -> "无条件解封四步全部无效（$unsealScreen）"
            barePath.isNotBlank() -> "结构方案：$barePath"
            hideReason.isNotBlank() -> "页面把内容藏了：$hideReason"
            canary != null && !canary.present ->
                "屏幕金丝雀不可见：连注入的 40x40 红块都没上屏 → 合成层问题，不在页面/three.js"
            loop?.visible == false -> "页面自报不可见（${loop.visibility}）"
            loop?.pageIdle == true -> "页面 rAF 帧=0：页面动画循环没启动（不是渲染参数问题）"
            render?.never == true -> "页面帧在跑，但 render 调用=0：three 的渲染循环没启动"
            render != null && render.calls > 0 && render.triangles == 0 ->
                "render 在跑但三角形=0：场景为空或相机/材质异常"
            canvasPixels?.hasContent == true && stats.noPicture ->
                "画布内部有内容、屏幕却是同色：合成/可见性/遮挡问题（宿主层，可修）"
            canvasPixels?.uniform == true && (render?.calls ?: 0) > 0 ->
                "render 在跑、画布内部仍同色：GL 输出异常（着色器/上下文）"
            styles?.htmlCollapsed == true ->
                "html 高度=0、布局视口塌陷：命中测试与 vh 都不可信，先修布局"
            mask.contains("覆盖") -> "画布被上层元素覆盖：" + (centerHitOrNull()?.describe() ?: "未知元素")
            mask.contains("画布") -> "画布在最上层且自身透明：页面自己没画东西"
            animAdvance?.frozen == true -> "页面 CSS 动画时间轴不推进（" +
                animAdvance.count + " 个动画 500ms 内 currentTime 没变）：系统级「移除动画」"
            else -> ""
        }
        append('\n')
        append(
            if (reason.isNotBlank()) "根因证据：$reason。"
            else "根因未确认（无崩溃/硬件加速/rAF/可见性/遮挡证据）：仅取证，这些数字不足以改渲染参数。",
        )
    }
}
