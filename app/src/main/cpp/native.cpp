// Native root / hook / Frida checks (second layer after RootBeer + EnvGuard Kotlin checks).
// Why native: Frida/Xposed Java hooks (the usual bypass scripts) can't patch this code.
// - Raw syscalls on arm64 (svc #0), so hooks on libc open/read/access don't blind the checks.
// - All strings XOR-encoded at compile time, so `strings libkc.so` reveals nothing to search for.
// - JNI methods registered in JNI_OnLoad (no Java_com_... exported symbols to find).
// - Watchdog thread re-checks every 5 s and kills the process silently (no alert = no hint which check fired).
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

int maps_and_mounts() {
    DEC(maps, "/proc/self/maps");
    DEC(mapN, "frida|gum-js|gadget|substrate|XposedBridge|lspd|edxp");
    DEC(mounts, "/proc/self/mounts");
    DEC(mntN, "magisk|kernelsu|apatch|/sbin/.core|core/mirror");
    return (file_has_any(maps, mapN) ? MAPS : 0) | (file_has_any(mounts, mntN) ? MOUNTS : 0);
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

int scan() {
    return su_binaries() | maps_and_mounts() | tracer() | frida_port() | frida_threads() | frida_fds() |
           inline_hooks() | dangerous_props();
}

void *watchdog(void *) {
    for (;;) {
        timespec ts{5, 0};
        rsys(__NR_nanosleep, reinterpret_cast<long>(&ts), 0);
        if (scan()) rsys(__NR_exit_group, 0);
    }
    return nullptr;
}

jint JNICALL n_scan(JNIEnv *, jclass) { return scan(); }

void JNICALL n_start(JNIEnv *, jclass) {
    static pthread_once_t once = PTHREAD_ONCE_INIT;
    pthread_once(&once, [] {
        pthread_t t;
        if (pthread_create(&t, nullptr, watchdog, nullptr) == 0) pthread_detach(t);
    });
}

}  // namespace

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    DEC(cls, "com/ekincare/sec/N");
    DEC(m1, "a");
    DEC(m2, "b");
    DEC(s1, "()I");
    DEC(s2, "()V");
    jclass c = env->FindClass(cls);
    if (!c) return JNI_ERR;
    JNINativeMethod ms[] = {{m1, s1, reinterpret_cast<void *>(n_scan)}, {m2, s2, reinterpret_cast<void *>(n_start)}};
    if (env->RegisterNatives(c, ms, 2) != 0) return JNI_ERR;
    return JNI_VERSION_1_6;
}
