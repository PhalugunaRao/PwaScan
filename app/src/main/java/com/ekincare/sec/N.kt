package com.ekincare.sec

import android.content.Context

// Bridge to libkc.so (src/main/cpp/native.cpp). Bound via RegisterNatives in JNI_OnLoad;
// class and method names must match the encoded strings there.
internal object N {
    /** Bitmask of native detections (root + instrumentation), 0 = clean. */
    @JvmStatic external fun a(): Int

    /** Hands the native watchdog (self-started at load) the context for the wipe and the obfuscated
     *  security classes to scan for hooked methods. full must match the native KC_ROOT build flag. */
    @JvmStatic external fun b(ctx: Context, full: Boolean, watched: Array<Class<*>>): Boolean

    @JvmStatic external fun d(full: Boolean): Boolean
    @JvmStatic external fun lastPass(): Long

    /** Frida/hook check; on detection wipes app data and kills the process inside native. Throttled to 1/s. */
    @JvmStatic external fun c(ctx: Context)
}
