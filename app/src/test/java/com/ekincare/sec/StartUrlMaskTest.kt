package com.ekincare.sec

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class StartUrlMaskTest {
    private val nonce = ByteArray(16) { (it * 17 + 3).toByte() }
    private val url = "https://app-test.ekincare.com/".toByteArray()

    // Vector produced by the n_url() keystream in native.cpp: Kotlin and C++ must stay identical.
    @Test fun matchesNativeKeystream() {
        val native = "0f5068ff76c1d08718374ec4421f4d5514f635d744d7a69f3176a9d01fe0"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertArrayEquals(native, EnvGuard.mask(nonce, url))
        assertEquals(String(url), String(EnvGuard.mask(nonce, native)))
    }

    @Test fun anotherNonceDoesNotUnmask() {
        val masked = EnvGuard.mask(nonce, url)
        val other = nonce.copyOf().also { it[0] = (it[0] + 1).toByte() }
        assert(!EnvGuard.mask(other, masked).contentEquals(url))
    }
}
