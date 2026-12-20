package com.ekincare.sec

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Process
import com.ekincare.BuildConfig
import com.scottyab.rootbeer.RootBeer
import java.io.File
import kotlin.system.exitProcess

// Deliberately outside com.ekincare.ui/utils so R8 obfuscates it (those packages are -keep'd).
// ponytail: client-side checks only raise the bar; Frida can still hook these. Real fix = Play Integrity verdict verified on backend.
internal object EnvGuard {

    // Native layer (libkc.so). Missing in a release build = APK was tampered with.
    private val nativeLoaded = runCatching { System.loadLibrary("kc") }.isSuccess

    // Layer 1: RootBeer. Layer 2: Kotlin checks. Layer 3: native raw-syscall checks.
    fun isCompromised(ctx: Context): Boolean =
        BuildConfig.ROOT_CHECK && rootChecks(ctx) // ROOT_CHECK false only in -ProotOff VAPT builds

    private fun rootChecks(ctx: Context): Boolean =
        runCatching { RootBeer(ctx).isRooted }.getOrDefault(!BuildConfig.DEBUG) ||
            suPresent() ||
            Build.TAGS?.contains("test-keys") == true ||
            rootAppInstalled(ctx) ||
            magiskMounted() ||
            hookFrameworkLoaded() ||
            fridaPresent() ||
            Debug.isDebuggerConnected() ||
            nativeCompromised()

    // Boot state is fixed until reboot. Avoid generating a fresh key for every WebView request.
    val bootVerdict by lazy {
        if (BuildConfig.DEBUG || !BuildConfig.ROOT_CHECK) BootState.Verdict.VERIFIED_BOOT
        else BootState.check()
    }

    // Skipped in debug so emulators / debug builds keep working for developers.
    private fun nativeCompromised(): Boolean {
        if (BuildConfig.DEBUG) return false
        if (!nativeLoaded) return true
        return runCatching { N.a() != 0 }.getOrDefault(true)
    }

    /**
     * Frida / hook / debugger check. Runs in every release build, ROOT_CHECK on or off (as on iOS):
     * pinning is meaningless once instrumentation is inside the process.
     * No return value: on detection it wipes app data and kills the process right here.
     * deep = also run the Kotlin /proc scans (launch, resume); per-request callers use the cheap native scan only.
     */
    fun guard(ctx: Context, deep: Boolean = false) {
        if (BuildConfig.DEBUG) return // debug builds: debugger / emulator must keep working
        if (!nativeLoaded) trip(ctx) // libkc.so stripped from a release APK = tampered
        N.c(ctx.applicationContext) // wipes + kills inside native on detection
        if (deep && (hookFrameworkLoaded() || fridaPresent() || Debug.isDebuggerConnected())) trip(ctx)
    }

    // Same response as iOS: drop the session (prefs, cookies, WebView storage, DBs, cache), then die.
    private fun trip(ctx: Context) {
        runCatching { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).clearApplicationUserData() }
        Process.killProcess(Process.myPid())
        exitProcess(0)
    }

    /** Native watchdog, every 1 s: Frida/hooks always (wipe + kill); root too in ROOT_CHECK builds (silent kill). */
    @Synchronized
    fun ensureWatchdog(ctx: Context): Boolean =
        BuildConfig.DEBUG || (nativeLoaded && runCatching {
            // Obfuscated security classes: the native watchdog kills the app if any of their methods gets hooked.
            N.b(ctx.applicationContext, BuildConfig.ROOT_CHECK,
                arrayOf(EnvGuard::class.java, PinGuard::class.java, BootState::class.java))
        }.getOrDefault(false))

    // Allow scheduling jitter when Android unfreezes a background process.
    @Volatile private var foregroundSince: Long? = null

    fun setForeground(active: Boolean) {
        foregroundSince = if (active) android.os.SystemClock.uptimeMillis() else null
    }

    internal fun recentPass(now: Long, since: Long, completed: Long): Boolean {
        if (completed < 0 || completed > now || since > now) return false
        return now - since < 5000L || (completed > 0 && now - completed < 5000L)
    }

    fun requireLiveMonitor() {
        if (BuildConfig.DEBUG) return
        val since = foregroundSince ?: return
        val completed = runCatching { N.lastPass() }.getOrElse { closeProcess() }
        if (!recentPass(android.os.SystemClock.uptimeMillis(), since, completed)) closeProcess()
    }

    fun allowProtectedAccess(ctx: Context): Boolean {
        if (BuildConfig.DEBUG) return true
        requireLiveMonitor()
        val allowed = nativeLoaded && bootVerdict == BootState.Verdict.VERIFIED_BOOT && runCatching {
            guard(ctx)
            N.d(BuildConfig.ROOT_CHECK)
        }.getOrDefault(false)
        if (!allowed) closeProcess()
        return true
    }

    // Callable from WebView, service worker and OkHttp threads. Do not erase user data
    // on a certificate failure: an expired server certificate can cause the same signal.
    fun closeProcess(): Nothing {
        Process.killProcess(Process.myPid())
        exitProcess(1)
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
