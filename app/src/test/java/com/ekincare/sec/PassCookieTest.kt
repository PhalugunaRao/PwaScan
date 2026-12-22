package com.ekincare.sec

import okhttp3.HttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PassCookieTest {
    private val url = HttpUrl.parse("https://staging.ekincare.com/v2/integrity/verify")!!
    private val header = "ek_attest_staging=value; Domain=.ekincare.com; Path=/; Secure; HttpOnly; Max-Age=900"

    @Test fun acceptsOnlyValidPass() {
        assertTrue(PassCookie.valid(header, url, 1000L))
        for ((original, replacement) in listOf(
            "Secure" to "", "HttpOnly" to "", "value" to "", "900" to "0",
            "ek_attest_staging" to "other", ".ekincare.com" to ".example.com",
            "Path=/" to "Path=/v2", "Max-Age=900" to ""
        )) assertFalse(original, PassCookie.valid(header.replace(original, replacement), url, 1000L))
    }

    @Test fun requiresExactStoredValue() {
        assertTrue(PassCookie.installed(header, "other=a; ek_attest_staging=value"))
        assertFalse(PassCookie.installed(header, "ek_attest_staging=value2"))
        assertFalse(PassCookie.installed(header, null))
    }
}
