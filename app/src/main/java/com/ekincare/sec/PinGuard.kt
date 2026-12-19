package com.ekincare.sec

import android.util.Base64
import com.ekincare.BuildConfig
import java.security.cert.CertificateException
import javax.net.ssl.SSLPeerUnverifiedException
import okhttp3.CertificatePinner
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

    // Amazon Root CA 1-4. ACM may issue a renewed cert from any Amazon intermediate (M01-M04, S21, ...),
    // so every host also accepts a chain ending in one of these roots. Without them an ACM renewal onto
    // a new intermediate would fail the pin and close the app for every user.
    private val amazonRoots = setOf(
        "++MBgDH5WGvL9Bcn5Be30cRcL0f5O+NyoXuWtQdX1aI=", // Amazon Root CA 1 (current, verified 2026-12-19)
        "f0KW/FtqTjs108NpYj42SrGvOB2PpxIVM8nWxjPqJGE=", // Amazon Root CA 2
        "NqvDJlas/GRcYbcWE8S/IceH9cq77kg0jVhZeAPXq8k=", // Amazon Root CA 3
        "9+ze1cZgR9KO1kZrVDxA4HQ6voHRCSVNz4RdTCx4U8U=", // Amazon Root CA 4
    )

    // Fallback for static assets and eKincare hosts without a dedicated key pair.
    private val caPins = setOf(
        "DxH4tt40L+eduF6szpY6TONlxhZhBd+pJ9wbHlQ2fuw=", // Amazon M01
        "2PapRBB8oK8vWUGt2F5OvDkYXOCXOU4aHTiHNiWJbcs=", // Amazon S21
        "G9LNNAql897egYsabashkzUCTEJkWBzgoEtk8X/678c=", // Amazon RSA 2048 M04 (current intermediate, verified 2026-12-17)
    ) + amazonRoots

    // SHA-256 SPKI: server key, issuing intermediate, then Amazon roots as the renewal backup.
    // Do not add a broad wildcard alongside exact pins: OkHttp accepts either match.
    internal val hostPins = mapOf(
        "app.ekincare.com" to setOf(
            "RbdmtARUNH30f4Bo9yTixagkd1UnThIduTW145N1VUE=",
            "G9LNNAql897egYsabashkzUCTEJkWBzgoEtk8X/678c="
        ) + amazonRoots,
        "www.ekincare.com" to setOf(
            "axypqta09WHsZkkRi++3RAFpFbKY6l/GRRpY5nb2Jjk=",
            "DxH4tt40L+eduF6szpY6TONlxhZhBd+pJ9wbHlQ2fuw="
        ) + amazonRoots,
        "ironman.ekincare.com" to setOf(
            "j8PhExxKWcT+3t+NhAvEl9M+wzcvPD5iMOX61dZuKjI=",
            "2PapRBB8oK8vWUGt2F5OvDkYXOCXOU4aHTiHNiWJbcs="
        ) + amazonRoots,
        "staging.ekincare.com" to setOf(
            "+loLhH1R9MZLRGEi1LGctc72QflvjuWZm9edIPPWloI=",
            "G9LNNAql897egYsabashkzUCTEJkWBzgoEtk8X/678c="
        ) + amazonRoots,
        "app-test.ekincare.com" to setOf(
            "DbVD8yLuKL8BwQQ8+YQ//UX2phOmSTv1q3t91C1hSww=",
            "G9LNNAql897egYsabashkzUCTEJkWBzgoEtk8X/678c="
        ) + amazonRoots,
        "static.ekincare.com" to caPins,
        "ekincare.com" to caPins
    )

    private val pinner = CertificatePinner.Builder().apply {
        for ((host, pins) in hostPins) {
            add(host, *pins.map { "sha256/$it" }.toTypedArray())
        }
    }.build()

    internal fun clientBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .apply {
            if (BuildConfig.SSL_PINNING) {
                certificatePinner(pinner)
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
        val pins = hostPins[host.trimEnd('.').lowercase()] ?: caPins
        for (i in chain.indices) {
            if (spki(chain[i]) in pins) return true
            val issuer = chain.getOrNull(i + 1) ?: return signedByPinnedRoot(chain[i], pins)
            if (runCatching { chain[i].verify(issuer.publicKey) }.isFailure) return false
        }
        return false
    }

    private fun signedByPinnedRoot(cert: X509Certificate, pins: Set<String>): Boolean =
        systemRoots.any { spki(it) in pins && runCatching { cert.verify(it.publicKey) }.isSuccess }

    private val systemRoots: List<X509Certificate> by lazy {
        runCatching {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            tmf.trustManagers.filterIsInstance<X509TrustManager>().flatMap { it.acceptedIssuers.toList() }
        }.getOrDefault(emptyList())
    }

    private fun spki(cert: X509Certificate): String =
        Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded), Base64.NO_WRAP)
}
