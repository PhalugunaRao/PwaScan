package com.ekincare.utils

import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.ekincare.BuildConfig
import com.ekincare.PwaWebViewActivity
import com.ekincare.sec.EnvGuard
import com.ekincare.sec.PinGuard
import okhttp3.Request
import java.io.IOException

class ReusableWebViewClient(private val context: PwaWebViewActivity) : WebViewClient() {

    private val okHttpClient = PinGuard.clientBuilder()
        .addNetworkInterceptor { chain ->
            if (!context.canAccessPwa() || !EnvGuard.allowProtectedAccess(context)) throw IOException("Device security check failed")
            chain.proceed(chain.request())
        }
        .build()

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? {
        request ?: return null
        val url = request.url.toString()
        val host = request.url.host
        val ours = PinGuard.isPinnedHost(host)

        // Frida/hook check on every request to our servers (as iOS does per pinned connection).
        // Wipes app data and kills the process inside native on detection; throttled to once a second.
        if (ours) {
            if (!context.canAccessPwa() || !EnvGuard.allowProtectedAccess(context)) return blockedResponse()
            if (BuildConfig.SSL_PINNING && !request.url.scheme.equals("https", true)) return blockedResponse()
        }

        if (!ours || !BuildConfig.SSL_PINNING) return super.shouldInterceptRequest(view, request)
        if (!PinGuard.validTarget(url, host!!)) return blockedResponse()
        return when (request.method) {
            "GET", "HEAD", "OPTIONS" -> fetchPinned(request)
            // Chromium owns the body. Never reconstruct a form/upload as an empty request.
            "POST", "PUT", "PATCH", "DELETE" -> {
                if (PinGuard.isTrusted(host, request.url.port.takeUnless { it == -1 } ?: 443)) {
                    super.shouldInterceptRequest(view, request)
                } else blockedResponse()
            }
            else -> blockedResponse()
        }
    }

    internal fun download(url: String): okhttp3.Response {
        val builder = Request.Builder().url(url)
        val target = builder.build().url()
        if (!context.canAccessPwa() || !target.isHttps || !PinGuard.validTarget(url, target.host()) ||
            !EnvGuard.allowProtectedAccess(context)) throw IOException("Download denied")
        CookieManager.getInstance().getCookie(url)?.let { builder.header("Cookie", it) }
        return okHttpClient.newCall(builder.build()).execute()
    }

    // A null result hands the request back to Chromium. Never return null for a pinned fetch.
    private fun fetchPinned(request: WebResourceRequest): WebResourceResponse {
        val url = request.url.toString()
        val cookies = CookieManager.getInstance()
        return try {
            val builder = Request.Builder().url(url).method(request.method, null)
            request.requestHeaders.forEach { (k, v) ->
                // Let OkHttp negotiate gzip itself so it hands back plain bytes; drop Range so we never return a partial body.
                if (k.lowercase() !in setOf("accept-encoding", "range", "host", "cookie", "content-length", "transfer-encoding")) builder.header(k, v)
            }
            if (request.method != "OPTIONS") {
                cookies.getCookie(url)?.let { builder.header("Cookie", it) }
            }

            val response = okHttpClient.newCall(builder.build()).execute()
            val code = response.code()
            val body = response.body()
            if (code in 300..399 || body == null) {
                response.close()
                return blockedResponse()
            }
            if (request.method != "OPTIONS") {
                response.headers("Set-Cookie").forEach { cookies.setCookie(url, it) }
            }
            val type = body.contentType()
            val headers = response.headers().toMultimap()
                .filterKeys { !it.equals("Content-Encoding", true) && !it.equals("Content-Length", true) && !it.equals("Set-Cookie", true) }
                .mapValues { it.value.joinToString(", ") }

            WebResourceResponse(
                type?.let { "${it.type()}/${it.subtype()}" } ?: getMimeType(url),
                type?.charset()?.name() ?: "UTF-8",
                code,
                response.message().ifBlank { "OK" }, // HTTP/2 has no reason phrase; WebView rejects an empty one
                headers,
                body.byteStream(),
            )
        } catch (_: Exception) {
            blockedResponse()
        }
    }

    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?
    ): Boolean {
        val url = request?.url.toString()


        // Block if not HTTPS
        if (!url.startsWith("https://")) return true

        // Parse host
        val host = request?.url?.host ?: return true

        // Allow ekincare.com and subdomains only
        if (host == "ekincare.com" || host.endsWith(".ekincare.com")) {
            return false // allow
        }

        // Block everything else
        Toast.makeText(view?.context, "Blocked: Only ekincare.com allowed", Toast.LENGTH_SHORT).show()
        return true
    }

    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
        when {
            url.startsWith("tel:") -> handlePhoneNumber(url, view.context)
            url.startsWith("mailto:") -> handleEmail(url, view.context)
            url.startsWith("sms:") -> handleSms(url, view.context)
            else -> return !PinGuard.validTarget(url, android.net.Uri.parse(url).host ?: return true)
        }
        return true
    }

    private fun getMimeType(url: String): String {
        val fileExtension = url.substringAfterLast('.', "")
        return when (fileExtension) {
            "js" -> "text/javascript"
            "css" -> "text/css"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            ".ttf" -> "application/x-font-ttf"
            ".otf" -> "application/x-font-opentype"
            ".woff2" -> "application/x-font-woff2"
            else -> "application/octet-stream"
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        if (!TrustedPwa.accepts(url)) return
        view.evaluateJavascript(getLocalStorageDeviceId(view.context,PreferenceHelper(view.context).preF_BIOMETRIC_FLAG),null)
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (!TrustedPwa.accepts(url)) return
        view.evaluateJavascript(getLocalStorageDeviceId(view.context,PreferenceHelper(view.context).preF_BIOMETRIC_FLAG), null)
    }

    // Never proceed on an invalid certificate: a cert error is either an attack or a server misconfig.
    override fun onReceivedSslError(
        view: WebView?,
        handler: SslErrorHandler?,
        error: SslError?
    ) {
        handler?.cancel()
        val url = error?.url ?: return
        PinGuard.rejectCertificate(okhttp3.HttpUrl.parse(url)?.host())
    }

    private fun blockedResponse() = WebResourceResponse(
        "text/html", "UTF-8", 403, "Forbidden", emptyMap(),
        "<html><body style='font-family:sans-serif;text-align:center;padding-top:40%'><h3>Secure connection could not be verified.</h3><p>Please disable any proxy or VPN and try again.</p></body></html>".byteInputStream()
    )

    override fun onReceivedError(
        view: WebView,
        errorCode: Int,
        description: String?,
        failingUrl: String?,
    ) {
        context.handleError()
    }
}
