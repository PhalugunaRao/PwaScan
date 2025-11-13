package com.ekincare.utils

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build

fun Context.getAppVersionName(): String{
    return try{
        packageManager.getPackageInfo(packageName, 0).versionName?:""
    }catch (ex: PackageManager.NameNotFoundException){
        ""
    }
}

fun isDeviceSecure(activity: Context): Boolean {
    val keyguardManager =
        checkMycontext(activity)?.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN && keyguardManager.isKeyguardSecure
}

fun checkMycontext(cont: Context?): Activity? {
    if (cont == null) {
        return null
    } else if (cont is Activity) {
        return cont
    } else if (cont is ContextWrapper) {
        return checkMycontext(
            cont.baseContext,
        )
    }
    return null
}
