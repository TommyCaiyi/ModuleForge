package com.moduleforge.app.web

import android.webkit.WebView

/**
 * 页面视口契约 + 底部面板兼容层。
 *
 * 背景：`100vh` 和 `position: fixed; bottom: 0` 都以「布局视口」为参照。Android WebView 一旦
 * 布局视口比实际可见区域高（缩放、页面被撑高、WebView 尺寸与可见区域不一致），
 * 贴底面板就会落到屏幕下方，只露出最上面一条把手，而 `inset: 0` 的遮罩因为尺寸过大
 * 反而看起来是正常的 —— 这正是「遮罩正常、面板不见了」的成因。
 *
 * 这里做两件事，都不修改模块自身的 HTML：
 * 1. 注入 `--app-vh` / `--app-vw` / `--app-safe-bottom`，让新模块可以直接拿到可见高度；
 * 2. 一旦检测到布局视口高于可见区域，就把 `position: fixed; bottom: 0` 的底部面板整体上移
 *    同样的差值，使它的底边重新贴住用户看得到的底部；视口恢复一致时自动还原。
 *    全屏遮罩（铺满布局视口的 fixed 元素）保持原样，不影响遮罩覆盖。
 */
internal object ViewportShim {

    const val VH_VAR = "--app-vh"
    const val VW_VAR = "--app-vw"
    const val SAFE_BOTTOM_VAR = "--app-safe-bottom"

    /** 注入块的标记：保证 [inject] 幂等，也方便测试断言「这一层确实装上了」。 */
    const val MARKER = "mf-viewport-shim"

    /**
     * 把视口契约作为模块能力注入进 HTML。
     *
     * 生成提示词要求模块用 `var(--app-vh, 100vh)` 布局，因此**两条运行链路都必须注入**：
     * 只靠宿主在页面加载完再 `evaluateJavascript` 是不够的（默认链路以前完全没装，底部面板会跑出屏幕外）。
     */
    fun inject(html: String): String = HtmlInject.script(html, MARKER, script())

    fun script(): String = """
        (function () {
          try {
            var root = document.documentElement;
            if (!root) { return; }
            // 每次注入都重建同步函数：模块若自带旧版内联 shim，旧实现会被这里替换；
            // 旧 shim 已排队的定时器仍会执行，但上面用 important 写变量，不会被改回 0。
            window.__mfViewportSync = (function () {
                var touched = [];
                var lastDelta = -1;
                var lastVhFix = -1;
                function visibleBottom() {
                  var vv = window.visualViewport;
                  if (vv && vv.height > 0) { return vv.offsetTop + vv.height; }
                  return window.innerHeight;
                }
                function restore() {
                  for (var i = 0; i < touched.length; i++) {
                    var t = touched[i];
                    if (t.el.style.bottom === t.value) { t.el.style.bottom = t.original; }
                  }
                  touched = [];
                }
                function declaredVhMax(el) {
                  try {
                    var sheets = document.styleSheets;
                    for (var i = 0; i < sheets.length; i++) {
                      var rules = sheets[i].cssRules || [];
                      for (var j = 0; j < rules.length; j++) {
                        var r = rules[j];
                        if (!r.selectorText || !r.style) { continue; }
                        var m = /^\s*(\d*\.?\d+)vh\s*$/i.exec(r.style.maxHeight || '');
                        if (!m) { continue; }
                        try {
                          if (el.matches(r.selectorText)) { return parseFloat(m[1]); }
                        } catch (e) {}
                      }
                    }
                  } catch (e) {}
                  return null;
                }
                // 某些 WebView 首帧以 0 高度视口排版，之后不再重算 vh：
                // 表现为 max-height:84vh 计算成 0px，面板只剩 padding。用探针确认后再修。
                function fixStaleVhMaxHeight(vh) {
                  if (!document.body) { return; }
                  var probe = document.createElement('div');
                  probe.style.cssText = 'position:absolute;left:-9999px;top:0;width:1px;height:100vh;visibility:hidden;pointer-events:none';
                  document.body.appendChild(probe);
                  var probeH = probe.getBoundingClientRect().height;
                  document.body.removeChild(probe);
                  if (probeH > vh * 0.5) { return; }
                  var all = document.querySelectorAll('body *');
                  for (var i = 0; i < all.length; i++) {
                    var el = all[i];
                    var cs = getComputedStyle(el);
                    if (cs.maxHeight !== '0px' || cs.position !== 'fixed') { continue; }
                    if (el.scrollHeight <= 40) { continue; }
                    var rect = el.getBoundingClientRect();
                    if (rect.width < window.innerWidth * 0.5) { continue; }
                    var ratio = declaredVhMax(el);
                    var limit = ratio === null ? Math.round(vh * 0.84) : Math.round(vh * ratio / 100);
                    if (limit > 40) { el.style.maxHeight = limit + 'px'; }
                  }
                }
                return function sync() {
                  var vv = window.visualViewport;
                  // 部分 WebView 首帧 visualViewport.height 为 0，必须回退到布局视口；
                  // 否则 --app-vh=0 会把 height:var(--app-vh,100vh) 的根容器压成 0（整页只剩背景色）。
                  var h = Math.round(vv && vv.height > 0 ? vv.height : 0);
                  if (h <= 0) {
                    h = Math.round(root.clientHeight || window.innerHeight ||
                      (document.body ? document.body.clientHeight : 0) || 0);
                  }
                  var w = Math.round(vv && vv.width > 0 ? vv.width : 0);
                  if (w <= 0) {
                    w = Math.round(root.clientWidth || window.innerWidth ||
                      (document.body ? document.body.clientWidth : 0) || 0);
                  }
                  // important：模块若自带旧版内联 shim（导出再导入），它的 300/1200ms 定时同步
                  // 也无法把已修正的值覆盖回 0。
                  if (h > 0) {
                    root.style.setProperty('$VH_VAR', h + 'px', 'important');
                  } else {
                    root.style.removeProperty('$VH_VAR');
                  }
                  if (w > 0) {
                    root.style.setProperty('$VW_VAR', w + 'px', 'important');
                  } else {
                    root.style.removeProperty('$VW_VAR');
                  }
                  root.style.setProperty('$SAFE_BOTTOM_VAR', '0px');
                  window.__mfViewport = {
                    height: h,
                    width: w,
                    innerHeight: window.innerHeight,
                    clientHeight: root.clientHeight,
                    offsetTop: vv ? Math.round(vv.offsetTop) : 0
                  };
                  if (h > 0 && h !== lastVhFix) {
                    lastVhFix = h;
                    fixStaleVhMaxHeight(h);
                  }
                  var delta = Math.round(window.innerHeight - visibleBottom());
                  if (delta <= 2) {
                    if (lastDelta !== 0) { restore(); lastDelta = 0; }
                    return;
                  }
                  if (delta === lastDelta) { return; }
                  restore();
                  lastDelta = delta;
                  var all = document.querySelectorAll('body *');
                  for (var i = 0; i < all.length; i++) {
                    var el = all[i];
                    var cs = getComputedStyle(el);
                    if (cs.position !== 'fixed' || cs.bottom !== '0px') { continue; }
                    var rect = el.getBoundingClientRect();
                    if (rect.height <= 0 || rect.width < window.innerWidth * 0.5) { continue; }
                    if (rect.top <= 1 && rect.height >= window.innerHeight - 4) { continue; }
                    touched.push({ el: el, original: el.style.bottom || '', value: delta + 'px' });
                    el.style.bottom = delta + 'px';
                  }
                };
              })();
              if (!window.__mfViewportBound) {
              window.__mfViewportBound = true;
              window.addEventListener('resize', window.__mfViewportSync);
              window.addEventListener('orientationchange', window.__mfViewportSync);
              if (window.visualViewport) {
                window.visualViewport.addEventListener('resize', window.__mfViewportSync);
                window.visualViewport.addEventListener('scroll', window.__mfViewportSync);
              }
              setTimeout(window.__mfViewportSync, 300);
              setTimeout(window.__mfViewportSync, 1200);
              setTimeout(window.__mfViewportSync, 1500);
              setTimeout(window.__mfViewportSync, 2500);
            }
            window.__mfViewportSync();
            if (document.readyState === 'loading') {
              document.addEventListener('DOMContentLoaded', window.__mfViewportSync);
            }
            window.addEventListener('load', window.__mfViewportSync);
            if (window.requestAnimationFrame) { window.requestAnimationFrame(window.__mfViewportSync); }
          } catch (e) {}
        })();
    """.trimIndent()

    fun install(webView: WebView) {
        webView.evaluateJavascript(script(), null)
    }
}
