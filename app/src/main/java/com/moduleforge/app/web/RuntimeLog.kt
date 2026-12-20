package com.moduleforge.app.web

import org.json.JSONObject
import org.json.JSONTokener

/** 模块运行时收集到的一条日志。level：1 = 警告，2 = 错误。 */
internal data class RuntimeLogEntry(
    val timeMs: Long,
    val level: Int,
    val message: String,
    val source: String,
    val line: Int,
)

/**
 * 运行日志采集：在页面 HTML 里、所有模块脚本之前注入钩子，
 * 捕获脚本错误、未处理的 Promise、console.error/warn、资源加载失败与 native 桥异常。
 * 只做记录，不改变页面原有行为。
 */
internal object RuntimeLog {

    private const val MARKER = "mf-runtime-log"

    fun script(): String = """
        (function () {
          if (window.__mfLogReady) { return; }
          window.__mfLogReady = true;
          var LOG = [];
          var MAX = 200;
          window.__mfLogs = LOG;
          function push(level, msg, src, line) {
            try {
              LOG.push({
                t: Date.now(),
                l: level,
                m: String(msg).slice(0, 500),
                s: src ? String(src) : '',
                n: line || 0
              });
              if (LOG.length > MAX) { LOG.splice(0, LOG.length - MAX); }
            } catch (e) {}
          }
          window.__mfClearLogs = function () { LOG.length = 0; };

          // 先记一条环境信息：WebView 版本、ES 模块支持、WebGL 能力、联网状态
          try {
            var ua = navigator.userAgent || '';
            var matched = /Chrome\/(\d+)/.exec(ua);
            var esm = ('noModule' in HTMLScriptElement.prototype);
            push(1, '运行环境：Chrome/' + (matched ? matched[1] : '?') +
              ' · ES模块=' + (esm ? '支持' : '不支持') +
              ' · WebGL=' + (window.WebGLRenderingContext ? '有' : '无') +
              ' · WebGL2=' + (window.WebGL2RenderingContext ? '有' : '无') +
              ' · 在线=' + (navigator.onLine === false ? '否' : '是'), '', 0);
            if (!esm) {
              push(2, '当前 WebView 不支持 ES 模块：页面里 type="module" 的脚本不会执行', '', 0);
            }
          } catch (e) {}

          // 页面解析完再检查是否用了模块脚本；不支持时直接弹原生提示，避免只看到白屏/转圈
          document.addEventListener('DOMContentLoaded', function () {
            try {
              var count = document.querySelectorAll('script[type="module"]').length;
              if (count > 0) {
                push(1, '页面包含 ' + count + ' 个 type="module" 脚本', '', 0);
              }
              if (count > 0 && !('noModule' in HTMLScriptElement.prototype)) {
                push(2, 'ES 模块不受支持，模块脚本已被跳过，请改用经典 script 写法', '', 0);
                if (window.native && typeof window.native.toast === 'function') {
                  try {
                    window.native.toast('当前系统 WebView 不支持 ES 模块，页面无法运行，请更新 Android System WebView');
                  } catch (e2) {}
                }
              }
            } catch (e) {}
          }, { once: true });

          window.addEventListener('error', function (ev) {
            if (ev && ev.target && ev.target !== window && ev.target.tagName) {
              var tag = ev.target.tagName.toLowerCase();
              push(2, '资源加载失败：' + tag + ' ' + (ev.target.src || ev.target.href || ''), '', 0);
              return;
            }
            push(2, (ev && ev.message) || '脚本错误', (ev && ev.filename) || '', (ev && ev.lineno) || 0);
          }, true);

          window.addEventListener('unhandledrejection', function (ev) {
            var r = ev ? ev.reason : null;
            var text = r && (r.message || r.stack) ? (r.message || r.stack) : r;
            push(2, '未处理的 Promise 异常：' + (text || ''), '', 0);
          });

          function wrapConsole(kind, level) {
            var original = console[kind];
            console[kind] = function () {
              var parts = [];
              for (var i = 0; i < arguments.length; i++) {
                var a = arguments[i];
                try { parts.push(typeof a === 'object' ? JSON.stringify(a) : String(a)); }
                catch (e) { parts.push(String(a)); }
              }
              push(level, parts.join(' '), '', 0);
              if (original) { try { original.apply(console, arguments); } catch (e) {} }
            };
          }
          wrapConsole('error', 2);
          wrapConsole('warn', 1);

          // 原位包装，避免替换 window.native 时把 ai 等属性一起丢掉
          try {
            var bridge = window.native;
            if (bridge) {
              var names = ['getItem', 'setItem', 'removeItem', 'clear', 'keys', 'toast', 'moduleId'];
              for (var i = 0; i < names.length; i++) {
                (function (name) {
                  var fn = bridge[name];
                  if (typeof fn !== 'function') { return; }
                  bridge[name] = function () {
                    try { return fn.apply(bridge, arguments); }
                    catch (e) {
                      push(2, 'native.' + name + ' 调用异常：' + (e && e.message ? e.message : e), '', 0);
                      throw e;
                    }
                  };
                })(names[i]);
              }
            }
          } catch (e) {}

          // 桥自检：下次真机上直接能在运行日志里看到
          if (!window.__mfBridgeState || !window.__mfBridgeState.raw) {
            push(2, 'AI 桥不可用：原生对象 __mfNativeRaw 未注入', '', 0);
          }
          if (!window.native || typeof window.native.ai !== 'function') {
            push(2, 'AI 桥不可用：window.native.ai 未定义', '', 0);
          }
        })();
    """.trimIndent()

    /** 插到 <head> 之后（没有 head 就前置），保证首屏脚本的报错也能被捕获。 */
    fun inject(html: String): String = HtmlInject.script(html, MARKER, script())

    /** 解析 evaluateJavascript 返回的 JSON 字符串，按时间倒序。 */
    fun parse(raw: String?): List<RuntimeLogEntry> {
        if (raw.isNullOrBlank() || raw == "null") return emptyList()
        return runCatching {
            val array = org.json.JSONArray(JSONTokener(raw).nextValue() as String)
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                RuntimeLogEntry(
                    timeMs = item.optLong("t"),
                    level = item.optInt("l", 1),
                    message = item.optString("m"),
                    source = item.optString("s"),
                    line = item.optInt("n"),
                )
            }.sortedByDescending { it.timeMs }
        }.getOrDefault(emptyList())
    }

    fun countErrors(raw: String?): Int {
        if (raw.isNullOrBlank() || raw == "null") return 0
        return runCatching {
            JSONObject(JSONTokener(raw).nextValue() as String).optInt("e")
        }.getOrDefault(0)
    }
}
