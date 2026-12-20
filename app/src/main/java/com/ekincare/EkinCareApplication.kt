package com.ekincare

import android.app.Application
import android.content.Context
import android.content.res.Resources

open class EkinCareApplication: Application() {

    // Load libkc.so before any Activity exists: in release its JNI_OnLoad checks for Frida and starts
    // the native watchdog itself. Main process only, so the :warning screen process is not killed.
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        if (getProcessName() == packageName) runCatching { System.loadLibrary("kc") }
    }

    override fun onCreate() {
        super.onCreate()
        mInstance = this
        res = resources
    }

    companion object {
        private var mInstance: EkinCareApplication? = null
        private var res: Resources? = null
        @JvmStatic
        @get:Synchronized
        val instance: EkinCareApplication?
            get() {
                if (mInstance == null) {
                    mInstance = EkinCareApplication()
                }
                return mInstance
            }

    }
}