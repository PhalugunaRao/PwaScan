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

    private val hosts = listOf("app.ekincare.com", "www.ekincare.com", "ironman.ekincare.com", "staging.ekincare.com",
        "app-test.ekincare.com", "static.ekincare.com", "ekincare.com", "new.ekincare.com")

    @Test fun rejectsUnrelatedTrustedRootForEveryHost() {
        val factory = javax.net.ssl.TrustManagerFactory.getInstance(
            javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()
        )
        factory.init(null as java.security.KeyStore?)
        val manager = factory.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().first()
        val unrelated = manager.acceptedIssuers.first { it.issuerX500Principal.name.contains("DigiCert") }
        for (host in hosts) assertFalse(host, PinGuard.chainPinned(host, listOf(unrelated)))
    }

    @Test fun appTestHasLeafAndIntermediateOnly() {
        assertTrue(PinGuard.pinned("app-test.ekincare.com", "DbVD8yLuKL8BwQQ8+YQ//UX2phOmSTv1q3t91C1hSww="))
        assertTrue(PinGuard.pinned("APP-TEST.ekincare.com.", "G9LNNAql897egYsabashkzUCTEJkWBzgoEtk8X/678c="))
        assertFalse(PinGuard.pinned("app-test.ekincare.com", "axypqta09WHsZkkRi++3RAFpFbKY6l/GRRpY5nb2Jjk="))
        assertFalse(PinGuard.pinned("app-test.ekincare.com", "4wWgzX9Ni27I+zWN14+0mN+imBtGqyTxn7BIw9TU+X4=")) // VAPT proxy key
    }

    // An ACM renewal can move to another Amazon intermediate; the root pin keeps the app working.
    @Test fun everyHostSurvivesIntermediateRotation() {
        for (host in hosts) assertTrue("$host lacks Amazon Root CA 1", PinGuard.pinned(host, "++MBgDH5WGvL9Bcn5Be30cRcL0f5O+NyoXuWtQdX1aI="))
    }

    @Test fun missingPeerCertificatesFailClosed() {
        assertFalse(PinGuard.chainPinned("app-test.ekincare.com", emptyList()))
    }
}
