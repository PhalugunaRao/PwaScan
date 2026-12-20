package com.ekincare.sec

import org.junit.Assert.assertEquals
import com.ekincare.sec.BootState.Verdict
import org.junit.Test

class BootStateTest {
    private fun tlv(tag: ByteArray, content: ByteArray): ByteArray {
        val len = content.size
        val lenBytes = if (len < 0x80) byteArrayOf(len.toByte())
        else byteArrayOf(0x82.toByte(), (len shr 8).toByte(), len.toByte())
        return tag + lenBytes + content
    }
    private fun seq(vararg parts: ByteArray) = tlv(byteArrayOf(0x30), parts.fold(ByteArray(0)) { a, b -> a + b })
    private fun int(v: Int) = tlv(byteArrayOf(0x02), byteArrayOf(v.toByte()))
    private fun enum(v: Int) = tlv(byteArrayOf(0x0A), byteArrayOf(v.toByte()))
    private fun octets(b: ByteArray = ByteArray(0)) = tlv(byteArrayOf(0x04), b)
    private fun bool(v: Boolean) = tlv(byteArrayOf(0x01), byteArrayOf(if (v) 0xFF.toByte() else 0))

    // [704] EXPLICIT = context-specific constructed, multi-byte tag: 0xBF 0x85 0x40
    private val challenge = ByteArray(32) { it.toByte() }
    private fun ext(securityLevel: Int, locked: Boolean, bootState: Int, hardware: Boolean = true): ByteArray {
        val rootOfTrust = tlv(byteArrayOf(0xBF.toByte(), 0x85.toByte(), 0x40), seq(octets(ByteArray(32)), bool(locked), enum(bootState)))
        val keyDescription = seq(int(3), enum(securityLevel), int(4), enum(securityLevel), octets(challenge), octets(), if (hardware) seq() else seq(rootOfTrust), if (hardware) seq(rootOfTrust) else seq())
        return octets(keyDescription)
    }

    @Test fun verifiedHardwareBoot() {
        for (level in 1..2) assertEquals(Verdict.VERIFIED_BOOT, BootState.evaluate(ext(level, true, 0), challenge))
    }

    @Test fun rejectsUnlockedAndCustomBoot() {
        assertEquals(Verdict.UNSAFE, BootState.evaluate(ext(1, false, 0), challenge))
        for (state in 1..3) assertEquals(Verdict.UNSAFE, BootState.evaluate(ext(1, true, state), challenge))
    }

    @Test fun missingHardwareEvidenceIsUnavailable() {
        assertEquals(Verdict.UNAVAILABLE, BootState.evaluate(ext(0, true, 0), challenge))
        assertEquals(Verdict.UNAVAILABLE, BootState.evaluate(ext(1, true, 0, false), challenge))
    }

    @Test fun mismatchedChallengeIsUnavailable() {
        assertEquals(Verdict.UNAVAILABLE, BootState.evaluate(ext(1, true, 0), ByteArray(32)))
    }

    @Test fun truncatedResponsesAreUnavailable() {
        val valid = ext(1, true, 0)
        for (size in valid.indices) assertEquals(Verdict.UNAVAILABLE, BootState.evaluate(valid.copyOf(size), challenge))
    }
}
