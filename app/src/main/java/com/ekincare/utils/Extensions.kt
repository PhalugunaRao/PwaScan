package com.ekincare.utils

import android.content.Context
import android.content.pm.PackageManager

fun Context.getAppVersionName(): String{
    return try{
        packageManager.getPackageInfo(packageName, 0).versionName?:""
    }catch (ex: PackageManager.NameNotFoundException){
        ""
    }
}