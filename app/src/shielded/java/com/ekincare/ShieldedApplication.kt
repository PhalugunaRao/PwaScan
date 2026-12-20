package com.ekincare

import android.app.Application
import android.util.Log
import android.widget.Toast
import com.aheaditec.talsec_security.security.api.Talsec
import com.aheaditec.talsec_security.security.api.TalsecConfig
import com.aheaditec.talsec_security.security.api.ThreatListener
import com.ekincare.sec.EnvGuard
import com.ekincare.utils.SecurityUtils
import java.util.Base64

/** Separate from release and the warning process. Preserve the existing native startup order. */
class ShieldedApplication : EkinCareApplication() {
    private var listener: ThreatListener? = null

    override fun onCreate() {
        super.onCreate()
        if (Application.getProcessName() != packageName) return
        try {
            startShield()
        } catch (error: Exception) {
            unavailable(error)
        } catch (error: LinkageError) {
            unavailable(error)
        }
    }

    private fun startShield() {
        val config = TalsecConfig.Builder("com.ekincare", signingHashes(SecurityUtils.APP_SIGNATURE_HASHES))
            .watcherMail(BuildConfig.TALSEC_WATCHER_MAIL)
            .prod(true)
            .killOnBypass(true)
            .build()
        listener = ThreatListener(object : ThreatListener.ThreatDetected() {
            override fun onRootDetected() { EnvGuard.closeProcess() }
            override fun onHookDetected() { EnvGuard.closeProcess() }
            override fun onTamperDetected() { EnvGuard.closeProcess() }
            override fun onDebuggerDetected() { EnvGuard.closeProcess() }
            // A sideloaded VAPT APK, developer mode or a VPN alone do not establish tampering.
        }).also { it.registerListener(this) }
        Talsec.start(this, config)
    }

    private fun unavailable(error: Throwable) {
        // Keep existing checks active. Never treat this build as a successful shielding test.
        Log.w("ShieldedApp", "freeRASP startup failed: ${error.javaClass.simpleName}")
        Toast.makeText(this, "Additional protection unavailable. Retest required.", Toast.LENGTH_LONG).show()
    }
}

internal fun signingHashes(fingerprints: Set<String>): Array<String> {
    require(fingerprints.isNotEmpty())
    return fingerprints.map { fingerprint ->
        val hex = fingerprint.replace(":", "")
        require(hex.matches(Regex("[a-fA-F0-9]{64}")))
        Base64.getEncoder().encodeToString(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
    }.toTypedArray()
}
