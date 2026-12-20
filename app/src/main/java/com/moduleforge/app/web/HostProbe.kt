package com.moduleforge.app.web

import android.view.View
import android.webkit.WebView

/**
 * 宿主侧「观测器」。
 *
 * 为什么必须在原生这一侧装：模块 HTML 一个字节都不能改（纯模式对照要保证注入为零），
 * 但真机取证需要几类只有提前挂监听才拿得到的数据：
 * 1. `unhandledrejection`：three.js 的 Promise 链失败不会抛同步错误，控制台里也不一定有；
 * 2. **页面帧 vs 观测器帧**：只数 rAF 总数会分不清「页面自己在动画」和「观测器自己在转」。
 *    这里包裹 `window.requestAnimationFrame`，观测器用保留的原始引用排自己的帧，
 *    页面帧单独计数 —— 页面帧=0 才说明页面动画循环没启动；
 * 3. **render 调用次数**：在 `THREE.WebGLRenderer` 构造时包一层 `render`，
 *    统计累计/最近 1 秒调用数，以及 `renderer.info.render.triangles/calls`。
 *    「render 一直在跑、屏幕却同色」和「render 根本没人调」是两种完全不同的故障；
 * 4. 帧时间戳序列：用来算 500ms 内到底跑了几帧。
 *
 * 这些脚本由 `onPageCommitVisible` 通过 `evaluateJavascript` 注入，属于宿主侧执行，
 * 不写进模块 HTML，所以纯模式/现有模式跑的是同一份观测器，对照才成立。
 */
internal object HostProbe {

    val INSTALL: String = """
        (function () {
          try {
            if (window.__mfProbe && window.__mfProbe.raf !== undefined) { return 'already'; }
            var p = {
              raf: 0, total: 0, stamps: [],
              pageRequests: 0, pageFrames: 0, pageStamps: [],
              renderCalls: 0, renderStamps: [], triangles: -1, drawCalls: -1, renderers: 0,
              rejects: [], errors: [], installedAt: Date.now()
            };
            window.__mfProbe = p;
            window.__mfRejections = [];
            window.addEventListener('unhandledrejection', function (e) {
              try {
                var r = e && e.reason;
                var text = (r && r.message) ? String(r.message) : String(r);
                window.__mfRejections.push({ t: Date.now(), m: text });
                if (window.__mfRejections.length > 8) { window.__mfRejections.shift(); }
              } catch (e2) {}
            });
            window.addEventListener('error', function (e) {
              try {
                window.__mfErrors = window.__mfErrors || [];
                window.__mfErrors.push({ t: Date.now(), m: String(e.message || '') });
                if (window.__mfErrors.length > 8) { window.__mfErrors.shift(); }
              } catch (e2) {}
            });

            function nowMs(ts) {
              if (ts && ts > 0) { return ts; }
              if (window.performance && window.performance.now) { return window.performance.now(); }
              return Date.now();
            }

            // ---- 1) 区分页面帧与观测器帧 ----
            var origRaf = window.requestAnimationFrame;
            if (typeof origRaf === 'function') {
              var observerRaf = function (cb) { return origRaf.call(window, cb); };
              window.requestAnimationFrame = function (cb) {
                p.pageRequests++;
                return observerRaf.call(window, function (ts) {
                  p.pageFrames++;
                  var t = nowMs(ts);
                  p.pageStamps.push(Math.round(t));
                  if (p.pageStamps.length > 120) { p.pageStamps.shift(); }
                  return cb.call(window, ts);
                });
              };
              var tick = function (ts) {
                p.raf++;
                p.total++;
                p.stamps.push(Math.round(nowMs(ts)));
                if (p.stamps.length > 120) { p.stamps.shift(); }
                try { observerRaf(tick); } catch (e) {}
              };
              try { observerRaf(tick); } catch (e) { p.raf = -1; }
            } else {
              p.raf = -2;
            }

            // ---- 2) THREE.WebGLRenderer.render 调用计数 ----
            function wrapRender(renderer) {
              if (!renderer || renderer.__mfRenderWrapped) { return renderer; }
              var orig = renderer.render;
              if (typeof orig !== 'function') { return renderer; }
              renderer.render = function (scene, camera) {
                p.renderCalls++;
                p.renderStamps.push(Math.round(nowMs(0)));
                if (p.renderStamps.length > 120) { p.renderStamps.shift(); }
                var out = orig.call(this, scene, camera);
                try {
                  var info = renderer.info;
                  if (info && info.render) {
                    p.triangles = info.render.triangles;
                    p.drawCalls = info.render.calls;
                  }
                } catch (e) {}
                return out;
              };
              renderer.__mfRenderWrapped = 1;
              return renderer;
            }

            function wrapCtor(Origin) {
              if (typeof Origin !== 'function' || Origin.__mfCountWrapped) { return Origin; }
              function Patched() {
                var args = [].slice.call(arguments);
                var renderer = new (Function.prototype.bind.apply(Origin, [null].concat(args)))();
                p.renderers++;
                return wrapRender(renderer);
              }
              try { Patched.prototype = Origin.prototype; } catch (e) {}
              for (var key in Origin) {
                try { Patched[key] = Origin[key]; } catch (e) {}
              }
              Patched.__mfCountWrapped = 1;
              Patched.__mfOrigin = Origin;
              return Patched;
            }

            function instrument(three) {
              if (!three || three.__mfRenderCounted) { return; }
              try { three.__mfRenderCounted = 1; } catch (e) { return; }
              var current = three.WebGLRenderer;
              try {
                Object.defineProperty(three, 'WebGLRenderer', {
                  configurable: true,
                  enumerable: true,
                  get: function () { return current; },
                  set: function (value) { current = wrapCtor(value); }
                });
              } catch (e) {
                try { three.WebGLRenderer = wrapCtor(current); } catch (e2) {}
              }
              if (current) { current = wrapCtor(current); }
            }

            // 兼容层（RenderCompat）在 three 到位后会调这个回调，保证时序确定
            window.__mfOnThree = function (three) {
              try { instrument(three); } catch (e) {}
            };

            // 用一个 window.THREE 的代理在「three 赋值的那一瞬间」完成挂载：
            // 定时轮询会和页面自己的脚本抢时间（页面在 three 的 onload 回调里立刻 new 渲染器），
            // 抢输了就永远数不到 render 调用。
            var prevDesc = null;
            try { prevDesc = Object.getOwnPropertyDescriptor(window, 'THREE'); } catch (e) {}
            var threeValue = null;
            try {
              if (prevDesc && prevDesc.get) { threeValue = prevDesc.get.call(window); }
            } catch (e) {}
            try {
              Object.defineProperty(window, 'THREE', {
                configurable: true,
                enumerable: true,
                get: function () {
                  try {
                    if (prevDesc && prevDesc.get) { return prevDesc.get.call(window); }
                  } catch (e) {}
                  return threeValue;
                },
                set: function (v) {
                  threeValue = v;
                  try {
                    if (prevDesc && prevDesc.set) { prevDesc.set.call(window, v); }
                  } catch (e) {}
                  try { instrument(v); } catch (e) {}
                }
              });
            } catch (e) {
              // 代理失败就退回定时补挂
            }
            if (threeValue) { instrument(threeValue); }
            var tries = 0;
            var timer = setInterval(function () {
              tries++;
              try {
                var t = window.THREE;
                if (t) { instrument(t); clearInterval(timer); }
              } catch (e) {}
              if (tries > 400) { clearInterval(timer); }
            }, 50);
            return 'ok';
          } catch (e) {
            return 'fail:' + String(e);
          }
        })()
    """.trimIndent()

    fun install(webView: WebView) {
        WebViewThread.evaluate(webView, INSTALL)
    }
}

/**
 * 宿主侧渲染循环修复。
 *
 * 只有在数据支持「渲染循环没跑 / 页面不可见」时才动手（页面帧为 0，或页面自报不可见），
 * 动作全部是运行期恢复可见性/清渲染层，不触碰模块 HTML，也不影响已保存的生成能力：
 * - `onResume` + `resumeTimers`：WebView 被宿主暂停计时器/动画时，rAF 会彻底停住；
 * - 清掉 `LAYER_TYPE_SOFTWARE/HARDWARE`：软件层下 WebGL 必然不可用，硬件层在部分机型
 *   与 Compose 叠层时会拿到空帧；
 * - `invalidate`：请求重新合成一帧。
 */
internal object HostLoopFix {

    fun apply(webView: WebView, rafFrames: Int, visibility: String): List<String> {
        val stalled = rafFrames <= 0 || !visibility.equals("visible", ignoreCase = true)
        if (!stalled) return emptyList()
        val actions = mutableListOf<String>()
        if (!visibility.equals("visible", ignoreCase = true) && visibility.isNotBlank()) {
            actions += "页面可见性=$visibility"
        }
        runCatching {
            webView.onResume()
            actions += "onResume()"
        }
        runCatching {
            webView.resumeTimers()
            actions += "resumeTimers()"
        }
        if (webView.layerType != View.LAYER_TYPE_NONE) {
            runCatching {
                webView.setLayerType(View.LAYER_TYPE_NONE, null)
                actions += "清渲染层"
            }
        }
        runCatching {
            webView.requestLayout()
            webView.invalidate()
            actions += "requestLayout+invalidate"
        }
        return actions
    }
}
