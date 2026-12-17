package com.ekincare.sec

// Bridge to libkc.so (src/main/cpp/native.cpp). Bound via RegisterNatives in JNI_OnLoad;
// class and method names must match the encoded strings there.
internal object N {
    /** Bitmask of native detections, 0 = clean. */
    @JvmStatic external fun a(): Int

    /** Starts the native watchdog thread (re-checks every 5 s, kills process on detection). */
    @JvmStatic external fun b()
}
