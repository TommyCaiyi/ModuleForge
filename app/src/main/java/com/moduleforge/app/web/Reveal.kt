package com.moduleforge.app.web

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 「揭盖」：金丝雀上屏、页面内容却看不见时，逐层把内容找回来。
 *
 * 1.2.20 只做了一次笼统的样式覆盖，失败了也说不清是哪一层；这一版把它拆成四步，
 * 每步之后立刻重新截屏，谁让内容出现就记谁 —— 这是本轮要拿到的主结论。
 */
object RevealPlan {

    /** 四步，顺序按「代价小、命中率高」排。 */
    enum class Step(val index: Int, val title: String) {
        FINISH_ANIMS(0, "把停在起始帧的动画推到结束帧"),
        OPACITY(1, "把 opacity<0.01 的祖先置 1"),
        VISIBILITY_CLIP(2, "恢复 visibility / clip-path / transform / filter"),
        ;

        companion object {
            fun of(index: Int): Step? = entries.firstOrNull { it.index == index }
        }
    }

    /** 只有「金丝雀已上屏 + 屏幕无内容」才需要揭盖；抓屏本身可疑时不动页面。 */
    fun shouldRun(canaryPresent: Boolean, screenBlank: Boolean, captureSuspect: Boolean): Boolean =
        canaryPresent && screenBlank && !captureSuspect

    /**
     * 自动解封的开关：**屏幕已经没有内容**时才动手。
     *
     * 实测（三份 3D 页面 + 三份藏起来的夹具）：无条件解封会把本来正常的页面改坏
     * （bedroom-a 解封后异色 39.9% → 1.5%，画面反而消失），因为正常页面本来就有
     * transform/filter/动画中间态。所以策略是「先量像素，只有同色才解封」：
     * 对用户等价于无条件（没画面的页面都会被修），对能跑的页面则完全不动。
     */
    fun autoApply(screen: PixelStats?): Boolean =
        screen != null && !screen.blank && screen.noPicture

    fun verdict(winner: Step?, before: PixelStats?, after: PixelStats?): String {
        val beforeText = before?.let { it.percent(1f - it.offRatio) } ?: "?"
        val afterText = after?.let { it.percent(1f - it.offRatio) } ?: "?"
        return if (winner != null) {
            "揭盖第 ${winner.index + 1} 步（${winner.title}）让内容出现：" +
                "同色率 $beforeText → $afterText" +
                after?.let { "（异色 ${it.percent(it.offRatio)} · 竖带 ${it.bandCount}）" }.orEmpty()
        } else {
            "揭盖 " + Step.entries.size + " 步全部无效：同色率 $beforeText → $afterText，" +
                "内容不在页面侧这些可覆盖属性里（看 #app 子节点明细）"
        }
    }
}

/** 金丝雀可见、页面内容却看不见时：
 *
 * 正常模块也要跑一遍解封（1.2.21 起改成无条件执行），所以还需要一条「别把正常页面改坏」的护栏：
 * 解封前后画面的主色与异色率必须一致，否则判定这次解封有副作用、不能默认开启。
 */
object UnsealGuard {

    fun compare(before: PixelStats?, after: PixelStats?): String {
        if (before == null || after == null) return ""
        if (before.blank || after.blank) return ""
        val sameColor = before.hex() == after.hex()
        val offDelta = kotlin.math.abs(after.offRatio - before.offRatio)
        if (sameColor && offDelta < 0.02f) {
            return "正常画面未受影响：解封前后同为 " + before.hex() + "（异色 " +
                before.percent(before.offRatio) + " → " + after.percent(after.offRatio) + "）"
        }
        return "⚠ 解封改动了画面：主色 " + before.hex() + " → " + after.hex() +
            "，异色 " + before.percent(before.offRatio) + " → " + after.percent(after.offRatio) +
            "（该模块不应默认开启解封）"
    }
}

/** 一个 CSS 动画的瞬时状态。 */
data class AnimTick(val name: String, val state: String, val time: Int)

/** 500ms 前后两次采样，用来判断这台机器上动画时间轴到底走不走。 */
data class AnimAdvance(
    val supported: Boolean,
    val count: Int,
    val moved: Int,
    val states: String,
) {
    val advancing: Boolean get() = supported && count > 0 && moved > 0

    val frozen: Boolean get() = supported && count > 0 && moved == 0

    fun line(): String = when {
        !supported -> "CSS 动画：getAnimations 不可用，无法判断时间轴"
        count == 0 -> "CSS 动画：页面没有动画（0 个），动画停帧不是原因"
        advancing -> "CSS 动画在推进：$moved/$count 个 currentTime 500ms 内前进了"
        else -> "CSS 动画全部不推进：$count 个 currentTime 500ms 内一点没动（$states）" +
            " → 可能是系统级「移除动画」/暂停时间轴，需要在加载完成后强制 finish"
    }
}

/** 解析 [RevealScript.ANIM_SAMPLE] 的返回；`getAnimations` 不可用时返回 null。 */
object AnimSample {

    fun parse(raw: String?): List<AnimTick>? {
        if (raw.isNullOrBlank() || raw == "null") return null
        val text = runCatching {
            val first = JSONTokener(raw).nextValue()
            if (first is String) first else raw
        }.getOrDefault(raw)
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (!root.optBoolean("ok", false)) return null
        val list = root.optJSONArray("list") ?: JSONArray()
        val out = mutableListOf<AnimTick>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            out += AnimTick(
                name = o.optString("n", "?"),
                state = o.optString("s", "?"),
                time = o.optInt("t", 0),
            )
        }
        return out
    }
}

object AnimAdvanceCheck {
    fun evaluate(before: List<AnimTick>, after: List<AnimTick>, supported: Boolean): AnimAdvance {
        if (!supported) return AnimAdvance(false, 0, 0, "")
        if (before.isEmpty()) return AnimAdvance(true, 0, 0, "")
        val afterByName = after.associateBy { it.name }
        var moved = 0
        for (b in before) {
            val a = afterByName[b.name] ?: continue
            if (a.time > b.time) moved++
        }
        val states = before.joinToString("、") { it.name + "(" + it.state + " @" + it.time + "ms)" }
        return AnimAdvance(true, before.size, moved, states)
    }
}

/** 页面动画采样与揭盖脚本（都在宿主侧注入，模块 HTML 零改动）。 */
object RevealScript {

    val ANIM_SAMPLE: String = """
        (function () {
          try {
            if (!document.getAnimations) { return JSON.stringify({ ok: false }); }
            var out = [];
            var list = document.getAnimations() || [];
            for (var i = 0; i < list.length && i < 20; i++) {
              var a = list[i];
              out.push({
                n: String(a.animationName || '?'),
                s: String(a.playState || '?'),
                t: Math.round(a.currentTime || 0)
              });
            }
            return JSON.stringify({ ok: true, list: out });
          } catch (e) {
            return JSON.stringify({ ok: false, err: String(e) });
          }
        })()
    """.trimIndent()

    /** 揭盖第 [step] 步。返回 { step, changed: [...] }，changed 里写清命中的选择器与原始值。 */
    fun build(step: Int): String = """
        (function () {
          var out = { step: $step, changed: [] };
          function desc(el) {
            if (!el || el.nodeType !== 1) { return '?'; }
            var t = String(el.tagName || '').toLowerCase();
            var id = el.id ? '#' + el.id : '';
            var cls = '';
            try {
              cls = (el.classList && el.classList.length)
                ? '.' + Array.prototype.slice.call(el.classList).slice(0, 2).join('.') : '';
            } catch (e) {}
            return t + id + cls;
          }
          function chainEls() {
            var list = [];
            var n = document.querySelector('canvas');
            var guard = 0;
            while (n && n.nodeType === 1 && guard < 16) { list.push(n); n = n.parentElement; guard++; }
            var app = document.getElementById('app');
            if (app) { list.push(app); }
            if (document.body) { list.push(document.body); }
            if (document.documentElement) { list.push(document.documentElement); }
            return list;
          }
          function override(el, prop, value) {
            try {
              var before = getComputedStyle(el)[prop];
              el.style.setProperty(prop, value, 'important');
              out.changed.push(desc(el) + ' ' + prop + ': ' + before + ' → ' + value);
            } catch (e) {}
          }
          try {
            var els = chainEls();
            var i, cs;
            if ($step === 0) {
              for (i = 0; i < els.length; i++) {
                try {
                  var anims = (els[i].getAnimations ? els[i].getAnimations() : []) || [];
                  for (var j = 0; j < anims.length; j++) {
                    var a = anims[j];
                    var t = a.currentTime || 0;
                    if (a.playState === 'paused' || t <= 0) {
                      var nm = String(a.animationName || '?');
                      try { a.finish(); } catch (e2) {}
                      out.changed.push(desc(els[i]) + ' 动画 ' + nm +
                        '(' + a.playState + ' @' + Math.round(t) + 'ms) → finish');
                    }
                  }
                } catch (e3) {}
              }
            } else if ($step === 1) {
              for (i = 0; i < els.length; i++) {
                cs = getComputedStyle(els[i]);
                if (parseFloat(cs.opacity) < 0.01) { override(els[i], 'opacity', '1'); }
              }
            } else if ($step === 2) {
              for (i = 0; i < els.length; i++) {
                cs = getComputedStyle(els[i]);
                if (cs.visibility === 'hidden' || cs.visibility === 'collapse') {
                  override(els[i], 'visibility', 'visible');
                }
                if (cs.clipPath && cs.clipPath !== 'none') { override(els[i], 'clip-path', 'none'); }
                if (cs.filter && cs.filter !== 'none') { override(els[i], 'filter', 'none'); }
                if (cs.transform && cs.transform !== 'none') {
                  var m = /matrix\(([^)]+)\)/.exec(cs.transform);
                  var far = false;
                  if (m) {
                    var p = m[1].split(',').map(parseFloat);
                    if (p.length >= 6 && (Math.abs(p[0]) < 0.01 || Math.abs(p[3]) < 0.01)) { far = true; }
                    if (p.length >= 6 && (Math.abs(p[4]) > 1500 || Math.abs(p[5]) > 3000)) { far = true; }
                  }
                  if (far) { override(els[i], 'transform', 'none'); }
                }
              }
            }
            return JSON.stringify(out);
          } catch (e) {
            out.err = String(e);
            return JSON.stringify(out);
          }
        })()
    """.trimIndent()

    /** 四步一次跑完（解封的唯一形式），返回每步结果的数组。 */
    fun buildAll(): String = "(function(){var out=[];" +
        (0..2).joinToString("") { i -> "try{out.push(JSON.parse(" + build(i) + "));}catch(e){out.push({step:$i,changed:[]});}" } +
        "return JSON.stringify(out);})()"

    /** 解析 [buildAll] 的返回：每步一行人话，无符合项也保留（好写进卡片）。 */
    fun parseAll(raw: String?): List<Pair<Int, String>> {
        if (raw.isNullOrBlank() || raw == "null") return emptyList()
        val text = runCatching {
            val first = JSONTokener(raw).nextValue()
            if (first is String) first else raw
        }.getOrDefault(raw)
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Pair<Int, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val step = o.optInt("step", i)
            val changed = o.optJSONArray("changed") ?: JSONArray()
            val text2 = if (changed.length() == 0) "无符合项"
            else (0 until minOf(changed.length(), 6)).joinToString("、") { changed.optString(it, "?") }
            out += step to text2
        }
        return out
    }

    /** 把 evaluateJavascript 的返回值拆成「人话」。 */
    fun parse(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return "无返回"
        val text = runCatching {
            val first = JSONTokener(raw).nextValue()
            if (first is String) first else raw
        }.getOrDefault(raw)
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return text.take(120)
        val changed = json.optJSONArray("changed") ?: JSONArray()
        if (changed.length() == 0) {
            val err = json.optString("err", "")
            return if (err.isBlank()) "无符合项" else "无符合项（$err）"
        }
        return (0 until minOf(changed.length(), 6)).joinToString("、") { changed.optString(it, "?") }
    }
}
