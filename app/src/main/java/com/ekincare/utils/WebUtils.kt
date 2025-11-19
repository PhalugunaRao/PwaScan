package com.ekincare.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.Window
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Toast

fun initialLoadUrl(): String {
    // You have to update url URl
    //return "https://app-test.ekincare.com/"
    return "https://app-test.ekincare.com/"

   // return "https://pr-4707.dbxtbhegnbvf3.amplifyapp.com"
   // return "https://app.ekincare.com/"

}

fun getLocalStorageDeviceId(
    context: Context,
    prefBiometricFlag: Boolean

): String {
    // Use the context to dynamically generate the localStorageCode
    val storedValue = getDeviceId(context)
    val localStorageCode = StringBuilder()
    localStorageCode.append("window.localStorage.setItem('X-DEVICE-ID', '$storedValue');\n")
    localStorageCode.append("window.localStorage.setItem('APP-VERSION', '${context.getAppVersionName()}');\n")
    localStorageCode.append("window.localStorage.setItem('MFAEnabled', '$prefBiometricFlag');\n")
    localStorageCode.append("var data = window.localStorage.getItem('X-DEVICE-ID');\n")
    localStorageCode.append("var data = window.localStorage.getItem('APP-VERSION');\n")
    localStorageCode.append("var data = window.localStorage.getItem('MFAEnabled');\n")
    localStorageCode.append("console.log(data);\n")

    return localStorageCode.toString()
}

//fun getLocalStorageDeviceId(
//    context: Context,
//    prefBiometricFlag: Boolean
//): String {
//    val storedValue = getDeviceId(context)
//    val appVersion = context.getAppVersionName()
//
//    return """
//        try {
//            window.localStorage.setItem('X-DEVICE-ID', '$storedValue');
//            window.localStorage.setItem('APP-VERSION', '$appVersion');
//            window.localStorage.setItem('MFAEnabled', '$prefBiometricFlag');
//
//            console.log('X-DEVICE-ID:', window.localStorage.getItem('X-DEVICE-ID'));
//            console.log('APP-VERSION:', window.localStorage.getItem('APP-VERSION'));
//            console.log('MFAEnabled:', window.localStorage.getItem('MFAEnabled'));
//        } catch(e) {
//            console.warn('localStorage not available:', e);
//        }
//    """.trimIndent()
//}




fun Window.disableScreenCapture() {
    setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
}

fun handleExternalUrl(url: String, context: Context) {
    val intentData = Intent(Intent.ACTION_VIEW)
    intentData.data = Uri.parse(url)
    context.startActivity(intentData)
}

fun handlePhoneNumber(url: String, context: Context) {
    val intent = Intent(Intent.ACTION_DIAL)
    intent.data = Uri.parse(url)
    context.startActivity(intent)
}
fun showErrorToast(context: Context) {
    Toast.makeText(context, "Failed loading app!", Toast.LENGTH_SHORT).show()
}
fun loadUrl(view: WebView, url: String) {
    view.loadUrl(url)
}
fun handleEmail(url: String, context: Context) {
    val intent = Intent(Intent.ACTION_SENDTO)
    intent.data = Uri.parse(url)

    // Check if there is an email client available to handle the intent
    if (intent.resolveActivity(context.packageManager) != null) {
        context.startActivity(intent)
    } else {
        Toast.makeText(context, "No email client found.", Toast.LENGTH_SHORT).show()
    }
}
fun handleSms(url: String, context: Context) {
    val intent = Intent(Intent.ACTION_SENDTO)
    intent.data = Uri.parse(url)

    // Check if there is a messaging app available to handle the intent
    if (intent.resolveActivity(context.packageManager) != null) {
        context.startActivity(intent)
    } else {
        Toast.makeText(context, "No messaging app found.", Toast.LENGTH_SHORT).show()
    }
}
