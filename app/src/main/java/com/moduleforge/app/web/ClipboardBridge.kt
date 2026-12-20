package com.moduleforge.app.web

/**
 * 页面侧系统剪贴板桥：`window.native.clipboard.readText()` / `writeText(text)`。
 *
 * 为什么不在模块里直接用 `navigator.clipboard`：
 *  - `readText()` 需要 `clipboard-read` 权限，Android WebView 没有权限弹窗，
 *    `PermissionRequest.Resource` 里也没有剪贴板项，页面只能拿到 NotAllowedError；
 *  - `writeText()` 需要用户手势与页面焦点，自动调用（如 onload）会失败；
 *  - `document.execCommand('copy')` 只在有选区 + 用户手势时可用，且没有对应的 paste。
 *
 * 桥本身是 Promise 风格，与 `window.native.ai` / `saveFile` 一致：
 * `__mfNativeRaw.clipboardRead(id)` / `clipboardWrite(id, text)` → 原生主线程执行后回调
 * `window.__mfClipboardDone(id, ok, textOrMessage)`。失败一律 reject 可读错误，不静默。
 */
internal object ClipboardBridge {

    internal const val MARKER = "mf-clipboard-bridge"

    fun script(): String = """
        (function () {
          if (window.__mfClipboardReady) { return; }
          window.__mfClipboardReady = true;
          var seq = 0;
          var pending = {};

          window.__mfClipboardDone = function (id, ok, payload) {
            var p = pending[id];
            if (!p) { return; }
            delete pending[id];
            if (ok) {
              p.resolve(typeof payload === 'string' ? payload : '');
            } else {
              p.reject(new Error(payload || '剪贴板操作失败'));
            }
          };

          function call(kind, text) {
            return new Promise(function (resolve, reject) {
              var host = window.__mfNativeRaw;
              if (!host || typeof host.clipboardRead !== 'function') {
                reject(new Error('此功能需在模块工坊中运行'));
                return;
              }
              var id = 'cb_' + (++seq) + '_' + Date.now();
              pending[id] = { resolve: resolve, reject: reject };
              try {
                if (kind === 'read') {
                  host.clipboardRead(id);
                } else {
                  host.clipboardWrite(id, String(text == null ? '' : text));
                }
              } catch (e) {
                delete pending[id];
                reject(new Error('剪贴板调用失败：' + (e && e.message ? e.message : e)));
              }
            });
          }

          window.__mfClipboardRead = function () { return call('read'); };
          window.__mfClipboardWrite = function (text) { return call('write', text); };
        })();
    """.trimIndent()

    /** 插在 <head> 之后；BridgeShell 通过惰性委托暴露，先后顺序不影响。 */
    fun inject(html: String): String = HtmlInject.script(html, MARKER, script())
}
