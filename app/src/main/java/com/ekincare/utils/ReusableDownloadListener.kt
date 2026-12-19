package com.ekincare.utils

import android.provider.MediaStore
import java.io.IOException
import android.content.*
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

class ReusableDownloadListener(
    private val context: Context,
    private val webView: WebView,
    private val client: ReusableWebViewClient
) : DownloadListener {
    private companion object { val worker = java.util.concurrent.Executors.newSingleThreadExecutor() }

    override fun onDownloadStart(url: String, userAgent: String, contentDisposition: String?,
                                 mimeType: String?, contentLength: Long) {
        if (!TrustedPwa.accepts(webView.url)) return
        if (url.startsWith("blob:")) {
            if (TrustedPwa.accepts(url.removePrefix("blob:"))) {
                webView.loadUrl(JavaScriptInterfaceee.getBase64StringFromBlobUrl(url, mimeType ?: "application/octet-stream"))
            }
            return
        }
        worker.execute {
            val saved = runCatching {
                client.download(url).use { response ->
                    if (response.code() != 200) throw IOException("Download refused")
                    val body = response.body() ?: throw IOException("Empty download")
                    val type = body.contentType()?.toString()?.substringBefore(';') ?: mimeType ?: "application/octet-stream"
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, URLUtil.guessFileName(url, contentDisposition, type))
                        put(MediaStore.Downloads.MIME_TYPE, type)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IOException("Unable to create download")
                    try {
                        val output = resolver.openOutputStream(uri) ?: throw IOException("No output stream")
                        output.use { body.byteStream().copyTo(it) }
                        values.clear()
                        values.put(MediaStore.Downloads.IS_PENDING, 0)
                        if (resolver.update(uri, values, null, null) != 1) throw IOException("Publish failed")
                        uri to type
                    } catch (e: Exception) {
                        resolver.delete(uri, null, null)
                        throw e
                    }
                }
            }.getOrNull()
            webView.post {
                if (saved == null) {
                    Toast.makeText(context, "Download blocked or unavailable", Toast.LENGTH_SHORT).show()
                } else {
                    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(saved.first, saved.second)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    try {
                        context.startActivity(intent)
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "Saved to Downloads", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
}

fun openDownloadedFile(context: Context, downloadedFile: File, mimeType: String) {
    if (downloadedFile.exists()) {
        val uri = FileProvider.getUriForFile(
            context,
            context.applicationContext.packageName + ".fileprovider",
            downloadedFile,
        )
        val intent = Intent(Intent.ACTION_VIEW)
        intent.setDataAndType(uri, mimeType)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // Handle the case where a suitable PDF viewer app is not installed
        }
    } else {
        // Handle the case where the file does not exist
    }
}
