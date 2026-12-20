package com.moduleforge.app.web

/**
 * 在缺少 Web Speech API 的 WebView 里补一套 `speechSynthesis` / `SpeechSynthesisUtterance`。
 *
 * Android WebView 没有实现 Web Speech 的语音合成（`window.speechSynthesis` 不存在），
 * 模块按标准 API 写的朗读逻辑会直接走「不支持」分支。这里把标准 API 映射到宿主的
 * [TtsHost]（系统 TextToSpeech）：
 *  - speak → __mfTtsRaw.speak(id, text, lang, rate, pitch)
 *  - cancel → __mfTtsRaw.cancel()
 *  - 宿主合成结束/失败后回调 __mfTtsEvent(id, 'end'|'error', detail)
 *
 * 只在浏览器本身没有该 API 时安装，桌面/支持该 API 的环境保持原生实现不变。
 */
internal object TtsBridge {

    const val MARKER = "mf-tts-polyfill"
    const val JS_INTERFACE = "__mfTtsRaw"
    const val EVENT_FN = "__mfTtsEvent"

    fun script(): String = """
        (function () {
          if (window.__mfTtsReady) { return; }
          window.__mfTtsReady = true;
          if (window.speechSynthesis && window.SpeechSynthesisUtterance) { return; }

          var raw = window.__mfTtsRaw || null;
          var seq = 0;
          var current = null;
          var paused = false;

          var voices = [{
            name: '系统中文语音',
            lang: 'zh-CN',
            voiceURI: 'moduleforge-tts-zh',
            localService: true,
            default: true
          }];

          function Utterance(text) {
            this.text = String(text == null ? '' : text);
            this.lang = 'zh-CN';
            this.rate = 1;
            this.pitch = 1;
            this.volume = 1;
            this.voice = null;
            this.onstart = null;
            this.onend = null;
            this.onerror = null;
            this.onpause = null;
            this.onresume = null;
            this.onboundary = null;
            this._id = '';
            this._listeners = {};
          }
          Utterance.prototype.addEventListener = function (type, fn) {
            if (typeof fn !== 'function' || !type) { return; }
            (this._listeners[type] || (this._listeners[type] = [])).push(fn);
          };
          Utterance.prototype.removeEventListener = function (type, fn) {
            var list = this._listeners[type] || [];
            var i = list.indexOf(fn);
            if (i >= 0) { list.splice(i, 1); }
          };
          function emit(u, type, event) {
            var handler = u['on' + type];
            if (typeof handler === 'function') {
              try { handler.call(u, event || {}); } catch (e) {}
            }
            var list = (u._listeners[type] || []).slice();
            for (var i = 0; i < list.length; i++) {
              try { list[i].call(u, event || {}); } catch (e) {}
            }
          }
          function fail(u, error) {
            if (!u) { return; }
            emit(u, 'error', { error: error || 'synthesis-failed', charIndex: 0, elapsedTime: 0 });
          }

          var synth = {
            speaking: false,
            pending: false,
            paused: false,
            onvoiceschanged: null,
            getVoices: function () { return voices.slice(); },
            speak: function (u) {
              if (!u) { return; }
              if (current) {
                var old = current;
                current = null;
                fail(old, 'interrupted');
              }
              synth.pending = true;
              synth.paused = false;
              if (!raw || typeof raw.speak !== 'function') {
                synth.pending = false;
                fail(u, 'synthesis-failed');
                return;
              }
              u._id = 'mf-' + (++seq);
              current = u;
              synth.speaking = true;
              try {
                raw.speak(u._id, String(u.text || ''), String(u.lang || 'zh-CN'),
                  Number(u.rate) || 1, Number(u.pitch) || 1);
              } catch (e) {
                current = null;
                synth.speaking = false;
                synth.pending = false;
                fail(u, 'synthesis-failed');
                return;
              }
              setTimeout(function () {
                if (current === u) {
                  synth.pending = false;
                  emit(u, 'start', {});
                }
              }, 0);
            },
            cancel: function () {
              var u = current;
              current = null;
              synth.speaking = false;
              synth.pending = false;
              synth.paused = false;
              if (raw && typeof raw.cancel === 'function') {
                try { raw.cancel(); } catch (e) {}
              }
              if (u) { fail(u, 'canceled'); }
            },
            pause: function () {
              if (!synth.speaking) { return; }
              paused = true;
              synth.paused = true;
              var u = current;
              current = null;
              synth.speaking = false;
              if (raw && typeof raw.cancel === 'function') {
                try { raw.cancel(); } catch (e) {}
              }
              if (u) {
                emit(u, 'pause', {});
                emit(u, 'error', { error: 'interrupted', charIndex: 0, elapsedTime: 0 });
              }
            },
            resume: function () {
              // 系统 TTS 不支持可靠地从任意字符位置续读，恢复时从当前句重新开始
              if (!paused) { return; }
              paused = false;
              synth.paused = false;
            }
          };

          window.__mfTtsEvent = function (id, event, error) {
            var u = current;
            if (!u || u._id !== id) { return; }
            if (event === 'start') { return; }
            current = null;
            synth.speaking = false;
            synth.pending = false;
            if (event === 'end') {
              emit(u, 'end', {});
            } else {
              fail(u, error || 'synthesis-failed');
            }
          };

          try {
            if (!window.SpeechSynthesisUtterance) {
              window.SpeechSynthesisUtterance = Utterance;
            }
            if (!window.speechSynthesis) {
              window.speechSynthesis = synth;
            }
          } catch (e) {
            try {
              Object.defineProperty(window, 'speechSynthesis', {
                value: synth, writable: true, configurable: true
              });
              Object.defineProperty(window, 'SpeechSynthesisUtterance', {
                value: Utterance, writable: true, configurable: true
              });
            } catch (e2) {}
          }
        })();
    """.trimIndent()

    fun inject(html: String): String = HtmlInject.script(html, MARKER, script())
}
