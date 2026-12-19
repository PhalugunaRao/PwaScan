package com.ekincare.sec

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinGuardTest {
    @Test fun protectsCanonicalAndNestedNames() {
        for (host in listOf("ekincare.com", "APP.EKINCARE.COM.", "a.b.ekincare.com")) {
            assertTrue(PinGuard.isPinnedHost(host))
        }
    }

    @Test fun excludesUnrelatedHosts() {
        for (host in listOf(null, "fakeekincare.com", "ekincare.com.example.org")) {
            assertFalse(PinGuard.isPinnedHost(host))
        }
    }

    @Test fun validatesProtectedDownloadAndWebViewTargets() {
        for (host in listOf("app-test.ekincare.com", "staging.ekincare.com", "static.ekincare.com")) {
            assertTrue(PinGuard.validTarget("https://$host/file.pdf", host))
            assertFalse(PinGuard.validTarget("http://$host/file.pdf", host))
            assertFalse(PinGuard.validTarget("https://$host.evil.example/", host))
            assertFalse(PinGuard.validTarget("https://user@$host/", host))
            assertFalse(PinGuard.validTarget("https://$host@evil.example/", host))
        }
    }

    @Test fun identifiesPinAndCertificateFailures() {
        assertTrue(PinGuard.isCertificateFailure(javax.net.ssl.SSLPeerUnverifiedException("pin mismatch")))
        val handshake = javax.net.ssl.SSLHandshakeException("handshake")
        handshake.initCause(java.security.cert.CertificateExpiredException())
        assertTrue(PinGuard.isCertificateFailure(java.io.IOException(handshake)))
    }

    @Test fun outagesAreNotCertificateFailures() {
        for (error in listOf(java.net.UnknownHostException(), java.net.SocketTimeoutException(),
            java.net.SocketException("reset"), javax.net.ssl.SSLHandshakeException("protocol error"))) {
            assertFalse(PinGuard.isCertificateFailure(error))
        }
    }

    @Test fun nativeClientsRejectUnrelatedTrustedKeyForEveryConfiguredHost() {
        if (!com.ekincare.BuildConfig.SSL_PINNING) return
        val pinner = PinGuard.clientBuilder().build().certificatePinner()
        val factory = javax.net.ssl.TrustManagerFactory.getInstance(
            javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()
        )
        factory.init(null as java.security.KeyStore?)
        val manager = factory.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().first()
        val unrelated = manager.acceptedIssuers.first { cert ->
            cert.issuerX500Principal == cert.subjectX500Principal &&
                PinGuard.hostPins.values.none { okhttp3.CertificatePinner.pin(cert).removePrefix("sha256/") in it }
        }
        for (host in PinGuard.hostPins.keys) {
            try {
                pinner.check(host, listOf(unrelated))
                org.junit.Assert.fail("No OkHttp pins for $host")
            } catch (error: javax.net.ssl.SSLPeerUnverifiedException) {
                assertTrue(error.message.orEmpty().contains("Certificate pinning failure"))
            }
        }
    }

    @Test fun appTestHasLeafIntermediateAndAmazonRoots() {
        val pins = PinGuard.hostPins.getValue("app-test.ekincare.com")
        org.junit.Assert.assertEquals(6, pins.size)
        assertTrue("DbVD8yLuKL8BwQQ8+YQ//UX2phOmSTv1q3t91C1hSww=" in pins)
        assertTrue("G9LNNAql897egYsabashkzUCTEJkWBzgoEtk8X/678c=" in pins)
    }

    // An ACM renewal can move to another Amazon intermediate; the root pin keeps the app working.
    @Test fun everyHostSurvivesIntermediateRotation() {
        val amazonRoot1 = "++MBgDH5WGvL9Bcn5Be30cRcL0f5O+NyoXuWtQdX1aI="
        for ((host, pins) in PinGuard.hostPins) assertTrue("$host lacks Amazon Root CA 1", amazonRoot1 in pins)
    }

    @Test fun missingPeerCertificatesFailClosed() {
        assertFalse(PinGuard.chainPinned("app-test.ekincare.com", emptyList()))
    }
}
