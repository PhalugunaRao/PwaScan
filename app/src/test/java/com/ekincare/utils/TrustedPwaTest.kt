package com.ekincare.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrustedPwaTest {
    private val origin = TrustedPwa.origin

    @Test fun acceptsPwaPaths() {
        assertTrue(TrustedPwa.accepts("$origin/login?next=/"))
        assertTrue(TrustedPwa.accepts("$origin:443/"))
    }

    @Test fun rejectsOtherOriginsAndMalformedUrls() {
        for (url in listOf(null, "", "javascript:alert(1)", "file:///data", "$origin:8443/",
            "$origin.evil.example/", "$origin@evil.example", "$origin\\@evil.example",
            origin.replace("https:", "http:"), "https://other.ekincare.com/")) {
            assertFalse(url, TrustedPwa.accepts(url))
        }
    }
}
