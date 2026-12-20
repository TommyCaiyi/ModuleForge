package com.moduleforge.app.web

import android.content.Context

/**
 * 3D 模块在 App 内「只剩一片颜色」时，宿主侧可以逐级尝试的运行期兼容策略。
 *
 * 这些策略只改 WebView 里 WebGL 的运行参数（上下文属性、pixelRatio、色调映射、缓冲尺寸、
 * WebGL1 回退），不改用户已存的 HTML；每次重载后由 [ScreenCapture] 的真实像素判定是否恢复。
 */
enum class RenderStrategy(val id: Int, val title: String) {
    /** 完全不动页面：已存模块默认走这条，先测。 */
    NATIVE(0, "原生参数"),

    /** 上下文属性 + 渲染器参数：antialias 关、powerPreference 默认、preserveDrawingBuffer 开、pixelRatio 固定 1。 */
    RENDERER_ARGS(1, "①渲染参数"),

    /** 再压色调映射与阴影：NoToneMapping、shadowMap 关、输出编码回默认。 */
    TONE_MAPPING(2, "②色调阴影"),

    /** 再缩绘制缓冲：宽度上限 1024、禁用 alpha。 */
    SMALL_BUFFER(3, "③画布缓冲"),

    /** 最后只保留 WebGL1 上下文，并清掉已有的渲染层类型。 */
    WEBGL1(4, "④WebGL1"),
    ;

    fun next(): RenderStrategy? = values().firstOrNull { it.id == id + 1 }

    companion object {
        fun fromId(id: Int): RenderStrategy = values().firstOrNull { it.id == id } ?: NATIVE
    }
}

/** 按模块记住「上次能出画面」的策略，避免每次打开都从零试。 */
class RenderCompatStore(context: Context) {

    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun strategyOf(moduleId: String): RenderStrategy =
        RenderStrategy.fromId(prefs.getInt(KEY_PREFIX + moduleId, RenderStrategy.NATIVE.id))

    fun remember(moduleId: String, strategy: RenderStrategy) {
        prefs.edit().putInt(KEY_PREFIX + moduleId, strategy.id).apply()
    }

    /** 删除模块时同步落盘：紧接着用同一个 id 重建模块（合集往返）时必须读到「没记过」。 */
    fun forget(moduleId: String) {
        prefs.edit().remove(KEY_PREFIX + moduleId).commit()
    }

    private companion object {
        const val FILE = "mf_render_compat"
        const val KEY_PREFIX = "s_"
    }
}

/**
 * 在页面脚本之前注入的运行期兼容前导脚本（ES5）。
 *
 * 关键点：
 * 1. 必须比模块自己的 three.js 更早执行，所以插在 `<head>` 之后的第一段；
 * 2. 模块通常用 `<script src>` 动态加载 three，构造 `WebGLRenderer` 发生在 onload 的
 *    Promise 回调里，靠定时轮询会晚一拍。这里直接给 `window.THREE` 装 setter，
 *    再给 `THREE.WebGLRenderer` 装 setter，在 three 把自己的构造函数赋上去的瞬间完成包裹；
 * 3. 包裹只是改参数，保留原构造函数原型，`instanceof` 与后续 API 都不受影响。
 */
internal object RenderCompat {

    private const val MARKER = "mf-render-compat"

    fun inject(html: String, strategy: RenderStrategy): String {
        if (strategy == RenderStrategy.NATIVE) return html
        return HtmlInject.script(html, MARKER, script(strategy))
    }

    fun script(strategy: RenderStrategy): String =
        TEMPLATE.replace("__MF_STRATEGY__", strategy.id.toString())

    private val TEMPLATE: String = """
        (function () {
          var S = __MF_STRATEGY__;
          if (S <= 0) { return; }
          if (window.__mfRenderCompat) { return; }
          var state = { s: S, wrapped: 0, applied: [] };
          window.__mfRenderCompat = state;
          function note(key) {
            try { if (state.applied.length < 24) { state.applied.push(key); } } catch (e) {}
          }
          function warn(text) {
            try { console.error('[mf] 兼容层 ' + text); } catch (e) {}
          }

          // 1) 上下文创建属性：不让页面自己传的 antialias / alpha / powerPreference 生效
          try {
            var proto = HTMLCanvasElement.prototype;
            var origGetContext = proto.getContext;
            proto.getContext = function (type, attrs) {
              try {
                var name = String(type || '').toLowerCase();
                var isGl = (name === 'webgl' || name === 'experimental-webgl' || name === 'webgl2');
                if (isGl) {
                  if (S >= 4 && name === 'webgl2') { note('no-webgl2'); return null; }
                  var merged = {};
                  if (attrs) {
                    for (var key in attrs) {
                      if (Object.prototype.hasOwnProperty.call(attrs, key)) { merged[key] = attrs[key]; }
                    }
                  }
                  merged.antialias = false;
                  merged.powerPreference = 'default';
                  merged.preserveDrawingBuffer = true;
                  merged.failIfMajorPerformanceCaveat = false;
                  merged.desynchronized = false;
                  if (S >= 2) { merged.premultipliedAlpha = true; }
                  if (S >= 3) { merged.alpha = false; }
                  note('ctx-' + name);
                  return origGetContext.call(this, type, merged);
                }
              } catch (e) { warn('getContext 失败：' + e); }
              return origGetContext.apply(this, arguments);
            };
          } catch (e) { warn('getContext 注入失败：' + e); }

          // 2) 渲染器实例参数
          function tunePixelRatio(renderer) {
            if (S < 1) { return; }
            try { renderer.setPixelRatio(1); note('ratio-1'); } catch (e) {}
            try {
              var origin = renderer.setPixelRatio;
              if (typeof origin === 'function') {
                renderer.setPixelRatio = function () { return origin.call(this, 1); };
                note('ratio-lock');
              }
            } catch (e) {}
          }
          function tuneBufferSize(renderer) {
            if (S < 3) { return; }
            try {
              var origin = renderer.setSize;
              if (typeof origin === 'function') {
                renderer.setSize = function (width, height, updateStyle) {
                  var w = width;
                  var h = height;
                  if (width > 1024) {
                    var scale = 1024 / width;
                    w = 1024;
                    h = Math.max(1, Math.round(height * scale));
                  }
                  return origin.call(this, w, h, updateStyle);
                };
                note('size-cap-1024');
              }
            } catch (e) {}
          }
          function tuneRenderer(renderer) {
            if (!renderer) { return; }
            tunePixelRatio(renderer);
            if (S >= 2) {
              // 页面通常在 new WebGLRenderer() 之后才写 toneMapping / shadowMap，
              // 所以这里不是「赋一次值」，而是用访问器把这几个属性锁死。
              try {
                Object.defineProperty(renderer, 'toneMapping', {
                  configurable: true,
                  enumerable: true,
                  get: function () { return 0; },
                  set: function () {}
                });
                note('tone-locked');
              } catch (e) { try { renderer.toneMapping = 0; } catch (e2) {} }
              try {
                if (renderer.shadowMap) {
                  Object.defineProperty(renderer.shadowMap, 'enabled', {
                    configurable: true,
                    enumerable: true,
                    get: function () { return false; },
                    set: function () {}
                  });
                  note('shadow-locked');
                }
              } catch (e) { try { if (renderer.shadowMap) { renderer.shadowMap.enabled = false; } } catch (e2) {} }
              try {
                if ('outputEncoding' in renderer) {
                  Object.defineProperty(renderer, 'outputEncoding', {
                    configurable: true,
                    enumerable: true,
                    get: function () { return 3000; },
                    set: function () {}
                  });
                  note('encoding-locked');
                }
              } catch (e) {}
              try { if ('outputColorSpace' in renderer) { renderer.outputColorSpace = 'srgb'; } } catch (e) {}
            }
            tuneBufferSize(renderer);
          }

          // 3) 包裹 THREE.WebGLRenderer：只改构造参数，保留原型
          function wrapRenderer(Origin) {
            if (typeof Origin !== 'function' || Origin.__mfWrapped) { return Origin; }
            function Wrapped(attrs) {
              var params = attrs || {};
              params.antialias = false;
              params.powerPreference = 'default';
              params.preserveDrawingBuffer = true;
              params.failIfMajorPerformanceCaveat = false;
              if (S >= 3) { params.alpha = false; }
              var renderer = new Origin(params);
              try { state.wrapped++; } catch (e) {}
              try { state.lastRenderer = renderer; } catch (e) {}
              tuneRenderer(renderer);
              return renderer;
            }
            try { Wrapped.prototype = Origin.prototype; } catch (e) {}
            for (var key in Origin) {
              try { Wrapped[key] = Origin[key]; } catch (e) {}
            }
            Wrapped.__mfWrapped = 1;
            Wrapped.__mfOriginal = Origin;
            return Wrapped;
          }

          function hookThree(three) {
            if (!three || three.__mfThreeHooked) { return; }
            try { three.__mfThreeHooked = 1; } catch (e) { return; }
            var current = three.WebGLRenderer;
            try {
              Object.defineProperty(three, 'WebGLRenderer', {
                configurable: true,
                enumerable: true,
                get: function () { return current; },
                set: function (value) { current = wrapRenderer(value); }
              });
              note('three-hooked');
            } catch (e) {
              try { three.WebGLRenderer = wrapRenderer(current); } catch (e2) {}
            }
            if (current) { current = wrapRenderer(current); }
            // 把「three 到位」这件事同步告诉宿主观测器：它在同一瞬间给渲染器挂 render 计数，
            // 才不会和页面自己的 new WebGLRenderer 抢跑。
            try { if (typeof window.__mfOnThree === 'function') { window.__mfOnThree(three); } } catch (e) {}
          }

          var threeRef = null;
          try {
            Object.defineProperty(window, 'THREE', {
              configurable: true,
              enumerable: true,
              get: function () { return threeRef; },
              set: function (value) {
                threeRef = value;
                try { hookThree(value); } catch (e) { warn('hook THREE 失败：' + e); }
              }
            });
            note('three-proxy');
          } catch (e) { warn('window.THREE 代理失败：' + e); }
          if (window.THREE) {
            try { hookThree(window.THREE); } catch (e) {}
          }

          // 兜底：万一 THREE 是在本注入之前就存在的，定时补挂一段时间
          var tries = 0;
          var timer = setInterval(function () {
            tries++;
            try {
              if (window.THREE && !window.THREE.__mfThreeHooked) { hookThree(window.THREE); }
            } catch (e) {}
            if (tries > 200) { clearInterval(timer); }
          }, 50);
        })();
    """.trimIndent()
}
