package com.moduleforge.app.web

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.Locale

/**
 * 宿主侧系统 TTS，承接 [TtsBridge] 注入的 Web Speech API 调用。
 *
 * WebView 的 JS 接口运行在后台线程，而 TextToSpeech 的创建/朗读/关闭都串行放到主线程，
 * 避免引擎尚未初始化就被调用。合成结束、失败都会回调页面里的 __mfTtsEvent。
 */
class TtsHost(
    context: Context,
    private val evaluate: (String) -> Unit,
) {

    private data class Request(
        val id: String,
        val text: String,
        val lang: String,
        val rate: Float,
        val pitch: Float,
    )

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pending = ArrayDeque<Request>()
    private var engine: TextToSpeech? = null
    private var ready = false
    private var failed = false

    init {
        mainHandler.post { createEngine() }
    }

    private fun createEngine() {
        if (engine != null) return
        val created = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                drainPending()
            } else {
                failed = true
                failAll("tts-init-failed")
            }
        }
        engine = created
        created.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = fire(utteranceId, "start", "")

            override fun onDone(utteranceId: String?) = fire(utteranceId, "end", "")

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = fire(utteranceId, "error", "synthesis-failed")

            override fun onError(utteranceId: String?, errorCode: Int) {
                fire(utteranceId, "error", "synthesis-failed")
            }
        })
    }

    @JavascriptInterface
    fun speak(id: String, text: String, lang: String, rate: Float, pitch: Float) {
        if (id.isBlank() || text.isBlank()) return
        mainHandler.post {
            val request = Request(id, text, lang.ifBlank { "zh-CN" }, rate, pitch)
            if (failed) {
                fire(request.id, "error", "tts-init-failed")
            } else if (!ready) {
                if (pending.size >= MAX_PENDING) pending.removeFirst()
                pending.addLast(request)
                createEngine()
            } else {
                speakNow(request)
            }
        }
    }

    @JavascriptInterface
    fun cancel() {
        mainHandler.post {
            pending.clear()
            runCatching { engine?.stop() }
        }
    }

    @JavascriptInterface
    fun isSpeaking(): Boolean = runCatching { engine?.isSpeaking == true }.getOrDefault(false)

    /** 页面/运行页销毁时调用：停止朗读并释放系统引擎。 */
    fun shutdown() {
        mainHandler.post {
            pending.clear()
            runCatching { engine?.stop() }
            runCatching { engine?.shutdown() }
            engine = null
            ready = false
            failed = true
        }
    }

    private fun drainPending() {
        while (ready && pending.isNotEmpty()) {
            speakNow(pending.removeFirst())
        }
    }

    private fun speakNow(request: Request) {
        val tts = engine ?: run {
            fire(request.id, "error", "tts-init-failed")
            return
        }
        val locale = runCatching { Locale.forLanguageTag(request.lang) }.getOrDefault(Locale.SIMPLIFIED_CHINESE)
        val languageResult = tts.setLanguage(locale)
        if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
            languageResult == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            fire(request.id, "error", "language-not-supported")
            return
        }
        tts.setSpeechRate(request.rate.coerceIn(MIN_RATE, MAX_RATE))
        tts.setPitch(request.pitch.coerceIn(MIN_PITCH, MAX_PITCH))
        val maxLength = runCatching { TextToSpeech.getMaxSpeechInputLength() }
            .getOrDefault(DEFAULT_MAX_LENGTH)
        val text = if (request.text.length > maxLength) {
            request.text.substring(0, maxLength)
        } else {
            request.text
        }
        val result = runCatching {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), request.id)
        }.getOrDefault(TextToSpeech.ERROR)
        if (result != TextToSpeech.SUCCESS) {
            fire(request.id, "error", "synthesis-failed")
        }
    }

    private fun failAll(error: String) {
        while (pending.isNotEmpty()) {
            fire(pending.removeFirst().id, "error", error)
        }
    }

    private fun fire(id: String?, event: String, error: String) {
        if (id.isNullOrBlank()) return
        val script = "window.$EVENT_FN&&window.$EVENT_FN(" +
            "${JSONObject.quote(id)},${JSONObject.quote(event)},${JSONObject.quote(error)})"
        evaluate(script)
    }

    private companion object {
        const val EVENT_FN = TtsBridge.EVENT_FN
        const val MAX_PENDING = 8
        const val MIN_RATE = 0.5f
        const val MAX_RATE = 2.0f
        const val MIN_PITCH = 0.5f
        const val MAX_PITCH = 2.0f
        const val DEFAULT_MAX_LENGTH = 4000
    }
}
