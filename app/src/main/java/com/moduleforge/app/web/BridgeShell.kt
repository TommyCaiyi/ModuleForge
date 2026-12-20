package com.moduleforge.app.web

/**
 * 纯 JS 的 `window.native` 外壳。
 *
 * 关键点：`addJavascriptInterface` 注入的是 Java 对象，页面上往它身上扔新属性
 * （如 `window.native.ai = fn`）会被静默忽略，所以不能把 `ai` 挂在那上面。
 * 这里把原生对象放在 `window.__mfNativeRaw`，另建一个普通 JS 对象做 window.native，
 * 方法逐个委托给原生，`ai` 也就能稳定挂上。
 */
internal object BridgeShell {

    private const val MARKER = "mf-native-shell"

    private val DELEGATED = listOf("getItem", "setItem", "removeItem", "clear", "keys", "toast", "moduleId")

    fun script(): String = """
        (function () {
          if (window.__mfShellReady) { return; }
          window.__mfShellReady = true;
          var raw = window.__mfNativeRaw || null;
          window.__mfBridgeState = { raw: !!raw };

          var shell = {};
          var names = [${DELEGATED.joinToString(", ") { "'$it'" }}];
          for (var i = 0; i < names.length; i++) {
            (function (name) {
              shell[name] = function () {
                if (!raw || typeof raw[name] !== 'function') {
                  if (name === 'moduleId') { return ''; }
                  throw new Error('宿主未提供 native.' + name);
                }
                return raw[name].apply(raw, arguments);
              };
            })(names[i]);
          }

          // ai 在 AiBridge 里实现；这里做成惰性委托，脚本先后顺序不影响调用
          shell.ai = function (opts) {
            if (typeof window.__mfAiCall === 'function') { return window.__mfAiCall(opts); }
            return Promise.reject(new Error('此功能需在模块工坊中运行'));
          };

          // saveFile 同样惰性委托给 FileBridge
          shell.saveFile = function (opts) {
            if (typeof window.__mfSaveFile === 'function') { return window.__mfSaveFile(opts); }
            return Promise.reject(new Error('此功能需在模块工坊中运行'));
          };

          // 剪贴板读写在 ClipboardBridge 里实现（WebView 的 navigator.clipboard 读不到系统剪贴板）
          shell.clipboard = {
            readText: function () {
              if (typeof window.__mfClipboardRead === 'function') { return window.__mfClipboardRead(); }
              return Promise.reject(new Error('此功能需在模块工坊中运行'));
            },
            writeText: function (text) {
              if (typeof window.__mfClipboardWrite === 'function') { return window.__mfClipboardWrite(text); }
              return Promise.reject(new Error('此功能需在模块工坊中运行'));
            }
          };

          try {
            window.native = shell;
          } catch (e) {
            try {
              Object.defineProperty(window, 'native', {
                value: shell, writable: true, configurable: true
              });
            } catch (e2) {}
          }
        })();
    """.trimIndent()

    /** 插在 <head> 之后最前面：保证模块任何脚本执行前 window.native 已就绪。 */
    fun inject(html: String): String = HtmlInject.script(html, MARKER, script())
}
