package com.moduleforge.app.web

/**
 * 页面侧 `window.native.ai(opts)` 的实现。
 *
 * 原生只负责网络与密钥，页面只拿到文本流：
 *   native.aiStart(id, {messages, stream}) → 原生流式请求
 *   原生回调 __mfAiDelta / __mfAiDone / __mfAiError
 * 页面卸载或用户取消时调用 native.aiCancel(id)，原生协程随之取消。
 */
internal object AiBridge {

    private const val MARKER = "mf-ai-bridge"

    fun script(): String = """
        (function () {
          if (window.__mfAiReady) { return; }
          window.__mfAiReady = true;
          var seq = 0;
          var handlers = {};

          window.__mfAiDelta = function (id, text) {
            var h = handlers[id];
            if (!h) { return; }
            h.full += text;
            if (h.onDelta) { try { h.onDelta(text); } catch (e) {} }
          };
          window.__mfAiDone = function (id, text) {
            var h = handlers[id];
            if (!h) { return; }
            delete handlers[id];
            if (h.cleanup) { h.cleanup(); }
            h.resolve(typeof text === 'string' ? text : h.full);
          };
          window.__mfAiError = function (id, message) {
            var h = handlers[id];
            if (!h) { return; }
            delete handlers[id];
            if (h.cleanup) { h.cleanup(); }
            h.reject(new Error(message || '调用失败'));
          };

          function normalizeContent(content) {
            if (content == null) { return ''; }
            if (typeof content === 'string') { return content; }
            if (Object.prototype.toString.call(content) === '[object Array]') {
              var parts = [];
              for (var i = 0; i < content.length; i++) {
                var part = content[i] || {};
                if (part.type === 'text') {
                  parts.push({ type: 'text', text: String(part.text == null ? '' : part.text) });
                } else if (part.type === 'image_url') {
                  var url = part.image_url;
                  if (url && typeof url === 'object') { url = url.url; }
                  parts.push({ type: 'image_url', image_url: { url: String(url == null ? '' : url) } });
                }
              }
              return parts;
            }
            return String(content);
          }

          function imageContent(prompt, images) {
            var parts = [{ type: 'text', text: String(prompt == null ? '' : prompt) }];
            if (Object.prototype.toString.call(images) === '[object Array]') {
              for (var i = 0; i < images.length; i++) {
                var img = images[i];
                var url = (img && typeof img === 'object') ? img.image_url : img;
                if (url && typeof url === 'object') { url = url.url; }
                if (url) { parts.push({ type: 'image_url', image_url: { url: String(url) } }); }
              }
            }
            return parts;
          }

          function hasContent(content) {
            if (content == null) { return false; }
            if (typeof content === 'string') { return content.length > 0; }
            if (Object.prototype.toString.call(content) === '[object Array]') { return content.length > 0; }
            return true;
          }

          function messagesOf(opts) {
            if (opts.messages && opts.messages.length) {
              var list = [];
              for (var i = 0; i < opts.messages.length; i++) {
                var m = opts.messages[i] || {};
                list.push({ role: m.role || 'user', content: normalizeContent(m.content) });
              }
              return list;
            }
            var result = [];
            if (opts.system) { result.push({ role: 'system', content: String(opts.system) }); }
            var prompt = String(opts.prompt == null ? '' : opts.prompt);
            var content = (opts.images && opts.images.length) ? imageContent(prompt, opts.images) : prompt;
            result.push({ role: 'user', content: content });
            return result;
          }

          function ai(opts) {
            opts = opts || {};
            var messages = messagesOf(opts);
            var last = messages[messages.length - 1];
            if (!last || !hasContent(last.content)) { return Promise.reject(new Error('prompt 不能为空')); }
            return new Promise(function (resolve, reject) {
              var id = 'ai_' + (++seq) + '_' + Date.now();
              var handler = {
                resolve: resolve,
                reject: reject,
                full: '',
                onDelta: typeof opts.onDelta === 'function' ? opts.onDelta : null,
                cleanup: null
              };
              handlers[id] = handler;

              if (opts.signal) {
                var onAbort = function () {
                  try { window.__mfNativeRaw.aiCancel(id); } catch (e) {}
                  if (handlers[id]) { delete handlers[id]; reject(new Error('已取消')); }
                };
                if (opts.signal.aborted) { onAbort(); return; }
                try {
                  opts.signal.addEventListener('abort', onAbort);
                  handler.cleanup = function () {
                    try { opts.signal.removeEventListener('abort', onAbort); } catch (e) {}
                  };
                } catch (e) {}
              }

              try {
                // 用原生对象而不是外壳：外壳只对外暴露 ai()，aiStart/aiCancel 是内部通道
                var host = window.__mfNativeRaw;
                if (!host || typeof host.aiStart !== 'function') { throw new Error('此功能需在模块工坊中运行'); }
                host.aiStart(id, JSON.stringify({ messages: messages, stream: opts.stream !== false }));
              } catch (e) {
                delete handlers[id];
                reject(new Error(e && e.message ? e.message : '调用失败'));
              }
            });
          }

          // 不往原生对象上挂属性（会被忽略），只暴露实现，由 BridgeShell 对外提供 native.ai
          window.__mfAiCall = ai;
        })();
    """.trimIndent()

    /** 插在 <head> 之后，位于 BridgeShell 之前（ai 用惰性委托，先后顺序不影响）。 */
    fun inject(html: String): String = HtmlInject.script(html, MARKER, script())
}
