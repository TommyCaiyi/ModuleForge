package com.moduleforge.app.web

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import java.util.Collections

/**
 * WebView 的所有调用都必须落在创建它的主线程上，
 * 否则会抛 `A WebView method was called on thread ...`。
 *
 * 流式回调来自 IO 协程，这里统一切回主线程；页面已销毁时直接丢弃，避免 BadToken 与崩溃。
 */
object WebViewThread {

    private val destroyed: MutableSet<WebView> =
        Collections.synchronizedSet(Collections.newSetFromMap(java.util.WeakHashMap()))

    fun run(webView: WebView, block: (WebView) -> Unit) {
        val action = Runnable {
            if (destroyed.contains(webView)) return@Runnable
            block(webView)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            Handler(Looper.getMainLooper()).post(action)
        }
    }

    fun evaluate(webView: WebView, script: String, onResult: (String) -> Unit = {}) {
        run(webView) { view ->
            view.evaluateJavascript(script) { value -> onResult(value ?: "null") }
        }
    }

    fun markDestroyed(webView: WebView) {
        destroyed.add(webView)
    }

    fun isDestroyed(webView: WebView): Boolean = destroyed.contains(webView)
}
