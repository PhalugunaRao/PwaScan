package com.ekincare

import org.junit.Assert.assertEquals
import org.junit.Test

class SigningHashesTest {
    @Test fun convertsCertificateBytesWithoutHashingAgain() {
        val hash = (0..31).joinToString(":") { "%02X".format(it) }
        assertEquals("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=", signingHashes(setOf(hash)).single())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidFingerprint() { signingHashes(setOf("00:FA")) }
}
