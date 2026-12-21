package com.ekincare.sec

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.UUID

/** Fresh boot evidence and a persistent installation signature. Private keys stay in Android Keystore. */
internal data class KeyProof(val chain: String, val signature: String, val requestHash: String) {
    companion object {
        private const val INSTALL_ALIAS = "kc_installation_v1"

        // This key survives logout and cookie cleanup. Never replace it just because a request failed.
        fun installation(nonce: String, freshHash: String): KeyProof {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!store.containsAlias(INSTALL_ALIAS)) generateKey(INSTALL_ALIAS, nonce)
            val key = store.getKey(INSTALL_ALIAS, null) as PrivateKey
            val certificates = store.getCertificateChain(INSTALL_ALIAS)
            require(certificates.size in 2..10)
            val chain = certificates.joinToString(".") { Base64.getEncoder().encodeToString(it.encoded) }
            val signature = sign(key, "ekincare-install-v1:$nonce:$freshHash")
            val digest = MessageDigest.getInstance("SHA-256").digest(certificates.first().publicKey.encoded)
                .joinToString("") { "%02x".format(it) }
            return KeyProof(chain, signature, requestHash(freshHash, digest))
        }

        fun generate(nonce: String): KeyProof {
            require(nonce.matches(Regex("[A-Za-z0-9_-]{43}")))
            val alias = "kc_proof_" + UUID.randomUUID()
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            try {
                val pair = generateKey(alias, nonce)
                val certificates = store.getCertificateChain(alias)
                require(certificates.size in 2..10)
                val chain = certificates.joinToString(".") { Base64.getEncoder().encodeToString(it.encoded) }
                val signature = sign(pair.private, "ekincare-v1:$nonce")
                return KeyProof(chain, signature, requestHash(nonce, chain))
            } finally {
                store.deleteEntry(alias)
            }
        }

        private fun generateKey(alias: String, nonce: String) =
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setAttestationChallenge(nonce.toByteArray())
                        .build()
                )
            }.generateKeyPair()

        private fun sign(key: PrivateKey, message: String) = Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(message.toByteArray())
            Base64.getEncoder().encodeToString(sign())
        }

        internal fun requestHash(nonce: String, chain: String): String {
            val input = nonce + ":" + chain.substringBefore('.')
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }
    }
}
