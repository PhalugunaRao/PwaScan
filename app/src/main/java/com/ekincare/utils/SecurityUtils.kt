package com.ekincare.utils

import android.content.Context
import android.content.pm.PackageManager
import java.security.MessageDigest

object SecurityUtils {
    // SHA-256 of every certificate allowed to sign this app.
    // If Play App Signing is on, ADD the "App signing key certificate" SHA-256 from
    // Play Console > Setup > App signing, or every Play Store install will close at launch.
    val APP_SIGNATURE_HASHES = setOf(
        "87:D6:A3:6B:AD:3C:65:94:BF:D0:B6:72:93:9B:C0:B2:4C:E6:06:CE:B0:BF:4F:67:F5:03:E1:12:54:01:5F:28", // release keystore
    )
    fun isSignatureValid(context: Context, expectedSignatures: Set<String>): Boolean {
        try {
            val packageManager = context.packageManager
            val packageName = context.packageName
            val packageInfo =
                packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)

            val signers = packageInfo.signingInfo?.apkContentsSigners ?: return false
            return signers.isNotEmpty() && signers.all { signer ->
                val digest = MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
                val fingerprint = digest.joinToString(":") { "%02X".format(it) }
                expectedSignatures.any { it.equals(fingerprint, ignoreCase = true) }
            }
        } catch (_: Exception) {
            return false
        }
    }
}
