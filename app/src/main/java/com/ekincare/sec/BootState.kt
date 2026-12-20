package com.ekincare.sec

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate

/**
 * Local boot evidence: the attestation chain is checked up to Google's published roots, but the check
 * runs on the device, so it is a risk signal, not a server-verified verdict (that needs a backend).
 */
internal object BootState {

    private const val ATTESTATION_OID = "1.3.6.1.4.1.11129.2.1.17"
    private const val ROOT_OF_TRUST_TAG = 704
    private const val VERIFIED = 0
    enum class Verdict { VERIFIED_BOOT, UNSAFE, UNAVAILABLE }

    fun check(): Verdict = runCatching {
        val challenge = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val alias = "kc_boot_" + System.nanoTime()
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        try {
            val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setAttestationChallenge(challenge)
                        .build()
                )
            }.generateKeyPair()
            val chain = ks.getCertificateChain(alias).map { it as X509Certificate }
            require(chain.size > 1 && chain.first().publicKey.encoded.contentEquals(pair.public.encoded))
            chain.zipWithNext().forEach { (child, issuer) -> child.verify(issuer.publicKey) }
            // The chain must end in a Google attestation root. A self-made root (software keystore
            // spoofing) is rejected. Non-Google roots (non-GMS devices) cannot be verified either.
            val root = chain.last()
            root.verify(root.publicKey)
            val spki = java.util.Base64.getEncoder().encodeToString(
                java.security.MessageDigest.getInstance("SHA-256").digest(root.publicKey.encoded))
            if (!googleRoot(spki)) return@runCatching Verdict.UNAVAILABLE
            val extension = chain.asReversed().firstNotNullOf { it.getExtensionValue(ATTESTATION_OID) }
            evaluate(extension, challenge)
        } finally {
            runCatching { ks.deleteEntry(alias) }
        }
    }.getOrDefault(Verdict.UNAVAILABLE)

    // SHA-256 SPKI of the roots at https://android.googleapis.com/attestation/root (fetched 2026-12-20,
    // each self-signature verified with openssl). SPKI, not the certificate: the 2016 and 2022 RSA root
    // certificates share one key. Add new roots here when Google publishes them.
    internal fun googleRoot(spki: String): Boolean =
        spki == "/rLqdVHuMW7Uu0Q8gpO4hNv96kC2A+4+T0qJfkWA+64=" || // Google RSA root (2016 / 2022 certs)
            spki == "PuRFEqGvK+s5yIlJDGDqP4LkP11aVTL1q5QZ9nbNB+w=" || // Key Attestation CA1 (2025)
            spki == "RIaDBAsxQRai3o0xiBLaHRTuIQKmYYWdiodQqx5CNME="    // PQC Key Attestation CA1 (2026)

    internal fun evaluate(ext: ByteArray, challenge: ByteArray): Verdict = runCatching {
        fun Der.Tlv.field(expected: Int): ByteArray {
            require(cls == 0 && tag == expected)
            return value
        }
        fun Der.Tlv.number() = field(10).single().toInt()
        val wrapped = Der.read(ext).single().field(4)
        val fields = Der.read(Der.read(wrapped).single().field(16))
        require(fields.size == 8 && fields[1].number() in 1..2 && fields[3].number() in 1..2)
        require(challenge.isNotEmpty() && fields[4].field(4).contentEquals(challenge))
        val hardware = Der.read(fields[7].field(16))
        val tagged = hardware.single { it.cls == 2 && it.tag == ROOT_OF_TRUST_TAG }
        val root = Der.read(Der.read(tagged.value).single().field(16))
        val locked = root[1].field(1).single().toInt() == -1
        if (locked && root[2].number() == VERIFIED) Verdict.VERIFIED_BOOT else Verdict.UNSAFE
    }.getOrDefault(Verdict.UNAVAILABLE)

    // Minimal DER reader: enough for the attestation extension (multi-byte tags, long-form lengths).
    internal object Der {
        class Tlv(val cls: Int, val tag: Int, val value: ByteArray)

        fun read(b: ByteArray): List<Tlv> {
            val out = mutableListOf<Tlv>()
            var i = 0
            while (i < b.size) {
                val first = b[i++].toInt() and 0xff
                var tag = first and 0x1f
                if (tag == 0x1f) {
                    tag = 0
                    do {
                        val x = b[i++].toInt() and 0xff
                        tag = (tag shl 7) or (x and 0x7f)
                    } while (x and 0x80 != 0)
                }
                var len = b[i++].toInt() and 0xff
                if (len and 0x80 != 0) {
                    val n = len and 0x7f
                    require(n in 1..4)
                    len = 0
                    repeat(n) { len = (len shl 8) or (b[i++].toInt() and 0xff) }
                }
                require(len in 0..(b.size - i)) { "bad DER length" }
                out += Tlv(first shr 6, tag, b.copyOfRange(i, i + len))
                i += len
            }
            return out
        }
    }
}
