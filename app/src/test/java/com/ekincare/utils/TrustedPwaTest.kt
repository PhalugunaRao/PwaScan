package com.ekincare.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrustedPwaTest {
    private val origin = TrustedPwa.origin

    // JVM tests have no libkc, so the start URL is withheld: nothing may be trusted.
    @Test fun withoutNativeStartUrlNothingIsTrusted() {
        assertTrue(origin.isEmpty())
        assertFalse(TrustedPwa.accepts("https://app-test.ekincare.com/login"))
        assertFalse(TrustedPwa.accepts("https://app.ekincare.com/"))
    }

    @Test fun rejectsOtherOriginsAndMalformedUrls() {
        for (url in listOf(null, "", "javascript:alert(1)", "file:///data", "$origin:8443/",
            "$origin.evil.example/", "$origin@evil.example", "$origin\\@evil.example",
            origin.replace("https:", "http:"), "https://other.ekincare.com/")) {
            assertFalse(url, TrustedPwa.accepts(url))
        }
    }
}
