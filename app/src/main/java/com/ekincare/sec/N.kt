package com.ekincare.sec

import android.content.Context

// Bridge to libkc.so (src/main/cpp/native.cpp). Bound via RegisterNatives in JNI_OnLoad;
// class and method names must match the encoded strings there.
internal object N {
    /** Bitmask of native detections (root + instrumentation), 0 = clean. */
    @JvmStatic external fun a(): Int

    /** Starts the native watchdog (1 s). Frida/hooks: wipe app data + kill. full = also kill on root. */
    @JvmStatic external fun b(ctx: Context, full: Boolean): Boolean

    @JvmStatic external fun d(full: Boolean): Boolean

    /** Frida/hook check; on detection wipes app data and kills the process inside native. Throttled to 1/s. */
    @JvmStatic external fun c(ctx: Context)
}
