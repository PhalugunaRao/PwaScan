// Native root / hook / Frida checks (second layer after RootBeer + EnvGuard Kotlin checks).
// Why native: Frida/Xposed Java hooks (the usual bypass scripts) can't patch this code.
// - Raw syscalls on arm64 (svc #0), so hooks on libc open/read/access don't blind the checks.
// - All strings XOR-encoded at compile time, so `strings libkc.so` reveals nothing to search for.
// - JNI methods registered in JNI_OnLoad (no Java_com_... exported symbols to find).
// - Watchdog starts itself in JNI_OnLoad (release), not from Java; re-checks every 1 s. Frida/hook hit: end session (WebView data + cache) + kill. Root hit: silent kill.
// - Frida/hook checks run in every release build, independent of ROOT_CHECK (mirrors iOS).
// ponytail: still bypassable by a determined reverser (patch the .so / hook svc). Real fix = Play Integrity on backend.
#include <jni.h>
#include <fcntl.h>
#include <unistd.h>
#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <pthread.h>
#include <dlfcn.h>
#include <time.h>
#include <initializer_list>
#include <sys/syscall.h>
#include <sys/socket.h>
#include <sys/system_properties.h>
#include <netinet/in.h>
#include <arpa/inet.h>

namespace {

constexpr char key(size_t i) { return static_cast<char>(0x5A + i * 7); }

template <size_t N>
struct XS {
    char d[N];
    constexpr XS(const char (&s)[N]) : d{} {
        for (size_t i = 0; i < N; i++) d[i] = static_cast<char>(s[i] ^ key(i));
    }
    void dec(char *o) const {
        const volatile char *p = d;  // volatile: stop the compiler folding plaintext back in
        for (size_t i = 0; i < N; i++) o[i] = static_cast<char>(p[i] ^ key(i));
    }
};

#define DEC(var, lit)                                  \
    static constexpr XS<sizeof(lit)> var##_e(lit);     \
    char var[sizeof(lit)];                             \
    var##_e.dec(var)

inline long rsys(long n, long a = 0, long b = 0, long c = 0, long d = 0) {
#if defined(__aarch64__)
    register long x8 __asm__("x8") = n;
    register long x0 __asm__("x0") = a;
    register long x1 __asm__("x1") = b;
    register long x2 __asm__("x2") = c;
    register long x3 __asm__("x3") = d;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory", "cc");
    return x0;
#else
    return syscall(n, a, b, c, d);
#endif
}

int r_open(const char *p, int flags = O_RDONLY) {
    return static_cast<int>(rsys(__NR_openat, AT_FDCWD, reinterpret_cast<long>(p), flags | O_CLOEXEC));
}
long r_read(int fd, void *b, size_t n) { return rsys(__NR_read, fd, reinterpret_cast<long>(b), static_cast<long>(n)); }
void r_close(int fd) { rsys(__NR_close, fd); }
bool r_exists(const char *p) { return rsys(__NR_faccessat, AT_FDCWD, reinterpret_cast<long>(p), F_OK, 0) == 0; }

// Split "a|b|c" in place into out[]; returns count.
int split(char *s, const char **out, int max) {
    int n = 0;
    while (s && n < max) {
        out[n++] = s;
        s = strchr(s, '|');
        if (s) *s++ = 0;
    }
    return n;
}

char *slurp(const char *path) {
    int fd = r_open(path);
    if (fd < 0) return nullptr;
    size_t cap = 64 * 1024, n = 0;
    char *buf = static_cast<char *>(malloc(cap + 1));
    for (long r; buf && (r = r_read(fd, buf + n, cap - n)) > 0;) {
        n += static_cast<size_t>(r);
        if (n < cap) continue;
        if (cap >= (4u << 20)) break;  // 4 MB cap
        cap *= 2;
        char *nb = static_cast<char *>(realloc(buf, cap + 1));
        if (!nb) { free(buf); buf = nullptr; }
        buf = nb;
    }
    r_close(fd);
    if (buf) buf[n] = 0;
    return buf;
}

bool file_has_any(const char *path, char *needles) {
    char *txt = slurp(path);
    if (!txt) return false;
    const char *list[16];
    int cnt = split(needles, list, 16);
    bool hit = false;
    for (int i = 0; i < cnt && !hit; i++) hit = strstr(txt, list[i]) != nullptr;
    free(txt);
    return hit;
}

struct Dirent64 { uint64_t ino; int64_t off; unsigned short reclen; unsigned char type; char name[]; };

template <typename F>
void each_dirent(const char *dir, F f) {
    int fd = r_open(dir, O_RDONLY | O_DIRECTORY);
    if (fd < 0) return;
    alignas(8) char buf[4096];
    for (long n; (n = rsys(__NR_getdents64, fd, reinterpret_cast<long>(buf), sizeof buf)) > 0;) {
        for (long off = 0; off < n;) {
            auto *d = reinterpret_cast<Dirent64 *>(buf + off);
            if (d->name[0] != '.') f(d->name);
            off += d->reclen;
        }
    }
    r_close(fd);
}

enum : int { SU = 1, MAPS = 2, MOUNTS = 4, TRACER = 8, PORT = 16, THREADS = 32, FDS = 64, INLINE_HOOK = 128, PROPS = 256 };

int su_binaries() {
    DEC(paths, "/system/bin/su|/system/xbin/su|/sbin/su|/system/su|/system/bin/.ext/su|/system/usr/we-need-root/su|"
               "/data/local/su|/data/local/bin/su|/data/local/xbin/su|/su/bin/su|/cache/su|/dev/su|"
               "/system/bin/magisk|/sbin/magisk|/debug_ramdisk/magisk|/system/app/Superuser.apk");
    const char *list[24];
    int cnt = split(paths, list, 24);
    for (int i = 0; i < cnt; i++) if (r_exists(list[i])) return SU;
    return 0;
}

int hook_maps() {
    DEC(maps, "/proc/self/maps");
    DEC(mapN, "frida|gum-js|gadget|substrate|XposedBridge|lspd|edxp");
    return file_has_any(maps, mapN) ? MAPS : 0;
}

int root_mounts() {
    DEC(mounts, "/proc/self/mounts");
    DEC(mntN, "magisk|kernelsu|apatch|/sbin/.core|core/mirror");
    return file_has_any(mounts, mntN) ? MOUNTS : 0;
}

int tracer() {
    DEC(path, "/proc/self/status");
    DEC(tag, "TracerPid:");
    char *txt = slurp(path);
    if (!txt) return 0;
    char *p = strstr(txt, tag);
    int pid = p ? atoi(p + sizeof(tag) - 1) : 0;
    free(txt);
    return pid != 0 ? TRACER : 0;
}

int frida_port() {
    for (int port : {27042, 27043}) {
        int s = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
        if (s < 0) continue;
        sockaddr_in a{};
        a.sin_family = AF_INET;
        a.sin_port = htons(static_cast<uint16_t>(port));
        a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        int r = connect(s, reinterpret_cast<sockaddr *>(&a), sizeof a);
        close(s);
        if (r == 0) return PORT;
    }
    return 0;
}

int frida_threads() {
    DEC(task, "/proc/self/task");
    DEC(names, "gum-js-loop|gmain|gdbus|pool-frida|linjector");
    const char *list[8];
    int cnt = split(names, list, 8);
    bool hit = false;
    each_dirent(task, [&](const char *tid) {
        char path[96], comm[32] = {0};
        snprintf(path, sizeof path, "%s/%s/comm", task, tid);
        int fd = r_open(path);
        if (fd < 0) return;
        long r = r_read(fd, comm, sizeof comm - 1);
        r_close(fd);
        if (r > 0 && comm[r - 1] == '\n') comm[r - 1] = 0;
        for (int i = 0; i < cnt; i++) if (strncmp(comm, list[i], strlen(list[i])) == 0) hit = true;
    });
    return hit ? THREADS : 0;
}

int frida_fds() {
    DEC(fdDir, "/proc/self/fd");
    DEC(needles, "linjector|frida|gum-js");
    const char *list[4];
    int cnt = split(needles, list, 4);
    bool hit = false;
    each_dirent(fdDir, [&](const char *fd) {
        char path[64], target[256];
        snprintf(path, sizeof path, "%s/%s", fdDir, fd);
        long r = rsys(__NR_readlinkat, AT_FDCWD, reinterpret_cast<long>(path), reinterpret_cast<long>(target), sizeof target - 1);
        if (r <= 0) return;
        target[r] = 0;
        for (int i = 0; i < cnt; i++) if (strstr(target, list[i])) hit = true;
    });
    return hit ? FDS : 0;
}

// Frida Interceptor / Dobby on arm64 overwrite a function's start with
// `ldr x16|x17, #8 ; br x16|x17`. Look for it at offset 0 or 4 (after a BTI landing pad).
int inline_hooks() {
#if defined(__aarch64__)
    DEC(lib, "libc.so");
    DEC(fns, "open|openat|read|fopen|strstr|connect|access|ptrace|stat|readlinkat|__system_property_get");
    void *h = dlopen(lib, RTLD_NOW | RTLD_NOLOAD);
    if (!h) return 0;
    const char *list[16];
    int cnt = split(fns, list, 16);
    bool hit = false;
    for (int i = 0; i < cnt && !hit; i++) {
        auto *p = static_cast<const uint32_t *>(dlsym(h, list[i]));
        if (!p) continue;
        for (int k = 0; k < 2; k++) {
            bool ldr = p[k] == 0x58000050u || p[k] == 0x58000051u;
            bool br = p[k + 1] == 0xd61f0200u || p[k + 1] == 0xd61f0220u;
            if (ldr && br) hit = true;
        }
    }
    dlclose(h);
    return hit ? INLINE_HOOK : 0;
#else
    return 0;
#endif
}

int dangerous_props() {
    DEC(dbg, "ro.debuggable");
    DEC(sec, "ro.secure");
    char v[PROP_VALUE_MAX] = {0};
    if (__system_property_get(dbg, v) > 0 && v[0] == '1') return PROPS;
    if (__system_property_get(sec, v) > 0 && v[0] == '0') return PROPS;
    return 0;
}

// Instrumentation only (Frida, hooks, debugger). Runs in every release build, root check on or off,
// because pinning means nothing once a hook framework is inside the process.
int instr() {
    return hook_maps() | tracer() | frida_port() | frida_threads() | frida_fds() | inline_hooks();
}

int root_signals() { return su_binaries() | root_mounts() | dangerous_props(); }
int scan() { return root_signals() | instr(); }

bool jni_failed(JNIEnv *env) {
    if (!env->ExceptionCheck()) return false;
    env->ExceptionClear();
    return true;
}

// Delete a file or directory tree under dirfd with raw syscalls only (no libc/Java call to hook).
void rm_tree(int dirfd, const char *name, int depth) {
    if (depth > 24 || rsys(__NR_unlinkat, dirfd, reinterpret_cast<long>(name), 0) == 0) return;
    int fd = static_cast<int>(rsys(__NR_openat, dirfd, reinterpret_cast<long>(name),
                                   O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC));
    if (fd < 0) return;
    alignas(8) char buf[2048];
    for (long n; (n = rsys(__NR_getdents64, fd, reinterpret_cast<long>(buf), sizeof buf)) > 0;) {
        for (long off = 0; off < n;) {
            auto *d = reinterpret_cast<Dirent64 *>(buf + off);
            off += d->reclen;
            if (strcmp(d->name, ".") != 0 && strcmp(d->name, "..") != 0) rm_tree(fd, d->name, depth + 1);
        }
    }
    r_close(fd);
    rsys(__NR_unlinkat, dirfd, reinterpret_cast<long>(name), AT_REMOVEDIR);
}

// End the signed-in session without erasing the rest of the app's data: the PWA login lives in the
// WebView profile (cookies, localStorage, IndexedDB, service worker) and its HTTP cache.
// Data dir = /data/user/<uid / 100000>/<package>, so work profiles and secondary users are covered.
[[noreturn]] void trip() {
    DEC(cmdline, "/proc/self/cmdline");
    DEC(fmt, "/data/user/%ld/%s");
    DEC(web, "app_webview");
    DEC(cache, "cache");
    DEC(incident, "kc_incident");  // same name as INCIDENT in EnvGuard.kt
    char pkg[128] = {0};
    int fd = r_open(cmdline);
    if (fd >= 0) {
        r_read(fd, pkg, sizeof pkg - 1);
        r_close(fd);
    }
    if (pkg[0] && !strchr(pkg, ':')) {  // main process only
        char dir[192];
        snprintf(dir, sizeof dir, fmt, rsys(__NR_getuid) / 100000, pkg);
        int dfd = r_open(dir, O_RDONLY | O_DIRECTORY);
        if (dfd >= 0) {
            // Marker first: if the kill cuts the wipe short, the next launch finishes it.
            int mfd = static_cast<int>(rsys(__NR_openat, dfd, reinterpret_cast<long>(incident),
                                            O_CREAT | O_WRONLY | O_CLOEXEC, 0600));
            if (mfd >= 0) r_close(mfd);
            rm_tree(dfd, web, 0);
            rm_tree(dfd, cache, 0);
            r_close(dfd);
        }
    }
    rsys(__NR_exit_group, 0);
    __builtin_unreachable();
}

// Set per build type from Gradle (app/build.gradle.kts). Debug builds: KC_ENFORCE 0, so a debugger or
// emulator never trips the self-started watchdog. KC_ROOT 0 only in -ProotOff VAPT builds.
#ifndef KC_ENFORCE
#define KC_ENFORCE 0
#endif
#ifndef KC_ROOT
#define KC_ROOT 1
#endif

JavaVM *g_vm = nullptr;
const bool g_full = KC_ROOT; // compile-time: no Java call can switch root checks off

long now_ms() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec * 1000L + ts.tv_nsec / 1000000L;
}

// Frida's Java bridge (and similar) turns a hooked Java method into a native one: ART sets the
// NATIVE access flag on it. None of our security classes declares a native method, so any method
// reporting NATIVE there has been hooked. Classes: kept-name ones from JNI_OnLoad, obfuscated ones from N.b().
constexpr int kMaxWatched = 16;
jobject g_watched[kMaxWatched];
int g_nwatched = 0;
pthread_mutex_t g_watch_lock = PTHREAD_MUTEX_INITIALIZER;
jmethodID g_getMethods = nullptr;  // Class.getDeclaredMethods()
jmethodID g_getMods = nullptr;     // Method.getModifiers()

void watch_class(JNIEnv *env, jobject cls) {
    if (!cls) return;
    pthread_mutex_lock(&g_watch_lock);
    bool dup = false;
    for (int i = 0; i < g_nwatched; i++) dup = dup || env->IsSameObject(g_watched[i], cls);
    if (!dup && g_nwatched < kMaxWatched) g_watched[g_nwatched++] = env->NewGlobalRef(cls);
    pthread_mutex_unlock(&g_watch_lock);
}

bool java_hooked(JNIEnv *env) {
    if (!env || !g_getMethods || !g_getMods) return false;
    pthread_mutex_lock(&g_watch_lock);
    int n = g_nwatched;
    pthread_mutex_unlock(&g_watch_lock);
    bool hit = false;
    for (int i = 0; i < n && !hit; i++) {
        auto arr = static_cast<jobjectArray>(env->CallObjectMethod(g_watched[i], g_getMethods));
        if (jni_failed(env) || !arr) continue;
        jsize len = env->GetArrayLength(arr);
        for (jsize k = 0; k < len && !hit; k++) {
            jobject m = env->GetObjectArrayElement(arr, k);
            jint mods = env->CallIntMethod(m, g_getMods);
            if (!jni_failed(env) && (mods & 0x0100)) hit = true;  // ACC_NATIVE
            env->DeleteLocalRef(m);
        }
        env->DeleteLocalRef(arr);
    }
    return hit;
}

// CLOCK_MONOTONIC matches Android SystemClock.uptimeMillis (excludes deep sleep).
// Zero means no completed check. Publish only after the full pass succeeds.
alignas(8) int64_t last_pass = 0;
jlong JNICALL last_completed_pass(JNIEnv *, jclass) {
    return __atomic_load_n(&last_pass, __ATOMIC_ACQUIRE);
}

void *watchdog(void *) {
    JNIEnv *env = nullptr;
    if (g_vm->AttachCurrentThreadAsDaemon(&env, nullptr) != JNI_OK || !env) return nullptr;
    for (;;) {
        timespec ts{1, 0};  // 1 s, same cadence as iOS
        rsys(__NR_nanosleep, reinterpret_cast<long>(&ts), 0);
        if (instr() || java_hooked(env)) trip();  // Frida/hook: end session + kill
        if (g_full && root_signals()) trip();  // root found later: end session + kill, same as at launch
        timespec completed{};
        if (clock_gettime(CLOCK_MONOTONIC, &completed) == 0) {
            const int64_t ms = int64_t(completed.tv_sec) * 1000 + completed.tv_nsec / 1000000;
            __atomic_store_n(&last_pass, ms, __ATOMIC_RELEASE);
        }
    }
    return nullptr;
}

jint JNICALL n_scan(JNIEnv *, jclass) { return scan(); }

bool started = false;

// Idempotent. In release builds JNI_OnLoad calls this, so the watchdog runs before any Java
// security code and hooking N.b() no longer keeps it from starting (VAPT retest F-1 root cause c).
bool start_watchdog() {
    static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
    pthread_mutex_lock(&lock);
    if (!started) {
        pthread_t thread;
        if (pthread_create(&thread, nullptr, watchdog, nullptr) == 0) {
            pthread_detach(thread);
            __atomic_store_n(&started, true, __ATOMIC_RELEASE);
        }
    }
    pthread_mutex_unlock(&lock);
    return __atomic_load_n(&started, __ATOMIC_ACQUIRE);
}

// Java side only hands over the classes to watch; it cannot stop or weaken the watchdog.
jboolean JNICALL n_start(JNIEnv *env, jclass, jobject, jboolean full, jobjectArray classes) {
    if (full && root_signals()) return JNI_FALSE;
    for (jsize i = 0, n = classes ? env->GetArrayLength(classes) : 0; i < n; i++) {
        jobject c = env->GetObjectArrayElement(classes, i);
        watch_class(env, c);
        env->DeleteLocalRef(c);
    }
    return start_watchdog() && g_full == (full == JNI_TRUE);
}

// Do not reuse a prior root verdict for protected requests.
jboolean JNICALL n_allowed(JNIEnv *, jclass, jboolean full) {
    if (!__atomic_load_n(&started, __ATOMIC_ACQUIRE) || g_full != (full == JNI_TRUE)) return JNI_FALSE;
    return !g_full || root_signals() == 0;
}

// Per-request guard: end session + kill inline on detection, return nothing (no boolean for a hook to flip).
// Throttled to one scan a second; the scan walks /proc so running it on every asset would cost.
void JNICALL n_guard(JNIEnv *env, jclass, jobject) {
    static long last = 0;
    long t = now_ms();
    if (t - __atomic_load_n(&last, __ATOMIC_RELAXED) < 1000) return;
    __atomic_store_n(&last, t, __ATOMIC_RELAXED);
    if (instr() || java_hooked(env)) trip();
}

#ifndef KC_URL
#error "KC_URL (PWA start URL) must be set from app/build.gradle.kts"
#endif

// Keystream shared with EnvGuard.mask() in Kotlin: keep both identical (EnvGuardMaskTest pins a vector).
// ponytail: SplitMix64, obfuscation-grade, not crypto (the seed is in the DEX too). It only forces a
// forged libkc to reimplement this instead of returning a constant. Real fix: server-verified attestation.
constexpr uint64_t kMaskSeed = 0x2F6A9C13D5E7B481ull;
uint64_t mix64(uint64_t z) {
    z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
    z = (z ^ (z >> 27)) * 0x94D049BB133111EBull;
    return z ^ (z >> 31);
}

// The PWA start URL exists only here (XOR-encoded) and leaves masked with the caller's fresh nonce,
// and only when the checks pass. Skipped / stubbed natives (the VAPT bypass) cannot hand Java a URL
// that unmasks to an ekincare https address, so the app has nothing to load.
jbyteArray JNICALL n_url(JNIEnv *env, jclass, jbyteArray nonce) {
    DEC(url, KC_URL);
    const jsize n = static_cast<jsize>(strlen(url));
    bool clean = nonce && env->GetArrayLength(nonce) >= 16;
#if KC_ENFORCE
    clean = clean && __atomic_load_n(&started, __ATOMIC_ACQUIRE) && !instr() && !java_hooked(env) &&
            !(g_full && root_signals());
#endif
    uint8_t out[256] = {0};
    if (n > static_cast<jsize>(sizeof out)) return nullptr;
    if (clean) {
        jbyte nb[64];
        jsize nl = env->GetArrayLength(nonce);
        if (nl > 64) nl = 64;
        env->GetByteArrayRegion(nonce, 0, nl, nb);
        uint64_t s = kMaskSeed;
        for (jsize i = 0; i < nl; i++) s = mix64(s ^ static_cast<uint8_t>(nb[i]));
        for (jsize i = 0; i < n; i++) {
            s += 0x9E3779B97F4A7C15ull;
            out[i] = static_cast<uint8_t>(url[i] ^ static_cast<uint8_t>(mix64(s)));
        }
    } else {
        rsys(__NR_getrandom, reinterpret_cast<long>(out), n, 0);  // same length, never a URL
    }
    memset(url, 0, sizeof url);
    jbyteArray r = env->NewByteArray(n);
    if (r) env->SetByteArrayRegion(r, 0, n, reinterpret_cast<const jbyte *>(out));
    return r;
}

}  // namespace

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    g_vm = vm;
    DEC(cls, "com/ekincare/sec/N");
    DEC(m1, "a");
    DEC(m2, "b");
    DEC(m3, "c");
    DEC(m4, "d");
    DEC(m5, "lastPass");
    DEC(s5, "()J");
    DEC(m6, "e");
    DEC(s6, "([B)[B");
    DEC(s4, "(Z)Z");
    DEC(s1, "()I");
    DEC(s2, "(Landroid/content/Context;Z[Ljava/lang/Class;)Z");
    DEC(s3, "(Landroid/content/Context;)V");
    jclass c = env->FindClass(cls);
    if (!c) return JNI_ERR;
    JNINativeMethod ms[] = {{m1, s1, reinterpret_cast<void *>(n_scan)},
                            {m2, s2, reinterpret_cast<void *>(n_start)},
                            {m3, s3, reinterpret_cast<void *>(n_guard)},
                            {m4, s4, reinterpret_cast<void *>(n_allowed)},
                            {m5, s5, reinterpret_cast<void *>(last_completed_pass)},
                            {m6, s6, reinterpret_cast<void *>(n_url)}};
    // One at a time: if R8 ever strips an unused native from N, only that method is missing.
    // Registering all at once would fail the whole library, and EnvGuard treats a library that
    // fails to load as tampering (wipe + kill) - that killed the VAPT build on a clean phone.
    int registered = 0;
    for (auto &m : ms) {
        if (env->RegisterNatives(c, &m, 1) == 0) registered++;
        else jni_failed(env);
    }
    if (registered == 0) return JNI_ERR;
    {
        DEC(clsC, "java/lang/Class");
        DEC(gdm, "getDeclaredMethods");
        DEC(gdmS, "()[Ljava/lang/reflect/Method;");
        DEC(clsM, "java/lang/reflect/Method");
        DEC(gm, "getModifiers");
        DEC(gmS, "()I");
        g_getMethods = env->GetMethodID(env->FindClass(clsC), gdm, gdmS);
        g_getMods = env->GetMethodID(env->FindClass(clsM), gm, gmS);
        jni_failed(env);
        // Names kept by Android/ProGuard (activity, utils package); obfuscated ones arrive through N.b().
        DEC(w1, "com/ekincare/PwaWebViewActivity");
        DEC(w2, "com/ekincare/utils/ReusableWebViewClient");
        DEC(w3, "com/ekincare/utils/TrustedPwa");
        for (const char *name : {static_cast<const char *>(w1), static_cast<const char *>(w2), static_cast<const char *>(w3)}) {
            jclass k = env->FindClass(name);
            if (!jni_failed(env) && k) watch_class(env, k);
        }
    }
#if KC_ENFORCE
    // Check at library load, before any Activity or Java check: Frida already inside = die now.
    if (instr()) trip();
    start_watchdog();
#endif
    return JNI_VERSION_1_6;
}
