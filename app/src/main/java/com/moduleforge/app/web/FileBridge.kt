package com.moduleforge.app.web

/**
 * 页面侧的保存/下载支持。
 *
 *  - `native.saveFile(opts)`：把文本 / data URL / Blob 交给原生，走 SAF 保存；
 *  - `__mfDownloadBlob(id, url)`：DownloadListener 遇到 blob: 时回调进来，取回内容再保存；
 *  - `__mfSaveDone(id, ok, message)` / `__mfDownloadError(id, message)`：原生结果回传。
 */
internal object FileBridge {

    private const val MARKER = "mf-file-bridge"

    fun script(): String = """
        (function () {
          if (window.__mfFileReady) { return; }
          window.__mfFileReady = true;
          var seq = 0;
          var pending = {};

          window.__mfSaveDone = function (id, ok, message) {
            var p = pending[id];
            if (!p) { return; }
            delete pending[id];
            if (ok) {
              p.resolve(message || '已保存');
            } else {
              var err = new Error(message || '保存失败');
              if (message === '已取消') { err.name = 'AbortError'; }
              p.reject(err);
            }
          };

          window.__mfDownloadError = function (id, message) {
            try { console.error('下载失败：' + (message || '未知原因')); } catch (e) {}
            var p = pending[id];
            if (p) { delete pending[id]; p.reject(new Error(message || '下载失败')); }
          };

          function textToBase64(text) {
            var bytes = new TextEncoder().encode(text);
            var binary = '';
            for (var i = 0; i < bytes.length; i++) { binary += String.fromCharCode(bytes[i]); }
            return btoa(binary);
          }

          function base64OfDataUrl(dataUrl) {
            var index = dataUrl.indexOf(',');
            return index >= 0 ? dataUrl.slice(index + 1) : '';
          }

          function send(id, name, mime, base64) {
            var host = window.__mfNativeRaw;
            if (!host) { window.__mfSaveDone(id, false, '此功能需在模块工坊中运行'); return; }
            try {
              if (base64.length > 1500000 && typeof host.saveStart === 'function') {
                host.saveStart(id, name, mime);
                for (var i = 0; i < base64.length; i += 700000) {
                  host.saveChunk(id, base64.slice(i, i + 700000));
                }
                host.saveEnd(id);
              } else {
                host.saveFile(id, name, mime, base64);
              }
            } catch (e) {
              window.__mfSaveDone(id, false, '保存失败：' + (e && e.message ? e.message : e));
            }
          }

          function save(opts) {
            opts = opts || {};
            var name = String(opts.name || 'download');
            var mime = String(opts.mime || 'application/octet-stream');
            return new Promise(function (resolve, reject) {
              var id = 'sv_' + (++seq) + '_' + Date.now();
              pending[id] = { resolve: resolve, reject: reject };
              if (typeof opts.dataUrl === 'string' && opts.dataUrl.indexOf('data:') === 0) {
                send(id, name, mime, base64OfDataUrl(opts.dataUrl));
                return;
              }
              if (typeof opts.base64 === 'string' && opts.base64) {
                send(id, name, mime, opts.base64);
                return;
              }
              if (typeof opts.text === 'string') {
                send(id, name, mime, textToBase64(opts.text));
                return;
              }
              if (opts.blob) {
                var reader = new FileReader();
                reader.onload = function () {
                  send(id, name, mime, base64OfDataUrl(String(reader.result || '')));
                };
                reader.onerror = function () {
                  window.__mfSaveDone(id, false, '读取文件失败');
                };
                reader.readAsDataURL(opts.blob);
                return;
              }
              window.__mfSaveDone(id, false, '没有可保存的内容');
            });
          }

          function extFor(mime) {
            var map = {
              'image/png': 'png', 'image/jpeg': 'jpg', 'image/gif': 'gif', 'image/webp': 'webp',
              'application/pdf': 'pdf', 'text/plain': 'txt', 'text/html': 'html',
              'text/csv': 'csv', 'application/json': 'json', 'application/zip': 'zip'
            };
            return map[String(mime || '').toLowerCase()] || 'bin';
          }

          function saveBlob(id, blob, name, mime) {
            var reader = new FileReader();
            reader.onload = function () {
              send(id, name, mime, base64OfDataUrl(String(reader.result || '')));
            };
            reader.onerror = function () {
              window.__mfDownloadError(id, '读取文件失败');
            };
            reader.readAsDataURL(blob);
          }

          // DownloadListener 收到 blob: 时调用：先取回内容，再走同一条保存链路
          window.__mfDownloadBlob = function (id, url) {
            pending[id] = {
              resolve: function () {},
              reject: function () {}
            };
            fetch(url).then(function (response) {
              return response.blob();
            }).then(function (blob) {
              var stamp = new Date();
              var name = 'blob-' + stamp.getHours() + stamp.getMinutes() + stamp.getSeconds() +
                '.' + extFor(blob.type);
              saveBlob(id, blob, name, blob.type || 'application/octet-stream');
            }).catch(function (e) {
              window.__mfDownloadError(id, '读取文件失败：' + (e && e.message ? e.message : e));
            });
          };

          window.__mfSaveFile = save;
        })();
    """.trimIndent()

    fun inject(html: String): String = HtmlInject.script(html, MARKER, script())
}
