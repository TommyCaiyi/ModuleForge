package com.moduleforge.app.web

/**
 * 页面早期注入的 ES5 监听器：统计 WebGL 上下文丢失/恢复次数。
 * 必须早于模块自己的 three.js 初始化，才能捕获首次丢失。
 */
object GlWatch {

    private const val MARKER = "mf-gl-watch"

    fun script(): String = """
        (function () {
          try {
            if (window.__mfGlWatch) { return; }
            window.__mfGlWatch = 1;
            window.__mfCtxLost = 0;
            window.__mfCtxRestored = 0;
            var original = HTMLCanvasElement.prototype.getContext;
            HTMLCanvasElement.prototype.getContext = function (type) {
              var ctx = original.apply(this, arguments);
              try {
                var isGl = (type === 'webgl' || type === 'webgl2' || type === 'experimental-webgl');
                if (ctx && isGl && !this.__mfGlBound) {
                  this.__mfGlBound = true;
                  this.addEventListener('webglcontextlost', function () {
                    window.__mfCtxLost = (window.__mfCtxLost || 0) + 1;
                    try { console.error('[mf] WebGL context lost'); } catch (e) {}
                  }, false);
                  this.addEventListener('webglcontextrestored', function () {
                    window.__mfCtxRestored = (window.__mfCtxRestored || 0) + 1;
                  }, false);
                }
              } catch (e) {}
              return ctx;
            };
          } catch (e) {}
        })();
    """.trimIndent()

    fun inject(html: String): String = HtmlInject.script(html, MARKER, script())
}
