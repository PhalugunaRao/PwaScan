package com.ekincare.utils

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.ekincare.BuildConfig
import com.ekincare.PwaWebViewActivity
import okhttp3.Cache
import okhttp3.CertificatePinner
import com.ekincare.sec.PinGuard
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.regex.Pattern


import androidx.core.net.toUri


class ReusableWebViewClient(private val context: Context) : WebViewClient() {

    private val okHttpClient: OkHttpClient

    init {
        val pins = PinGuard.PINS.map { "sha256/$it" }.toTypedArray()
        val certificatePinner = CertificatePinner.Builder()
            .add("ekincare.com", *pins)
            .add("*.ekincare.com", *pins)
            .build()

        val cacheSize = 10L * 1024 * 1024
        val cacheDirectory = File(context.cacheDir, "webview_cache")
        val cache = Cache(cacheDirectory, cacheSize)

        okHttpClient = OkHttpClient.Builder()
            .cache(cache)
            .apply { if (BuildConfig.SSL_PINNING) certificatePinner(certificatePinner) } // off only in -PsslOff VAPT builds
            .build()
    }

//    override fun shouldInterceptRequest(
//        view: WebView?,
//        request: WebResourceRequest?,
//    ): WebResourceResponse? {
//        val url = request?.url.toString()
//        if (isImageResource(request) || isJsResource(request) || isCssResource(request) || isSvgResource(request)) {
//            // Check if the resource is available in the cache directory
//            val cachedResponse = loadFromCacheOrResource(url)
//            // val cachedResponse = loadFromCache(url)
//            if (cachedResponse != null) {
//                return cachedResponse
//            } else {
//                // Cache the resource if it's not already cached
//                if (url.contains(initialLoadUrl())) {
//                    cacheResource(url)
//                }
//            }
//        }
//        return super.shouldInterceptRequest(view, request)
//    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? {

        val url = request?.url.toString()

        // SSL pinning for WebView traffic: WebView ignores our pins, so verify the host's
        // certificate ourselves before letting any request to it through (runs on WebView IO thread).
        val host = request?.url?.host
        if (BuildConfig.SSL_PINNING && PinGuard.isPinnedHost(host) && !PinGuard.isTrusted(host!!)) {
            return blockedResponse()
        }

        // Only intercept assets (JS, CSS, IMG, SVG, PWA resources)
        if (isImageResource(request) || isJsResource(request) ||
            isCssResource(request) || isSvgResource(request)) {

            // 1️⃣ Try to load from cache
            val cachedResponse = loadFromCacheOrResource(url)
            if (cachedResponse != null) {
                return cachedResponse
            }

            // 2️⃣ If not cached → Download using OkHttp + SSL Pinning
            if (url.contains(initialLoadUrl())) {
                val response = fetchWithOkHttpPinned(url)
                if (response != null) {
                    //saveToCache(url, response.data)   // Store downloaded file
                    return response
                }
            }
        }

        return super.shouldInterceptRequest(view, request)
    }




    private fun fetchWithOkHttpPinned(url: String): WebResourceResponse? {
        return try {
            val request = Request.Builder()
                .url(url)
                .build()

            // 🔐 SSL Pinning happens here automatically
            val response = okHttpClient.newCall(request).execute()

            if (!response.isSuccessful) return null

            val mime = getMimeType(url)
            val inputStream = response.body()?.byteStream()

            WebResourceResponse(
                mime,
                "UTF-8",
                inputStream
            )

        } catch (e: Exception) {
            null
        }
    }



    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?
    ): Boolean {
        val url = request?.url.toString()
        println("====url===$url")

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

    private fun saveToCache(url: String, inputStream: InputStream) {
        try {
            val cacheDirectory = File(context.cacheDir, "webview_cache")
            if (!cacheDirectory.exists()) {
                cacheDirectory.mkdirs()
            }

            val file = File(cacheDirectory, getCacheFilename(url))
            if (!file.exists()) {

                val outputStream = FileOutputStream(file)

                inputStream.copyTo(outputStream)

                inputStream.close()
                outputStream.close()

                // If HTML → recursively download linked resources
                if (isHtmlResource(url)) {
                    val htmlContent = loadContentFromFile(file)
                    val additionalUrls = extractAdditionalUrls(htmlContent)

                    for (additionalUrl in additionalUrls) {
                        cacheResource(additionalUrl)
                    }
                }
            }

        } catch (e: Exception) {
            e.printStackTrace()
        }
    }


    private fun cacheResource(url: String) {
        try {
            val cacheDirectory = File(context.cacheDir, "webview_cache")
            if (!cacheDirectory.exists()) {
                cacheDirectory.mkdirs()
            }

            val file = File(cacheDirectory, getCacheFilename(url))
            if (!file.exists()) {
                val httpRequest = Request.Builder()
                    .url(url)
                    .build()

                val httpResponse = okHttpClient.newCall(httpRequest).execute()
                val responseBody = httpResponse.body()

                if (responseBody != null) {
                    val inputStream = responseBody.byteStream()
                    val outputStream = FileOutputStream(file)

                    inputStream.copyTo(outputStream)

                    inputStream.close()
                    outputStream.close()

                    // Parse the downloaded resource to find additional resources
                    if (isHtmlResource(url)) {
                        val htmlContent = loadContentFromFile(file)
                        val additionalUrls = extractAdditionalUrls(htmlContent)

                        for (additionalUrl in additionalUrls) {
                            cacheResource(additionalUrl)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun loadContentFromFile(file: File): String {
        return file.readText()
    }
    private fun extractAdditionalUrls(htmlContent: String): List<String> {
        val urls = mutableListOf<String>()
        val pattern = Pattern.compile("src\\s*=\\s*['\"]([^'\"]+)['\"]")
        val matcher = pattern.matcher(htmlContent)

        while (matcher.find()) {
            val url = matcher.group(1)
            urls.add(url)
        }

        return urls
    }

    private fun isHtmlResource(request: String?): Boolean {
        val url = request
        val mimeType = url?.let { getMimeType(it) }
        return mimeType?.startsWith("text/html") == true
    }
    private fun getCacheFilename(url: String): String {
        val maxLength = 100 // Adjust the maximum length as needed
        val truncatedFilename = url.replace("[^a-zA-Z0-9.-]".toRegex(), "_")

        return if (truncatedFilename.length <= maxLength) {
            truncatedFilename
        } else {
            truncatedFilename.substring(0, maxLength)
        }
    }

    private fun loadFromCacheOrResource(url: String): WebResourceResponse? {
        try {
            val fileName = getResourceName(url)
            val fileType = getFileType(fileName)
            val assets = context.assets
            if (fileType.isNotEmpty()) {
                val inputStream = openAssetStream(assets, fileType, fileName)
                if (inputStream != null) {
                    val mimeType = getMimeType(url)
                    val responseHeaders = mutableMapOf<String, String>()
                    responseHeaders["Access-Control-Allow-Origin"] = initialLoadUrl()

                    return WebResourceResponse(mimeType, "UTF-8", 200, "OK", responseHeaders, inputStream)
                }
            } else {
                // File not found in the assets folder, continue with cache handling
                val cacheDirectory = File(context.cacheDir, "webview_cache")
                val cachedFilename = getCacheFilename(url)
                val cachedFile = File(cacheDirectory, cachedFilename)
                if (cachedFile.exists()) {
                    val mimeType = getMimeType(url)
                    val inputStream = FileInputStream(cachedFile)

                    val responseHeaders = mutableMapOf<String, String>()
                    responseHeaders["Access-Control-Allow-Origin"] = "*"

                    return WebResourceResponse(mimeType, "UTF-8", 200, "OK", responseHeaders, inputStream)
                } else {
                    // Download the file and save it to the cache
                    val fileData = downloadImage(url)

                    if (fileData != null) {
                        val mimeType = getMimeType(url)
                        val outputStream = FileOutputStream(cachedFile)
                        outputStream.write(fileData)
                        outputStream.close()

                        val inputStream = FileInputStream(cachedFile)

                        val responseHeaders = mutableMapOf<String, String>()
                        responseHeaders["Access-Control-Allow-Origin"] = "*"

                        return WebResourceResponse(mimeType, "UTF-8", 200, "OK", responseHeaders, inputStream)
                    }
                }
            }
        } catch (e: IOException) {
            e.printStackTrace()
        }

        return null
    }

    private fun downloadImage(url: String): ByteArray? {
        try {
            val updatedUrl = url.replace("http://", "https://")
            val connection = URL(updatedUrl).openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.connect()

            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                val inputStream = connection.inputStream
                val outputStream = ByteArrayOutputStream()

                val buffer = ByteArray(4096)
                var bytesRead: Int

                while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                    outputStream.write(buffer, 0, bytesRead)
                }

                outputStream.close()
                inputStream.close()

                return outputStream.toByteArray()
            }
        } catch (e: IOException) {
            e.printStackTrace()
        }

        return null
    }

    private fun openAssetStream(
        assetManager: AssetManager,
        fileType: String,
        assetPath: String,
    ): InputStream? {
        val folder = when (fileType) {
            "css" -> "css"
            "js" -> "js"
            "media" -> "media"
            else -> ""
        }

        if (folder.isNotEmpty()) {
            val filePath = "$folder/$assetPath"
            return try {
                assetManager.open(filePath)
            } catch (e: IOException) {
                null
            }
        }

        return null
    }

    private fun getResourceName(url: String): String {
        // Extract the file name from the URL
        val fileName = url.substringAfterLast("/")

        // Remove the file extension
        return fileName
        // fileName.substringBeforeLast(".")
    }

    private fun getAssetPath(url: String): String {
        // Remove any query parameters or fragments from the URL
        val cleanUrl = url.split("?")[0].split("#")[0]

        // Remove the "file:///android_asset/" prefix from the URL
        return cleanUrl.removePrefix("file:///android_asset/")
    }

    private fun getFileType(fileName: String): String {
        val extension = fileName.substringAfterLast('.', "")
        return when (extension) {
            "css" -> "css"
            "js" -> "js"
            "png", "jpg", "jpeg", "gif", "svg", "webp" -> "media"
            "woff2" -> "fonts"
            else -> ""
        }
    }

    private fun isSvgResource(request: WebResourceRequest?): Boolean {
        val url = request?.url?.toString()
        val mimeType = url?.let { getMimeType(it) }
        return mimeType?.startsWith("image/svg+xml") == true
    }
    private fun isJsResource(request: WebResourceRequest?): Boolean {
        val url = request?.url?.toString()
        val mimeType = url?.let { getMimeType(it) }
        return mimeType?.startsWith("text/javascript") == true
    }

    private fun isCssResource(request: WebResourceRequest?): Boolean {
        val url = request?.url?.toString()
        val mimeType = url?.let { getMimeType(it) }
        return mimeType?.startsWith("text/css") == true
    }

    private fun isImageResource(request: WebResourceRequest?): Boolean {
        val url = request?.url?.toString()
        val mimeType = url?.let { getMimeType(it) }
        return mimeType?.startsWith("image/") == true
    }

    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
        when {
            url.startsWith("tel:") -> handlePhoneNumber(url, view.context)
            url.startsWith("mailto:") -> handleEmail(url, view.context)
            url.startsWith("sms:") -> handleSms(url, view.context)
            else -> loadUrl(view, url)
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
        view.evaluateJavascript(getLocalStorageDeviceId(view.context,PreferenceHelper(view.context).preF_BIOMETRIC_FLAG),null)
    }

    override fun onPageFinished(view: WebView, url: String) {
        view.evaluateJavascript(getLocalStorageDeviceId(view.context,PreferenceHelper(view.context).preF_BIOMETRIC_FLAG), null)
    }

//    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
//        super.onReceivedSslError(view, handler, error)
//        println("====onReceivedSslError===$error")
//        handler?.cancel()
//    }

//    override fun onReceivedSslError(
//        view: WebView?,
//        handler: SslErrorHandler?,
//        error: SslError?
//    ) {
//        val cert = error?.certificate?.x509Certificate
//        val spkiHash = cert?.let { getPublicKeyPin(it) }
//
//         val validPins = setOf(
//             "zt44dToWRhjdjrI6hRzna0CQGw54BQkY2oPpwMMdP9U=",
//             "kTYR5SBk7bgJj4IIfSrj03izBWQ1PXurvi4t4H40Dis=",
//             "bdvIcUNXcWS9IR3WfQiTPRju2an8HRyoQYpU41yj6q4="
//        )
//
//
//        if (spkiHash != null && validPins.contains(spkiHash)) {
//            handler?.proceed() // certificate is trusted
//        } else {
//            handler?.cancel()  // reject connection (MITM or rotated cert)
//        }
//    }

    // Never proceed on an invalid certificate: a cert error is either an attack or a server misconfig.
    override fun onReceivedSslError(
        view: WebView?,
        handler: SslErrorHandler?,
        error: SslError?
    ) {
        handler?.cancel()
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
        if (context is PwaWebViewActivity) {
            context.handleError()
        }
    }
}
