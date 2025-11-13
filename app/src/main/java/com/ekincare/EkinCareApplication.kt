package com.ekincare

import android.app.Application
import android.content.res.Resources

class EkinCareApplication: Application() {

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