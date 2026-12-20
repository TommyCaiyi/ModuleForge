package com.moduleforge.app.web

import org.json.JSONObject
import org.json.JSONTokener

data class GlCanvasInfo(
    val cssW: Int,
    val cssH: Int,
    val bufferW: Int,
    val bufferH: Int,
    val uniform: Boolean,
    val sample: String,
    val glError: Int,
    val vendor: String,
    val renderer: String,
    val contextLost: Boolean,
    val left: Int = 0,
    val top: Int = 0,
) {
    /** canvas 在可视区里的位置 + CSS/缓冲尺寸，用来判断是否被偏移或缩放到看不见。 */
    fun placement(): String =
        "canvas@${left},${top} css ${cssW}x${cssH} buffer ${bufferW}x${bufferH}"
}

data class DomSnapshot(
    val readyState: String,
    val three: Boolean,
    val scriptCount: Int,
    val appHeight: Int,
    val appRect: String,
    val appChildren: Int,
    val stageHeight: Int,
    val stageRect: String,
    val bodyScroll: Int,
    val textLength: Int,
) {
    fun line(): String =
        "ready=$readyState THREE=${if (three) "有" else "无"} script=$scriptCount " +
            "#app=${appHeight}px@$appRect 子节点=${appChildren} " +
            "#stage=${stageHeight}px@$stageRect body.scrollH=$bodyScroll 可见文本=${textLength}字"
}

/**
 * 9 宫格 `elementFromPoint` 命中的元素。
 *
 * 这一组数据的唯一用途：区分「画布本身透明」和「画布上面压了一层东西」。
 * - 中心命中 `canvas` → 没有遮罩，画布自己在出空帧（渲染循环/size/GL 问题）；
 * - 中心命中 `body`/`html` → 画布不在命中层（没有画布、被隐藏、尺寸为 0、或 pointer-events 全关）；
 * - 中心命中别的元素 → 有遮罩层，需要看那条元素的 backgroundColor/opacity/z-index 链。
 */
data class HitTest(
    val label: String,
    val x: Int,
    val y: Int,
    val tag: String,
    val id: String,
    val cls: String,
    val rect: String,
    val background: String,
    val opacity: String,
    val visibility: String,
    val display: String,
    val zIndex: String,
    val position: String,
    val chain: String,
) {
    fun describe(): String = buildString {
        append(tag.ifBlank { "null" })
        if (id.isNotBlank()) append('#').append(id)
        if (cls.isNotBlank()) append('.').append(cls.replace(' ', '.').take(36))
    }

    fun line(): String =
        "$label($x,$y) " + describe() +
            " bg=$background op=$opacity vis=$visibility disp=$display z=$zIndex pos=$position @$rect"

    fun chainLine(): String = "  祖先链：$chain"
}

/** 渲染循环 / 可见性 / Promise 拒绝 / 资源加载线路。 */
data class LoopSnapshot(
    val rafFrames: Int,
    val totalFrames: Int,
    val visibility: String,
    val hidden: Boolean,
    val hasFocus: Boolean,
    val installed: Boolean,
    val rejections: Int,
    val lastRejection: String,
    val resources: String,
    /** 页面代码通过 window.requestAnimationFrame 排的帧（不算观测器自己的帧）。 */
    val pageRequests: Int = -1,
    val pageFrames: Int = -1,
    val pageTotal: Int = -1,
) {
    /** 页面自报可见。 */
    val visible: Boolean get() = visibility.equals("visible", ignoreCase = true)

    /** 观测器装上了，但一帧都没回调过：渲染循环真的没跑。 */
    val neverRan: Boolean get() = installed && totalFrames <= 1

    /** 页面自己一帧都没排过 / 没回调过：页面动画循环没启动。 */
    val pageIdle: Boolean get() = installed && pageTotal <= 0

    /** 最近 500ms 没有帧，或页面自报不可见。 */
    val stalled: Boolean get() = rafFrames <= 0 || !visible

    fun verdict(): String = when {
        !installed -> "宿主观测器没装上（取不到心跳）"
        !visible -> "页面自报不可见（$visibility）：宿主把 WebView 当成隐藏/被遮挡"
        pageIdle -> "页面 rAF 帧=0（请求 $pageRequests 次，回调 0 次）：页面动画循环没启动"
        neverRan -> "rAF 一次都没回调：渲染循环没跑，canvas 永远透明，根因在宿主侧"
        stalled -> "最近 500ms 没有帧（历史共 $totalFrames 帧，可能被合成器节流）"
        else -> "rAF 正常（观测器 500ms $rafFrames 帧，页面帧累计 $pageTotal）"
    }

    fun line(): String = buildString {
        append("rAF/500ms=").append(rafFrames)
        append(" 累计=").append(totalFrames)
        append(" · 页面帧=").append(pageFrames).append("(累计 ").append(pageTotal)
        append("，排帧 ").append(pageRequests).append(")")
        append(" 可见性=").append(visibility)
        if (hidden) append("(hidden)")
        append(" 焦点=").append(if (hasFocus) "有" else "无")
        append(" 观测器=").append(if (installed) "在" else "缺")
        append(" Promise拒绝=").append(rejections)
        if (lastRejection.isNotBlank()) append(" 最近=").append(lastRejection.take(60))
    }

    fun resourceLine(): String = "three 加载线路：" + resources.ifBlank { "无记录" }
}

/** 渲染调用计数：render 有没有被调用、画了多少三角形。 */
data class RenderCounts(
    val calls: Int,
    val perSecond: Int,
    val triangles: Int,
    val drawCalls: Int,
    val renderers: Int,
    val lastAgoMs: Int,
) {
    val never: Boolean get() = calls <= 0

    fun line(): String = buildString {
        append("render 调用=").append(calls).append(" 次（最近 1s ").append(perSecond).append(" 次）")
        append(" · 三角形=").append(triangles)
        append(" · drawCalls=").append(drawCalls)
        append(" · 渲染器实例=").append(renderers)
        if (lastAgoMs >= 0) append(" · 最近一次 ").append(lastAgoMs).append("ms 前")
    }
}

/**
 * 画布内部像素（2D canvas 重采样后的统计）。
 *
 * 屏幕抓屏拿到的是「合成结果」，画布内部才是渲染器真正写进去的内容。
 * 两者一个同色一个有内容 → 问题在合成/可见性层；两个都同色 → 页面确实没画。
 */
data class CanvasPixels(
    val size: String,
    val opaquePct: Int,
    val alphaZeroPct: Int,
    val colors: Int,
    val dominantPct: Int,
    val error: String,
) {
    /** 取到了有效像素（透明说明 preserveDrawingBuffer 关着，drawImage 拿不到）。 */
    val captured: Boolean get() = error.isBlank() && opaquePct >= 5

    val hasContent: Boolean get() = captured && (colors >= 3 || dominantPct < 95)

    val uniform: Boolean get() = captured && !hasContent

    fun line(): String = when {
        !captured -> "画布内部：取不到（${size}，不透明 ${opaquePct}%，透明 ${alphaZeroPct}%" +
            (if (error.isNotBlank()) "，$error" else "，preserveDrawingBuffer 关闭") + "）"
        hasContent -> "画布内部：有内容（$size，色簇 ${colors}，主色 ${dominantPct}%）"
        else -> "画布内部：同色（$size，色簇 ${colors}，主色 ${dominantPct}%）"
    }
}

/** 一个元素的布局/可见性关键样式。 */
data class ElStyle(
    val name: String,
    val height: String,
    val clientH: Int,
    val offsetH: Int,
    val rect: String,
    val position: String,
    val display: String,
    val opacity: String,
    val visibility: String,
    val transform: String,
    val filter: String,
    val blend: String,
    val pointer: String,
    val zIndex: String,
    val minHeight: String,
    val overflow: String,
) {
    fun line(): String =
        "$name h=$height client=$clientH offset=$offsetH @$rect " +
            "pos=$position disp=$display op=$opacity vis=$visibility z=$zIndex " +
            "minH=$minHeight overflow=$overflow"
}

/** canvas / #app / body / html 的样式快照。真机上 html 高度 0 是必看线索。 */
data class StyleSnapshot(
    val canvas: ElStyle?,
    val app: ElStyle?,
    val body: ElStyle?,
    val html: ElStyle?,
) {
    /** html 高度塌成 0：命中测试与 vh 都会跟着失效。 */
    val htmlCollapsed: Boolean get() = html != null && html.clientH <= 0

    fun line(): String = listOfNotNull(canvas, app, body, html).joinToString("\n") { it.line() }

    fun canvasExtras(): String = canvas?.let {
        "canvas transform=${it.transform} filter=${it.filter} blend=${it.blend} pointer=${it.pointer}"
    } ?: ""
}

/** 一个元素上挂着的动画状态（CSS 动画 / WAAPI）。 */
data class AnimState(
    val name: String,
    val playState: String,
    val timeMs: Int,
    val fill: String,
) {
    /** 暂停或停在 0ms：典型「动画停在起始帧」。 */
    val stuck: Boolean get() = playState == "paused" || timeMs <= 0

    fun line(): String = "$name($playState @${timeMs}ms fill=$fill)"
}

/**
 * 祖先链上的一个节点。canvas 自己的 opacity/visibility 正常、屏幕却什么都没有时，
 * 藏内容的一定在这条链上（opacity / visibility / display / transform / clip-path / overflow）。
 */
data class NodeStyle(
    val name: String,
    val opacity: Float,
    val visibility: String,
    val display: String,
    val transform: String,
    val transformOrigin: String,
    val clip: String,
    val filter: String,
    val zIndex: String,
    val position: String,
    val overflow: String,
    val rect: String,
    val anims: List<AnimState> = emptyList(),
) {
    val clipActive: Boolean get() = clip.isNotBlank() && clip != "none"

    val scaledToZero: Boolean get() = Regex("matrix\\(\\s*0[.,]").containsMatchIn(transform)

    fun line(): String = buildString {
        append(name)
        append(" op=").append(opacity)
        append(" vis=").append(visibility)
        append(" disp=").append(display)
        append(" transform=").append(transform)
        append(" origin=").append(transformOrigin)
        append(" clip=").append(clip)
        append(" filter=").append(filter)
        append(" z=").append(zIndex)
        append(" pos=").append(position)
        append(" overflow=").append(overflow)
        append(" @").append(rect)
        if (anims.isNotEmpty()) append(" anims=").append(anims.joinToString(",") { it.line() })
    }
}

/** 页面上的一个文字元素：文字也不可见时，颜色/透明度是最后两条线索。 */
data class TextStyle(
    val text: String,
    val color: String,
    val opacity: Float,
    val visibility: String,
    val rect: String,
) {
    fun line(): String = "「$text」 color=$color op=$opacity vis=$visibility @$rect"
}

data class NativeGlProbe(
    val ok: Boolean,
    val error: String,
    val lost: Int,
    val restored: Int,
    val canvases: List<GlCanvasInfo>,
    val raw: String,
    val viewport: String = "",
    val compat: String = "",
    val dom: DomSnapshot? = null,
    val hits: List<HitTest> = emptyList(),
    val mask: String = "",
    val loop: LoopSnapshot? = null,
    val canvasPixels: CanvasPixels? = null,
    val style: StyleSnapshot? = null,
    val render: RenderCounts? = null,
    /** 从 canvas 一路到 html 的祖先链（含每节点动画状态）。 */
    val chain: List<NodeStyle> = emptyList(),
    val texts: List<TextStyle> = emptyList(),
    val animTotal: Int = 0,
) {
    val uniformAll: Boolean get() = canvases.isNotEmpty() && canvases.all { it.uniform }

    val centerHit: HitTest? get() = hits.firstOrNull()

    val failure: String?
        get() = when {
            !ok -> "探针执行失败：$error"
            lost > 0 -> "WebGL 上下文丢失 $lost 次（恢复 $restored 次）"
            uniformAll -> "画布整块同色（9 点 readPixels 采样一致）"
            else -> null
        }
}

/** 原生触发的 ES5 探针：只采集，不修改页面。 */
object NativeGlProbeScript {

    val SCRIPT: String = """
        (function () {
          var result = { ok: true, error: '', lost: 0, restored: 0, canvases: [], viewport: '', compat: '', dom: null, hits: [], mask: '', loop: null, canvasPixels: null, style: null, render: null, chain: [], texts: [], animTotal: 0 };
          try {
            result.lost = window.__mfCtxLost || 0;
            result.restored = window.__mfCtxRestored || 0;
            try {
              result.viewport = 'css ' + Math.round(window.innerWidth) + 'x' + Math.round(window.innerHeight) +
                ' dpr ' + (window.devicePixelRatio || 1);
            } catch (e0) {}
            try {
              var compat = window.__mfRenderCompat;
              if (compat) {
                result.compat = 'S' + compat.s + ' 包裹=' + compat.wrapped +
                  ' 应用=' + (compat.applied || []).join(',');
              }
            } catch (e1) {}
            try {
              function rectText(el) {
                if (!el) { return '-'; }
                var r = el.getBoundingClientRect();
                return Math.round(r.left) + ',' + Math.round(r.top) + ' ' +
                  Math.round(r.width) + 'x' + Math.round(r.height);
              }
              var appEl = document.getElementById('app');
              var stageEl = document.getElementById('stage');
              var body = document.body;
              result.dom = {
                ready: String(document.readyState || ''),
                three: !!window.THREE,
                scripts: document.scripts ? document.scripts.length : 0,
                appH: appEl ? appEl.clientHeight : -1,
                appRect: rectText(appEl),
                appChildren: appEl ? appEl.children.length : -1,
                stageH: stageEl ? stageEl.clientHeight : -1,
                stageRect: rectText(stageEl),
                bodyScroll: body ? body.scrollHeight : -1,
                textLen: body ? String(body.innerText || '').length : -1
              };
            } catch (e2) { result.error += 'dom:' + String(e2) + ';'; }
            var list = document.querySelectorAll('canvas');
            for (var i = 0; i < list.length; i++) {
              var c = list[i];
              var r = c.getBoundingClientRect();
              var item = {
                w: Math.round(r.width), h: Math.round(r.height),
                bw: c.width, bh: c.height,
                x: Math.round(r.left), y: Math.round(r.top),
                uniform: false, sample: '', glError: 0,
                vendor: '', renderer: '', lost: false
              };
              var gl = null;
              try {
                gl = c.getContext('webgl2') || c.getContext('webgl') || c.getContext('experimental-webgl');
              } catch (e) { result.error += 'ctx:' + String(e) + ';'; }
              if (gl) {
                try { item.lost = !!(gl.isContextLost && gl.isContextLost()); } catch (e) {}
                try {
                  var ext = gl.getExtension('WEBGL_debug_renderer_info');
                  item.vendor = ext ? String(gl.getParameter(ext.UNMASKED_VENDOR_WEBGL))
                                    : String(gl.getParameter(gl.VENDOR));
                  item.renderer = ext ? String(gl.getParameter(ext.UNMASKED_RENDERER_WEBGL))
                                      : String(gl.getParameter(gl.RENDERER));
                } catch (e) { result.error += 'info:' + String(e) + ';'; }
                try { item.glError = gl.getError(); } catch (e) { result.error += 'err:' + String(e) + ';'; }
                if (!item.lost && c.width > 0 && c.height > 0) {
                  try {
                    var pts = [
                      [0.5, 0.5], [0.1, 0.1], [0.9, 0.1], [0.1, 0.9], [0.9, 0.9],
                      [0.5, 0.1], [0.5, 0.9], [0.1, 0.5], [0.9, 0.5]
                    ];
                    var first = null;
                    var same = true;
                    var samples = [];
                    for (var k = 0; k < pts.length; k++) {
                      var x = Math.floor(pts[k][0] * c.width);
                      var y = Math.floor(pts[k][1] * c.height);
                      if (x >= c.width) { x = c.width - 1; }
                      if (y >= c.height) { y = c.height - 1; }
                      if (x < 0) { x = 0; }
                      if (y < 0) { y = 0; }
                      var px = new Uint8Array(4);
                      gl.readPixels(x, y, 1, 1, gl.RGBA, gl.UNSIGNED_BYTE, px);
                      var v = px[0] + ',' + px[1] + ',' + px[2] + ',' + px[3];
                      if (first === null) { first = v; } else if (v !== first) { same = false; }
                      samples.push(v);
                    }
                    item.uniform = same;
                    item.sample = samples.join('|');
                  } catch (e) { result.error += 'read:' + String(e) + ';'; }
                }
              }
              result.canvases.push(item);
            }

            // ---- 画布内部像素：drawImage 到 2D canvas 再采样 ----
            // 「没画」和「画了但屏幕上没有」只能靠这一步区分：屏幕抓屏是合成结果，
            // 画布内部才是渲染器真正写进去的东西。
            try {
              var cv2 = document.querySelector('canvas');
              var px = { size: '-', opaquePct: 0, alphaZeroPct: 0, colors: 0, dominantPct: 0, error: '' };
              if (!cv2 || cv2.width <= 0 || cv2.height <= 0) {
                px.error = '没有可用的 canvas';
              } else {
                var tw = Math.min(160, cv2.width);
                var th = Math.max(1, Math.round(cv2.height * tw / cv2.width));
                var tmp = document.createElement('canvas');
                tmp.width = tw;
                tmp.height = th;
                var ctx2 = tmp.getContext('2d');
                ctx2.drawImage(cv2, 0, 0, tw, th);
                var data = ctx2.getImageData(0, 0, tw, th).data;
                var total2 = data.length / 4;
                var opaque = 0;
                var alpha0 = 0;
                var buckets = {};
                var maxCount = 0;
                for (var pi = 0; pi < total2; pi++) {
                  var a2 = data[pi * 4 + 3];
                  if (a2 === 0) { alpha0++; continue; }
                  opaque++;
                  var key = (((data[pi * 4] >> 3) << 10) | ((data[pi * 4 + 1] >> 3) << 5) | (data[pi * 4 + 2] >> 3));
                  buckets[key] = (buckets[key] || 0) + 1;
                  if (buckets[key] > maxCount) { maxCount = buckets[key]; }
                }
                var colors = 0;
                for (var bk in buckets) { colors++; }
                px.size = tw + 'x' + th;
                px.opaquePct = Math.round(opaque * 100 / total2);
                px.alphaZeroPct = Math.round(alpha0 * 100 / total2);
                px.colors = colors;
                px.dominantPct = opaque ? Math.round(maxCount * 100 / opaque) : 0;
              }
              result.canvasPixels = px;
            } catch (e6) {
              result.canvasPixels = {
                size: '-', opaquePct: 0, alphaZeroPct: 0, colors: 0, dominantPct: 0,
                error: String(e6)
              };
            }

            // ---- canvas 与 #app / body / html 的计算样式 ----
            try {
              function styleOf(el, name) {
                if (!el) { return null; }
                var cs = getComputedStyle(el);
                var r = el.getBoundingClientRect();
                return {
                  name: name,
                  height: cs.height,
                  clientH: el.clientHeight,
                  offsetH: el.offsetHeight,
                  rect: Math.round(r.left) + ',' + Math.round(r.top) + ' ' +
                    Math.round(r.width) + 'x' + Math.round(r.height),
                  position: cs.position,
                  display: cs.display,
                  opacity: cs.opacity,
                  visibility: cs.visibility,
                  transform: cs.transform,
                  filter: cs.filter,
                  blend: cs.mixBlendMode,
                  pointer: cs.pointerEvents,
                  zIndex: cs.zIndex,
                  minHeight: cs.minHeight,
                  overflow: cs.overflow
                };
              }
              result.style = {
                canvas: styleOf(document.querySelector('canvas'), 'canvas'),
                app: styleOf(document.getElementById('app'), '#app'),
                body: styleOf(document.body, 'body'),
                html: styleOf(document.documentElement, 'html')
              };
            } catch (e7) { result.error += 'style:' + String(e7) + ';'; }

            // ---- 完整祖先链 canvas → html（含每个节点自己的动画状态） ----
            // 页面文字也一起消失时，canvas 自身的 opacity/visibility 是正常的，
            // 问题只能藏在祖先容器（opacity/transform/clip/visibility）或动画停在起始帧。
            try {
              var chain = [];
              var node2 = document.querySelector('canvas');
              var guard = 0;
              while (node2 && node2.nodeType === 1 && guard < 16) {
                var cs2 = getComputedStyle(node2);
                var r2 = node2.getBoundingClientRect();
                var tag2 = String(node2.tagName || '').toLowerCase();
                var idp = node2.id ? '#' + node2.id : '';
                var clsp = '';
                if (typeof node2.className === 'string' && node2.className) {
                  clsp = '.' + node2.className.split(/\s+/).slice(0, 3).join('.');
                }
                var anims = [];
                try {
                  var list2 = (node2.getAnimations ? node2.getAnimations() : []) || [];
                  for (var ai = 0; ai < list2.length && ai < 6; ai++) {
                    var a2 = list2[ai];
                    anims.push({
                      name: String(a2.animationName || '?'),
                      state: String(a2.playState || '?'),
                      time: Math.round(a2.currentTime || 0),
                      fill: String(
                        (a2.effect && a2.effect.getTiming ? a2.effect.getTiming().fill
                          : (a2.effect && a2.effect.fill)) || '?'
                      )
                    });
                  }
                } catch (e) {}
                chain.push({
                  name: tag2 + idp + clsp,
                  opacity: cs2.opacity,
                  visibility: cs2.visibility,
                  display: cs2.display,
                  transform: cs2.transform,
                  origin: cs2.transformOrigin,
                  clip: cs2.clipPath,
                  filter: cs2.filter,
                  z: cs2.zIndex,
                  position: cs2.position,
                  overflow: cs2.overflow,
                  rect: Math.round(r2.left) + ',' + Math.round(r2.top) + ' ' +
                    Math.round(r2.width) + 'x' + Math.round(r2.height),
                  anims: anims
                });
                node2 = node2.parentElement;
                guard++;
              }
              result.chain = chain;

              var texts = [];
              var all = document.querySelectorAll('body *');
              for (var ti = 0; ti < all.length && texts.length < 5; ti++) {
                var el3 = all[ti];
                if (el3.children.length > 0) { continue; }
                var tag3 = String(el3.tagName || '').toLowerCase();
                if (tag3 === 'script' || tag3 === 'style' || tag3 === 'noscript') { continue; }
                var txt = String(el3.textContent || '').trim();
                if (!txt) { continue; }
                var r3 = el3.getBoundingClientRect();
                if (r3.width < 2 || r3.height < 2) { continue; }
                var cs3 = getComputedStyle(el3);
                texts.push({
                  text: txt.slice(0, 16),
                  color: cs3.color,
                  opacity: cs3.opacity,
                  visibility: cs3.visibility,
                  rect: Math.round(r3.left) + ',' + Math.round(r3.top) + ' ' +
                    Math.round(r3.width) + 'x' + Math.round(r3.height)
                });
              }
              result.texts = texts;
              try {
                result.animTotal = document.getAnimations ? document.getAnimations().length : 0;
              } catch (e) {}
            } catch (e8) { result.error += 'chain:' + String(e8) + ';'; }

            // ---- 9 宫格 elementFromPoint：区分「画布透明」和「上面有遮罩」 ----
            try {
              function shortDesc(el) {
                if (!el || el.nodeType !== 1) { return 'null'; }
                var t = String(el.tagName || '').toLowerCase();
                var id = el.id ? '#' + el.id : '';
                var cls = '';
                try {
                  cls = (el.classList && el.classList.length)
                    ? '.' + Array.prototype.slice.call(el.classList).join('.') : '';
                } catch (e) {}
                return t + id + cls;
              }
              var grid = [
                ['中', 0.5, 0.5], ['左上', 0.2, 0.2], ['上中', 0.5, 0.2], ['右上', 0.8, 0.2],
                ['左中', 0.2, 0.5], ['右中', 0.8, 0.5], ['左下', 0.2, 0.8], ['下中', 0.5, 0.8],
                ['右下', 0.8, 0.8]
              ];
              var iw = Math.max(1, window.innerWidth);
              var ih = Math.max(1, window.innerHeight);
              for (var gi = 0; gi < grid.length; gi++) {
                var gx = Math.round(grid[gi][1] * iw);
                var gy = Math.round(grid[gi][2] * ih);
                var hit = null;
                try { hit = document.elementFromPoint(gx, gy); } catch (e) {}
                var h = {
                  p: grid[gi][0], x: gx, y: gy,
                  tag: '', id: '', cls: '', rect: '-', bg: '', op: '',
                  vis: '', disp: '', z: '', pos: '', chain: '-'
                };
                if (hit) {
                  var hcs = getComputedStyle(hit);
                  var hr = hit.getBoundingClientRect();
                  h.tag = String(hit.tagName || '').toLowerCase();
                  h.id = hit.id || '';
                  h.cls = (typeof hit.className === 'string') ? hit.className.slice(0, 60) : '';
                  h.rect = Math.round(hr.left) + ',' + Math.round(hr.top) + ' ' +
                    Math.round(hr.width) + 'x' + Math.round(hr.height);
                  h.bg = hcs.backgroundColor;
                  h.op = hcs.opacity;
                  h.vis = hcs.visibility;
                  h.disp = hcs.display;
                  h.z = hcs.zIndex;
                  h.pos = hcs.position;
                  var chain = [];
                  var node = hit;
                  var depth = 0;
                  while (node && node.nodeType === 1 && depth < 6) {
                    var ccs = getComputedStyle(node);
                    chain.push(shortDesc(node) + '{op' + ccs.opacity + ';z' + ccs.zIndex + ';' +
                      ccs.position + ';' + ccs.backgroundColor + '}');
                    node = node.parentElement;
                    depth++;
                  }
                  h.chain = chain.join(' < ');
                }
                result.hits.push(h);
              }
              var centerHit = result.hits.length ? result.hits[0] : null;
              var cvEl = document.querySelector('canvas');
              if (centerHit && centerHit.tag) {
                if (centerHit.tag === 'canvas') {
                  result.mask = '中心就是画布（无遮罩；画布自身透明或这一帧没画东西）';
                } else if (centerHit.tag === 'body' || centerHit.tag === 'html') {
                  result.mask = '中心命中 ' + centerHit.tag + '（没有画布，或画布不可命中：隐藏/尺寸0/pointer-events）';
                } else {
                  result.mask = '中心被 ' + centerHit.tag +
                    (centerHit.id ? '#' + centerHit.id : '') + ' 覆盖（有遮罩层或叠层）' +
                    (cvEl ? '' : '；页面里也没有 canvas');
                }
              }
            } catch (e3) { result.error += 'hit:' + String(e3) + ';'; }

            // ---- rAF 心跳 / 可见性 / Promise 拒绝 / 资源线路 ----
            try {
              var probe = window.__mfProbe || null;
              var nowMs = (window.performance && performance.now) ? performance.now() : Date.now();
              var frames = 0;
              if (probe && probe.stamps) {
                for (var si = 0; si < probe.stamps.length; si++) {
                  if (nowMs - probe.stamps[si] <= 500) { frames++; }
                }
              }
              var rej = window.__mfRejections || [];
              function countRecent(list, ref) {
                var c = 0;
                if (!list) { return 0; }
                for (var ci = 0; ci < list.length; ci++) {
                  if (ref - list[ci] <= 500) { c++; }
                }
                return c;
              }
              var res = [];
              try {
                var entries = (window.performance && performance.getEntriesByType)
                  ? performance.getEntriesByType('resource') : [];
                var jsCount = 0;
                for (var ri = 0; ri < entries.length; ri++) {
                  var e2 = entries[ri];
                  var n2 = String(e2.name || '');
                  if (!/\.js(\?|$)/i.test(n2) && n2.toLowerCase().indexOf('three') < 0) { continue; }
                  jsCount++;
                  if (jsCount <= 6) {
                    res.push(n2.replace(/^https?:\/\//, '').slice(0, 70) + ' ' +
                      Math.round(e2.duration || 0) + 'ms ' +
                      Math.round(e2.transferSize || 0) + 'B');
                  }
                }
                if (jsCount === 0) { res.push('没有 js 资源条目（three 可能内联或没发请求）'); }
                res.push('js条目共' + jsCount);
              } catch (e4) {}
              result.loop = {
                raf: frames,
                total: probe ? probe.raf : -1,
                vis: String(document.visibilityState || '?'),
                hidden: !!document.hidden,
                hasFocus: !!document.hasFocus(),
                installed: !!probe,
                rej: rej.length,
                lastRej: rej.length ? String(rej[rej.length - 1].m || '').slice(0, 120) : '',
                res: res.join(' | '),
                pageReq: probe ? probe.pageRequests : -1,
                pageFrames: probe ? countRecent(probe.pageStamps, nowMs) : -1,
                pageTotal: probe ? probe.pageFrames : -1
              };
              if (probe) {
                var renderRecent = 0;
                var stamps2 = probe.renderStamps || [];
                for (var rs = 0; rs < stamps2.length; rs++) {
                  if (nowMs - stamps2[rs] <= 1000) { renderRecent++; }
                }
                var lastRenderAgo = stamps2.length ? Math.round(nowMs - stamps2[stamps2.length - 1]) : -1;
                result.render = {
                  calls: probe.renderCalls,
                  perSecond: renderRecent,
                  triangles: probe.triangles,
                  drawCalls: probe.drawCalls,
                  renderers: probe.renderers,
                  lastAgo: lastRenderAgo
                };
              }
            } catch (e5) { result.error += 'loop:' + String(e5) + ';'; }
          } catch (e) {
            result.ok = false;
            result.error = String(e);
          }
          return JSON.stringify(result);
        })()
    """.trimIndent()

    fun parse(raw: String?): NativeGlProbe? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching {
            val jsonText = JSONTokener(raw).nextValue() as String
            val o = JSONObject(jsonText)
            val arr = o.optJSONArray("canvases")
            val canvases = mutableListOf<GlCanvasInfo>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    canvases += GlCanvasInfo(
                        cssW = c.optInt("w"),
                        cssH = c.optInt("h"),
                        bufferW = c.optInt("bw"),
                        bufferH = c.optInt("bh"),
                        uniform = c.optBoolean("uniform"),
                        sample = c.optString("sample"),
                        glError = c.optInt("glError"),
                        vendor = c.optString("vendor"),
                        renderer = c.optString("renderer"),
                        contextLost = c.optBoolean("lost"),
                        left = c.optInt("x"),
                        top = c.optInt("y"),
                    )
                }
            }
            val domJson = o.optJSONObject("dom")
            val dom = domJson?.let {
                DomSnapshot(
                    readyState = it.optString("ready"),
                    three = it.optBoolean("three"),
                    scriptCount = it.optInt("scripts", -1),
                    appHeight = it.optInt("appH", -1),
                    appRect = it.optString("appRect", "-"),
                    appChildren = it.optInt("appChildren", -1),
                    stageHeight = it.optInt("stageH", -1),
                    stageRect = it.optString("stageRect", "-"),
                    bodyScroll = it.optInt("bodyScroll", -1),
                    textLength = it.optInt("textLen", -1),
                )
            }
            val hitsJson = o.optJSONArray("hits")
            val hits = mutableListOf<HitTest>()
            if (hitsJson != null) {
                for (i in 0 until hitsJson.length()) {
                    val h = hitsJson.optJSONObject(i) ?: continue
                    hits += HitTest(
                        label = h.optString("p"),
                        x = h.optInt("x"),
                        y = h.optInt("y"),
                        tag = h.optString("tag"),
                        id = h.optString("id"),
                        cls = h.optString("cls"),
                        rect = h.optString("rect", "-"),
                        background = h.optString("bg"),
                        opacity = h.optString("op"),
                        visibility = h.optString("vis"),
                        display = h.optString("disp"),
                        zIndex = h.optString("z"),
                        position = h.optString("pos"),
                        chain = h.optString("chain", "-"),
                    )
                }
            }
            val loopJson = o.optJSONObject("loop")
            val loop = loopJson?.let {
                LoopSnapshot(
                    rafFrames = it.optInt("raf", -1),
                    totalFrames = it.optInt("total", -1),
                    visibility = it.optString("vis", "?"),
                    hidden = it.optBoolean("hidden"),
                    hasFocus = it.optBoolean("hasFocus"),
                    installed = it.optBoolean("installed"),
                    rejections = it.optInt("rej"),
                    lastRejection = it.optString("lastRej"),
                    resources = it.optString("res"),
                    pageRequests = it.optInt("pageReq", -1),
                    pageFrames = it.optInt("pageFrames", -1),
                    pageTotal = it.optInt("pageTotal", -1),
                )
            }
            val pixelsJson = o.optJSONObject("canvasPixels")
            val canvasPixels = pixelsJson?.let {
                CanvasPixels(
                    size = it.optString("size", "-"),
                    opaquePct = it.optInt("opaquePct"),
                    alphaZeroPct = it.optInt("alphaZeroPct"),
                    colors = it.optInt("colors"),
                    dominantPct = it.optInt("dominantPct"),
                    error = it.optString("error"),
                )
            }
            val styleJson = o.optJSONObject("style")
            fun elStyle(key: String): ElStyle? {
                val s = styleJson?.optJSONObject(key) ?: return null
                return ElStyle(
                    name = s.optString("name", key),
                    height = s.optString("height", "-"),
                    clientH = s.optInt("clientH", -1),
                    offsetH = s.optInt("offsetH", -1),
                    rect = s.optString("rect", "-"),
                    position = s.optString("position"),
                    display = s.optString("display"),
                    opacity = s.optString("opacity"),
                    visibility = s.optString("visibility"),
                    transform = s.optString("transform"),
                    filter = s.optString("filter"),
                    blend = s.optString("blend"),
                    pointer = s.optString("pointer"),
                    zIndex = s.optString("zIndex"),
                    minHeight = s.optString("minHeight"),
                    overflow = s.optString("overflow"),
                )
            }
            val style = styleJson?.let {
                StyleSnapshot(
                    canvas = elStyle("canvas"),
                    app = elStyle("app"),
                    body = elStyle("body"),
                    html = elStyle("html"),
                )
            }
            val renderJson = o.optJSONObject("render")
            val render = renderJson?.let {
                RenderCounts(
                    calls = it.optInt("calls", -1),
                    perSecond = it.optInt("perSecond", -1),
                    triangles = it.optInt("triangles", -1),
                    drawCalls = it.optInt("drawCalls", -1),
                    renderers = it.optInt("renderers", -1),
                    lastAgoMs = it.optInt("lastAgo", -1),
                )
            }
            val chainJson = o.optJSONArray("chain")
            val chain = mutableListOf<NodeStyle>()
            if (chainJson != null) {
                for (i in 0 until chainJson.length()) {
                    val n = chainJson.optJSONObject(i) ?: continue
                    val animsJson = n.optJSONArray("anims")
                    val anims = mutableListOf<AnimState>()
                    if (animsJson != null) {
                        for (j in 0 until animsJson.length()) {
                            val a = animsJson.optJSONObject(j) ?: continue
                            anims += AnimState(
                                name = a.optString("name", "?"),
                                playState = a.optString("state", "?"),
                                timeMs = a.optInt("time"),
                                fill = a.optString("fill", "?"),
                            )
                        }
                    }
                    chain += NodeStyle(
                        name = n.optString("name", "?"),
                        opacity = n.optDouble("opacity", 1.0).toFloat(),
                        visibility = n.optString("visibility", "visible"),
                        display = n.optString("display", "block"),
                        transform = n.optString("transform", "none"),
                        transformOrigin = n.optString("origin", "-"),
                        clip = n.optString("clip", "none"),
                        filter = n.optString("filter", "none"),
                        zIndex = n.optString("z", "auto"),
                        position = n.optString("position", "-"),
                        overflow = n.optString("overflow", "visible"),
                        rect = n.optString("rect", "-"),
                        anims = anims,
                    )
                }
            }
            val textsJson = o.optJSONArray("texts")
            val texts = mutableListOf<TextStyle>()
            if (textsJson != null) {
                for (i in 0 until textsJson.length()) {
                    val t = textsJson.optJSONObject(i) ?: continue
                    texts += TextStyle(
                        text = t.optString("text"),
                        color = t.optString("color"),
                        opacity = t.optDouble("opacity", 1.0).toFloat(),
                        visibility = t.optString("visibility", "visible"),
                        rect = t.optString("rect", "-"),
                    )
                }
            }
            NativeGlProbe(
                ok = o.optBoolean("ok", true),
                error = o.optString("error"),
                lost = o.optInt("lost"),
                restored = o.optInt("restored"),
                canvases = canvases,
                raw = jsonText,
                viewport = o.optString("viewport"),
                compat = o.optString("compat"),
                dom = dom,
                hits = hits,
                mask = o.optString("mask"),
                loop = loop,
                canvasPixels = canvasPixels,
                style = style,
                render = render,
                chain = chain,
                texts = texts,
                animTotal = o.optInt("animTotal"),
            )
        }.getOrNull()
    }
}
