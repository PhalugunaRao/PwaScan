package com.ekincare.sec

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * WebView (Chromium) does its own TLS and does not enforce our pins, and onReceivedSslError
 * never fires when a MitM CA sits in the system store (rooted device). So before WebView may
 * talk to an ekincare host, we open our own TLS connection to it and check the pins ourselves.
 * Own SPKI compare (not OkHttp CertificatePinner) so universal unpinning hooks don't apply.
 */
internal object PinGuard {

    // SPKI SHA-256. ACM certs chain to Amazon roots; pin CA keys, not leaf (leaf rotates yearly).
    val PINS = setOf(
        "G9LNNAql897egYsabashkzUCTEJkWBzgoEtk8X/678c=", // Amazon RSA 2048 M04 (current intermediate, verified 2026-12-17)
        "++MBgDH5WGvL9Bcn5Be30cRcL0f5O+NyoXuWtQdX1aI=", // Amazon Root CA 1 (verified 2026-12-17)
        "f0KW/FtqTjs108NpYj42SrGvOB2PpxIVM8nWxjPqJGE=", // Amazon Root CA 2 (backup)
        "NqvDJlas/GRcYbcWE8S/IceH9cq77kg0jVhZeAPXq8k=", // Amazon Root CA 3 (backup)
        "9+ze1cZgR9KO1kZrVDxA4HQ6voHRCSVNz4RdTCx4U8U=", // Amazon Root CA 4 (backup)
    )

    private const val TTL_MS = 5 * 60 * 1000L
    private val verifiedAt = ConcurrentHashMap<String, Long>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    fun isPinnedHost(host: String?): Boolean =
        host != null && (host == "ekincare.com" || host.endsWith(".ekincare.com"))

    /** false = MitM detected, block. Blocking network call: call off the main thread. */
    @Synchronized
    fun isTrusted(host: String): Boolean {
        val now = System.currentTimeMillis()
        if (now - (verifiedAt[host] ?: 0L) < TTL_MS) return true
        return try {
            val resp = client.newCall(Request.Builder().url("https://$host/").head().build()).execute()
            val chain = resp.handshake()?.peerCertificates().orEmpty().filterIsInstance<X509Certificate>()
            resp.close()
            chainPinned(chain).also { if (it) verifiedAt[host] = now }
        } catch (e: SSLException) {
            false // TLS failure on our own connection = treat as MitM (fail closed)
        } catch (e: Exception) {
            // ponytail: offline/timeout fails open so WebView shows its normal offline error.
            // Ceiling: a MitM that drops only this probe (TLS fingerprinting) skips the check; EnvGuard Frida/root checks cover that.
            true
        }
    }

    // Walk the served chain from the leaf; every hop must be signed by the next until a pinned key.
    // Stops a proxy that just appends the real Amazon cert to its own forged chain.
    private fun chainPinned(chain: List<X509Certificate>): Boolean {
        for (i in chain.indices) {
            if (spki(chain[i]) in PINS) return true
            val issuer = chain.getOrNull(i + 1) ?: return false
            if (runCatching { chain[i].verify(issuer.publicKey) }.isFailure) return false
        }
        return false
    }

    private fun spki(cert: X509Certificate): String =
        Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded), Base64.NO_WRAP)
}
