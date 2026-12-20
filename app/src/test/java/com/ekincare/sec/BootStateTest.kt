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

    // Google's Key Attestation CA1 certificate, as served by android.googleapis.com/attestation/root.
    // Hashing its key the way BootState.check() does must land on a pinned root.
    @Test fun publishedGoogleRootIsAccepted() {
        val pem = """
-----BEGIN CERTIFICATE-----
MIICIjCCAaigAwIBAgIRAISp0Cl7DrWK5/8OgN52BgUwCgYIKoZIzj0EAwMwUjEc
MBoGA1UEAwwTS2V5IEF0dGVzdGF0aW9uIENBMTEQMA4GA1UECwwHQW5kcm9pZDET
MBEGA1UECgwKR29vZ2xlIExMQzELMAkGA1UEBhMCVVMwHhcNMjUwNzE3MjIzMjE4
WhcNMzUwNzE1MjIzMjE4WjBSMRwwGgYDVQQDDBNLZXkgQXR0ZXN0YXRpb24gQ0Ex
MRAwDgYDVQQLDAdBbmRyb2lkMRMwEQYDVQQKDApHb29nbGUgTExDMQswCQYDVQQG
EwJVUzB2MBAGByqGSM49AgEGBSuBBAAiA2IABCPaI3FO3z5bBQo8cuiEas4HjqCt
G/mLFfRT0MsIssPBEEU5Cfbt6sH5yOAxqEi5QagpU1yX4HwnGb7OtBYpDTB57uH5
Eczm34A5FNijV3s0/f0UPl7zbJcTx6xwqMIRq6NCMEAwDwYDVR0TAQH/BAUwAwEB
/zAOBgNVHQ8BAf8EBAMCAQYwHQYDVR0OBBYEFFIyuyz7RkOb3NaBqQ5lZuA0QepA
MAoGCCqGSM49BAMDA2gAMGUCMETfjPO/HwqReR2CS7p0ZWoD/LHs6hDi422opifH
EUaYLxwGlT9SLdjkVpz0UUOR5wIxAIoGyxGKRHVTpqpGRFiJtQEOOTp/+s1GcxeY
uR2zh/80lQyu9vAFCj6E4AXc+osmRg==
-----END CERTIFICATE-----
""".trimIndent()
        val cert = java.security.cert.CertificateFactory.getInstance("X.509")
            .generateCertificate(pem.byteInputStream()) as java.security.cert.X509Certificate
        val spki = java.util.Base64.getEncoder().encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded))
        org.junit.Assert.assertTrue(BootState.googleRoot(spki))
        org.junit.Assert.assertFalse(BootState.googleRoot("4QetZFZ81YVwSm4FduoyVT8CNJ2jplw4PAJCDhJWzU8=")) // VAPT proxy CA
    }
}
