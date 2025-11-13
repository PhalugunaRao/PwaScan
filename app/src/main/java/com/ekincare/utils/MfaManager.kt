package com.ekincare.utils


import android.app.KeyguardManager
import android.content.Context
import android.content.Context.KEYGUARD_SERVICE
import android.os.Build
import androidx.appcompat.app.AppCompatActivity
import com.ekincare.R

class MfaManager(private val context: Context) {

    private val prefs: PreferenceHelper? = PreferenceHelper(context)
    val REQUEST_CODE_CONFIRM_DEVICE_CREDENTIALS = 22
    private val SECURITY_SETTING_REQUEST_CODE = 233
    var authenticationPromptShown = false
    var authenticationInProgress = false

    fun performMfa() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            prefs!!.preF_BIOMETRIC_FLAG
        ) {
            if (isDeviceSecure(context)) {
                showAuthenticationPrompt()
            } else {
                prefs?.preF_BIOMETRIC_FLAG = false
            }
        }
    }
    fun showAuthenticationPrompt() {
        if (!authenticationInProgress) {
            authenticationInProgress = true
            val keyguardManager = context.getSystemService(KEYGUARD_SERVICE) as KeyguardManager
            val intent = keyguardManager.createConfirmDeviceCredentialIntent(
                buildFlavourName(""),
                context.resources.getString(R.string.confirm_pattern),
            )
            if (intent != null) {
                (context as AppCompatActivity).startActivityForResult(intent, REQUEST_CODE_CONFIRM_DEVICE_CREDENTIALS)
            } else {
                authenticationInProgress = false // Reset authentication in progress
                authenticationPromptShown = false
            }
        }
    }
}

fun buildFlavourName(flavor: String): String {
    return when (flavor) {
        "vitalstep" -> "Unlock Vitalstep"
        "isos" -> "Unlock isos"
        else -> "Unlock ekincare"
    }
}
