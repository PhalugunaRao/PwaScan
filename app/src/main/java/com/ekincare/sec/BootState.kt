package com.ekincare.sec

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate

/**
 * Unlocked bootloader / unverified boot, read from Android hardware key attestation.
 * Rooting needs an unlocked bootloader, and root-hiding modules cannot change what the TEE signs
 * (short of a leaked-keybox spoof). Locked + self-signed (e.g. GrapheneOS) is allowed.
 * ponytail: verdict is read on the device, not verified against Google's root on a server.
 * Upgrade path: send the chain to the backend with Play Integrity.
 */
internal object BootState {

    private const val ATTESTATION_OID = "1.3.6.1.4.1.11129.2.1.17"
    private const val ROOT_OF_TRUST_TAG = 704
    private const val VERIFIED = 0
    private const val SELF_SIGNED = 1

    /** true = unlocked bootloader or unverified/failed boot. No attestation support / any error = false (no signal). */
    fun unlocked(): Boolean = runCatching {
        val alias = "kc_boot_" + System.nanoTime()
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        try {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setAttestationChallenge(ByteArray(16).also { SecureRandom().nextBytes(it) })
                        .build()
                )
            }.generateKeyPair()
            val leaf = ks.getCertificateChain(alias)?.firstOrNull() as? X509Certificate
            val ext = leaf?.getExtensionValue(ATTESTATION_OID)
            ext != null && compromised(ext)
        } finally {
            runCatching { ks.deleteEntry(alias) }
        }
    }.getOrDefault(false)

    /** Parses the attestation extension (DER OCTET STRING wrapping KeyDescription). */
    internal fun compromised(ext: ByteArray): Boolean {
        val keyDescription = Der.read(Der.read(ext).single().value).single()
        val fields = Der.read(keyDescription.value)
        if (fields[1].value.firstOrNull()?.toInt() == 0) return false // software attestation: no hardware signal
        // hardwareEnforced (7) first, then softwareEnforced (6)
        for (list in listOf(fields.getOrNull(7), fields.getOrNull(6))) {
            val tagged = Der.read(list?.value ?: continue).firstOrNull { it.cls == 2 && it.tag == ROOT_OF_TRUST_TAG } ?: continue
            val rootOfTrust = Der.read(Der.read(tagged.value).single().value)
            val deviceLocked = rootOfTrust[1].value.firstOrNull()?.toInt() != 0
            val bootState = rootOfTrust[2].value.firstOrNull()?.toInt() ?: return true
            return !deviceLocked || (bootState != VERIFIED && bootState != SELF_SIGNED)
        }
        return false
    }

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
                    len = 0
                    repeat(n) { len = (len shl 8) or (b[i++].toInt() and 0xff) }
                }
                require(len >= 0 && i + len <= b.size) { "bad DER length" }
                out += Tlv(first shr 6, tag, b.copyOfRange(i, i + len))
                i += len
            }
            return out
        }
    }
}
