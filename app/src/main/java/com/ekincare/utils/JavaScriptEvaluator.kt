package com.ekincare.utils

import android.os.Handler
import android.webkit.WebView
class JavaScriptEvaluator {
    companion object {
        fun evaluateJavascript(webView: WebView, javascriptCode: String, callback: ((String?) -> Unit)? = null) {
            val mainHandler = Handler(webView.context.mainLooper)
            mainHandler.post {
                try {
                    if (!TrustedPwa.accepts(webView.url)) {
                        callback?.invoke(null)
                        return@post
                    }
                    // Check the executing document too, in case navigation raced the callback.
                    val guarded = "if (window.location.origin === '${TrustedPwa.origin}') {\n$javascriptCode\n}"
                    webView.evaluateJavascript(guarded) { value ->
                        // Handle the result returned by JavaScript
                        callback?.invoke(value)
                    }
                } catch (e: Exception) {
                    // Handle the evaluation exception
                    callback?.invoke(null)
                }
            }
        }
    }
}
