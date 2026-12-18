package com.ekincare.sec

import android.content.Context
import android.os.Build
import android.os.Debug
import com.ekincare.BuildConfig
import com.scottyab.rootbeer.RootBeer
import java.io.File

// Deliberately outside com.ekincare.ui/utils so R8 obfuscates it (those packages are -keep'd).
// ponytail: client-side checks only raise the bar; Frida can still hook these. Real fix = Play Integrity verdict verified on backend.
internal object EnvGuard {

    // Native layer (libkc.so). Missing in a release build = APK was tampered with.
    private val nativeLoaded = runCatching { System.loadLibrary("kc") }.isSuccess

    // Layer 1: RootBeer. Layer 2: Kotlin checks. Layer 3: native raw-syscall checks.
    fun isCompromised(ctx: Context): Boolean =
        BuildConfig.ROOT_CHECK && rootChecks(ctx) // ROOT_CHECK false only in -ProotOff VAPT builds

    private fun rootChecks(ctx: Context): Boolean =
        runCatching { RootBeer(ctx).isRooted }.getOrDefault(false) ||
            suPresent() ||
            Build.TAGS?.contains("test-keys") == true ||
            rootAppInstalled(ctx) ||
            magiskMounted() ||
            hookFrameworkLoaded() ||
            fridaPresent() ||
            Debug.isDebuggerConnected() ||
            nativeCompromised()

    // Skipped in debug so emulators / debug builds keep working for developers.
    private fun nativeCompromised(): Boolean {
        if (BuildConfig.DEBUG) return false
        if (!nativeLoaded) return true
        return runCatching { N.a() != 0 }.getOrDefault(true)
    }

    /** Native watchdog: re-checks every 5 s, silently kills the process if Frida/root appears later. */
    fun startWatchdog() {
        if (BuildConfig.ROOT_CHECK && !BuildConfig.DEBUG && nativeLoaded) runCatching { N.b() }
    }

    private fun suPresent(): Boolean {
        val dirs = listOf(
            "/system/bin/", "/system/xbin/", "/sbin/", "/system/sd/xbin/", "/system/bin/failsafe/",
            "/data/local/xbin/", "/data/local/bin/", "/data/local/", "/su/bin/", "/debug_ramdisk/"
        )
        if (dirs.any { File(it + "su").exists() || File(it + "magisk").exists() }) return true
        return System.getenv("PATH")?.split(':')?.any { File(it, "su").exists() } == true
    }

    private val ROOT_PACKAGES = listOf(
        "com.topjohnwu.magisk", "io.github.vvb2060.magisk", "io.github.huskydg.magisk",
        "me.weishu.kernelsu", "me.bmax.apatch", "eu.chainfire.supersu", "com.koushikdutta.superuser",
        "com.noshufou.android.su", "de.robv.android.xposed.installer", "org.lsposed.manager",
        "com.saurik.substrate", "com.devadvance.rootcloak", "com.zachspong.temprootremovejb",
        "com.amphoras.hidemyroot", "com.formyhm.hideroot"
    )

    // Needs matching <queries> entries in AndroidManifest.xml (package visibility, API 30+).
    private fun rootAppInstalled(ctx: Context): Boolean = ROOT_PACKAGES.any {
        runCatching { ctx.packageManager.getPackageInfo(it, 0); true }.getOrDefault(false)
    }

    private fun magiskMounted(): Boolean = readText("/proc/self/mounts").let {
        it.contains("magisk", true) || it.contains("/sbin/.core", true) || it.contains("kernelsu", true)
    }

    private fun hookFrameworkLoaded(): Boolean {
        val classes = listOf("de.robv.android.xposed.XposedBridge", "de.robv.android.xposed.XC_MethodHook")
        if (classes.any { runCatching { Class.forName(it) }.isSuccess }) return true
        return Throwable().stackTrace.any {
            it.className.contains("xposed", true) || it.className.contains("lsposed", true)
        }
    }

    private fun fridaPresent(): Boolean {
        val maps = readText("/proc/self/maps")
        if (maps.contains("frida", true) || maps.contains("gadget", true) || maps.contains("gum-js", true)) return true
        // Frida port check lives in native (socket connect); /proc/net/tcp is unreadable for apps on Android 10+.
        // Frida agent thread names
        val threads = File("/proc/self/task").listFiles().orEmpty()
        return threads.any {
            val name = readText("${it.path}/comm").trim()
            name == "gum-js-loop" || name == "gmain" || name == "gdbus" || name.startsWith("pool-frida")
        }
    }

    private fun readText(path: String): String = runCatching { File(path).readText() }.getOrDefault("")
}
