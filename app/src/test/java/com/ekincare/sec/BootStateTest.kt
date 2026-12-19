package com.ekincare.sec

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    private fun ext(securityLevel: Int, locked: Boolean, bootState: Int): ByteArray {
        val rootOfTrust = tlv(byteArrayOf(0xBF.toByte(), 0x85.toByte(), 0x40), seq(octets(ByteArray(32)), bool(locked), enum(bootState)))
        val keyDescription = seq(int(3), enum(securityLevel), int(4), enum(securityLevel), octets(), octets(), seq(), seq(rootOfTrust))
        return octets(keyDescription)
    }

    @Test fun lockedVerifiedDeviceIsClean() = assertFalse(BootState.compromised(ext(1, locked = true, bootState = 0)))
    @Test fun lockedSelfSignedRomIsAllowed() = assertFalse(BootState.compromised(ext(1, locked = true, bootState = 1)))
    @Test fun unlockedBootloaderIsCompromised() = assertTrue(BootState.compromised(ext(1, locked = false, bootState = 2)))
    @Test fun unverifiedBootIsCompromised() = assertTrue(BootState.compromised(ext(1, locked = true, bootState = 2)))
    @Test fun softwareAttestationGivesNoSignal() = assertFalse(BootState.compromised(ext(0, locked = false, bootState = 2)))
}
