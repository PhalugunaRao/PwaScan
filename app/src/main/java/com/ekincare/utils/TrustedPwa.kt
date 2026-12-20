package com.ekincare.utils

import com.ekincare.sec.EnvGuard
import android.webkit.WebView
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.net.URI

internal object TrustedPwa {
    private val downloads = java.util.concurrent.Executors.newSingleThreadExecutor()
    // "" when libkc withheld the start URL: then nothing is trusted and no bridge is installed.
    val origin = runCatching { URI(initialLoadUrl()).host }.getOrNull()?.let { "https://$it" } ?: ""

    fun accepts(url: String?): Boolean {
        if (url == null || origin.isEmpty()) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return uri.scheme.equals("https", true) &&
            (uri.rawAuthority.equals(origin.removePrefix("https://"), true) ||
                uri.rawAuthority.equals(origin.removePrefix("https://") + ":443", true))
    }

    fun install(view: WebView, bridge: JavaScriptInterfaceee): Boolean {
        if (origin.isEmpty()) return false
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return false
        // addJavascriptInterface exposes native methods to every iframe, including third parties.
        fun listen(name: String, receive: (String) -> Unit) {
            WebViewCompat.addWebMessageListener(view, name, setOf(origin)) { _, message, source, main, _ ->
                if (main && accepts(source.toString()) && message.type == WebMessageCompat.TYPE_STRING) {
                    if (EnvGuard.allowProtectedAccess(view.context)) message.data?.let(receive)
                }
            }
        }
        listen(PwaKeys.JS_INTERFACE, bridge::postMessage)
        listen("ekincareBlobDownload") { data ->
            if (data.startsWith("data:") && data.contains(";base64,")) {
                downloads.execute {
                    runCatching { bridge.getBase64FromBlobData(data) }.onFailure {
                        view.post { android.widget.Toast.makeText(view.context, "Download failed", android.widget.Toast.LENGTH_SHORT).show() }
                    }
                }
            }
        }
        return true
    }
}
