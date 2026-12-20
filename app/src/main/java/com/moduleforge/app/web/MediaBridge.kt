package com.moduleforge.app.web

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.webkit.JavascriptInterface

/**
 * 模块音视频的宿主侧配合：
 *  - 页面里监听 audio/video 的播放状态，告诉宿主申请/放弃音频焦点；
 *  - 页面隐藏或退出时，宿主主动暂停所有媒体，避免退到后台还在响。
 *
 * Android WebView 自己会让 HTMLMediaElement 出声，但音频焦点与退出暂停需要宿主明确处理；
 * 这里不接管媒体解码，只做焦点和生命周期。
 */
internal object MediaBridge {

    const val MARKER = "mf-media-bridge"
    const val JS_INTERFACE = "__mfMediaRaw"

    fun script(): String = """
        (function () {
          if (window.__mfMediaReady) { return; }
          window.__mfMediaReady = true;

          function notify() {
            var raw = window.__mfMediaRaw;
            if (!raw || typeof raw.onState !== 'function') { return; }
            var media = document.querySelectorAll('audio,video');
            var playing = 0;
            for (var i = 0; i < media.length; i++) {
              var el = media[i];
              if (!el.paused && !el.ended) { playing++; }
            }
            try { raw.onState(playing); } catch (e) {}
          }
          function schedule() { setTimeout(notify, 0); }

          ['play', 'playing', 'pause', 'ended', 'emptied', 'abort', 'error']
            .forEach(function (type) {
              document.addEventListener(type, function (event) {
                var t = event.target;
                if (t && (t.tagName === 'AUDIO' || t.tagName === 'VIDEO')) { schedule(); }
              }, true);
            });

          window.__mfPauseMedia = function () {
            var media = document.querySelectorAll('audio,video');
            for (var i = 0; i < media.length; i++) {
              try { media[i].pause(); } catch (e) {}
            }
            notify();
          };
        })();
    """.trimIndent()

    fun inject(html: String): String = HtmlInject.script(html, MARKER, script())

    /** 退出/切后台时执行的暂停脚本；audio 与 video 都覆盖。 */
    fun pauseAllScript(): String =
        "(function(){var m=document.querySelectorAll('audio,video');" +
            "for(var i=0;i<m.length;i++){try{m[i].pause()}catch(e){}}})();"
}

class MediaHost(
    context: Context,
    private val evaluate: (String) -> Unit,
) {

    private val audioManager = context.applicationContext
        .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val focusRequest: AudioFocusRequest? = audioManager?.let {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS ||
                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                ) {
                    evaluate(MediaBridge.pauseAllScript())
                }
            }
            .build()
    }
    private var hasFocus = false

    /** 页面上报当前正在播放的媒体数量：>0 申请音频焦点，=0 放弃。 */
    @JavascriptInterface
    fun onState(playing: Int) {
        if (playing > 0) requestFocus() else abandonFocus()
    }

    /** 暂停页面内全部媒体并放弃焦点。 */
    fun pauseAll() {
        evaluate(MediaBridge.pauseAllScript())
        abandonFocus()
    }

    fun release() {
        pauseAll()
    }

    private fun requestFocus() {
        if (hasFocus) return
        val request = focusRequest ?: return
        val manager = audioManager ?: return
        val result = runCatching { manager.requestAudioFocus(request) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        hasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        if (!hasFocus) return
        hasFocus = false
        val request = focusRequest ?: return
        runCatching { audioManager?.abandonAudioFocusRequest(request) }
    }
}
