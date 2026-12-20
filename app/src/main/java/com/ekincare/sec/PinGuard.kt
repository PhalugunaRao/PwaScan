package com.ekincare.sec

import com.ekincare.BuildConfig
import java.security.cert.CertificateException
import javax.net.ssl.SSLPeerUnverifiedException
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import okhttp3.ConnectionPool
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Shared policy for protected OkHttp requests and WebView certificate errors. */
internal object PinGuard {

    // Pins are code, not a Set/Map/pinner list: a runtime edit of collection data (the VAPT script
    // added its proxy key to the sets and emptied OkHttp's pinner) cannot extend them.
    // SHA-256 SPKI per host: server key, issuing Amazon intermediate, then Amazon Root CA 1-4 as the
    // renewal backup (ACM may reissue from any Amazon intermediate). Hosts without a dedicated key
    // (static., apex, other subdomains) accept the Amazon intermediates.
    // Mirrored in res/xml/network_security_config.xml: update both together.
    internal fun pinned(host: String, spki: String): Boolean = when (host.trimEnd('.').lowercase()) {
        "app.ekincare.com" -> spki == "RbdmtARUNH30f4Bo9yTixagkd1UnThIduTW145N1VUE=" || spki == M04
        "www.ekincare.com" -> spki == "axypqta09WHsZkkRi++3RAFpFbKY6l/GRRpY5nb2Jjk=" || spki == M01
        "ironman.ekincare.com" -> spki == "j8PhExxKWcT+3t+NhAvEl9M+wzcvPD5iMOX61dZuKjI=" || spki == S21
        "staging.ekincare.com" -> spki == "+loLhH1R9MZLRGEi1LGctc72QflvjuWZm9edIPPWloI=" || spki == M04
        "app-test.ekincare.com" -> spki == "DbVD8yLuKL8BwQQ8+YQ//UX2phOmSTv1q3t91C1hSww=" || spki == M04
        else -> spki == M01 || spki == S21 || spki == M04
    } || spki == "++MBgDH5WGvL9Bcn5Be30cRcL0f5O+NyoXuWtQdX1aI=" || // Amazon Root CA 1 (verified 2026-12-19)
        spki == "f0KW/FtqTjs108NpYj42SrGvOB2PpxIVM8nWxjPqJGE=" || // Amazon Root CA 2
        spki == "NqvDJlas/GRcYbcWE8S/IceH9cq77kg0jVhZeAPXq8k=" || // Amazon Root CA 3
        spki == "9+ze1cZgR9KO1kZrVDxA4HQ6voHRCSVNz4RdTCx4U8U="    // Amazon Root CA 4

    private const val M01 = "DxH4tt40L+eduF6szpY6TONlxhZhBd+pJ9wbHlQ2fuw=" // Amazon M01
    private const val S21 = "2PapRBB8oK8vWUGt2F5OvDkYXOCXOU4aHTiHNiWJbcs=" // Amazon S21
    private const val M04 = "G9LNNAql897egYsabashkzUCTEJkWBzgoEtk8X/678c=" // Amazon RSA 2048 M04 (verified 2026-12-17)

    internal fun clientBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .apply {
            // Every request on every connection passes chainPinned (the code pins above), which
            // is stricter than OkHttp's CertificatePinner, so no pinner list exists to empty.
            if (BuildConfig.SSL_PINNING) {
                addInterceptor(enforceCertificateFailure)
                // Also cover nested subdomains and canonical names with a trailing dot.
                addNetworkInterceptor { chain ->
                    val request = chain.request()
                    val host = request.url().host()
                    val peers = chain.connection()?.handshake()?.peerCertificates().orEmpty()
                    if (!isPinnedHost(host) || !chainPinned(host, peers.filterIsInstance<X509Certificate>())) {
                        throw SSLPeerUnverifiedException("Untrusted eKincare connection")
                    }
                    chain.proceed(request)
                }
            }
        }

    fun validTarget(url: String, expectedHost: String): Boolean {
        val parsed = okhttp3.HttpUrl.parse(url) ?: return false
        return parsed.isHttps && parsed.host().equals(expectedHost, true) &&
            isPinnedHost(parsed.host()) && parsed.username().isEmpty() && parsed.password().isEmpty()
    }

    fun isCertificateFailure(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.take(12).any {
            it is SSLPeerUnverifiedException || it is CertificateException
        }

    fun rejectCertificate(host: String?) {
        if (!BuildConfig.DEBUG && BuildConfig.SSL_PINNING && isPinnedHost(host)) {
            EnvGuard.closeProcess()
        }
    }

    // Application interceptors see handshake errors even when the network interceptor
    // never ran. Ordinary outages are still propagated to the caller for blocking.
    val enforceCertificateFailure = Interceptor { chain ->
        val request = chain.request()
        try {
            chain.proceed(request)
        } catch (e: java.io.IOException) {
            if (isCertificateFailure(e)) rejectCertificate(request.url().host())
            throw e
        }
    }

    private val client = clientBuilder()
        // A probe must perform a new handshake after a network change.
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    fun isPinnedHost(host: String?): Boolean =
        host?.trimEnd('.')?.lowercase()?.let { it == "ekincare.com" || it.endsWith(".ekincare.com") } == true

    /** false = MitM detected or pins could not be verified, block. Blocking network call: call off the main thread. */
    fun isTrusted(host: String, port: Int): Boolean {
        repeat(2) { // one retry for a transient network blip
            try {
                val resp = client.newCall(Request.Builder().url("https://$host:$port/").head().build()).execute()
                val chain = resp.handshake()?.peerCertificates().orEmpty().filterIsInstance<X509Certificate>()
                resp.close()
                if (chainPinned(host, chain)) return true
                rejectCertificate(host)
                return false
            } catch (e: SSLException) {
                return false // Other TLS failures still block the request.
            } catch (e: Exception) {
                // timeout / reset / DNS: retry, then fail closed below
            }
        }
        return false
    }

    // Walk the served chain from the leaf; every hop must be signed by the next until a pinned key.
    // Stops a proxy that just appends the real Amazon cert to its own forged chain.
    // Servers do not send the root, so a chain that ends unpinned is accepted only if its last cert
    // is signed by a pinned root from the system store (an attacker CA's key never matches a pin).
    fun chainPinned(host: String, chain: List<X509Certificate>): Boolean {
        if (!isPinnedHost(host)) return false
        for (i in chain.indices) {
            if (pinned(host, spki(chain[i]))) return true
            val issuer = chain.getOrNull(i + 1) ?: return signedByPinnedRoot(chain[i], host)
            if (runCatching { chain[i].verify(issuer.publicKey) }.isFailure) return false
        }
        return false
    }

    private fun signedByPinnedRoot(cert: X509Certificate, host: String): Boolean =
        systemRoots.any { pinned(host, spki(it)) && runCatching { cert.verify(it.publicKey) }.isSuccess }

    private val systemRoots: List<X509Certificate> by lazy {
        runCatching {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            tmf.trustManagers.filterIsInstance<X509TrustManager>().flatMap { it.acceptedIssuers.toList() }
        }.getOrDefault(emptyList())
    }

    private fun spki(cert: X509Certificate): String =
        java.util.Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded))
}
