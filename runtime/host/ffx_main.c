/* ffx_main.c - the host for the lifted FINAL FANTASY X/X-2 HD Remaster exes.
 *
 * The game files are the user's own Steam or GOG copy (never in a build). Guest drive C: is the
 * game folder, and the game runs from C:\FFX.exe (or FFX-2.exe) on pcrecomp's win32hle
 * (the Win32 layer on SDL2).
 *
 * Two builds: the Windows x86_64 test host (tools/build_win.py) and the Android app for the
 * Thor (tools/build_android.sh, libffx.so started by SDL's activity). An import nothing
 * answers stops the run naming itself.
 *
 * Usage: ffx-host <game folder> [FFX.exe|FFX-2.exe|FFX&X-2_Will.exe]
 * Android: the game folder is the app's external files folder (FFX_DIR overrides it); the
 * app's arguments are the exe, then KEY=VALUE settings (FFX_ ones are set). The log goes
 * to ffx.log there.
 * ffx.env in the game folder: KEY=VALUE lines (the runtime's HLE_*TRACE switches,
 * FFX_WATCH=1 for a 2-second "where is it" line).
 */
#define SDL_MAIN_HANDLED
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <unistd.h>
#include <SDL2/SDL.h>
#include "win32hle.h"
#include "host.h"
#include "ffx_modules.h"

void ffx_steam_register(void);   /* ffx_steam.c */
void ffx_wide_register(void);    /* ffx_wide.c */
void ffx_kernel32_register(void);   /* ffx_kernel32.c */
void ffx_locale_register(void);     /* ffx_locale.c */
void ffx_shell_register(void);      /* ffx_shell.c */
void ffx_user32_register(void);     /* ffx_user32.c */
void ffx_d3d11_register(void);      /* d3d11/d3d11_device.c */
void ffx_dinput8_register(void);    /* ffx_dinput8.c */
void ffx_crypt_register(void);      /* ffx_crypt.c */
void ffx_xinput_register(void);     /* ffx_xinput.c */
void ffx_files_register(void);      /* ffx_files.c */
void ffx_movie_patch(uint32_t base, uint32_t span);   /* ffx_movie.c */
void ffx_sample_start(void);                         /* ffx_perf.c */
void ffx_crypt_selftest(void);
#ifdef _WIN32
#include <fcntl.h>
#endif

#include "ffx_addr.h"

static char g_dir[1024];
const char *ffx_dir(void) { return g_dir; }   /* the game folder */
static char g_exe[64] = "FFX.exe";
/* the game being run (FFX.exe or FFX-2.exe): names its files kept between runs (d3d11_draw.c) */
const char *ffx_game_exe(void) { return g_exe; }
static int  g_rc;

#ifdef _WIN32
#include <windows.h>
static HANDLE g_game_th;
#endif
void ffx_perf_game_thread(void);                          /* ffx_perf.c */
void ffx_watch_start(void);                               /* ffx_watch.c */
static void *game_thread(void *arg) {
    (void)arg;
    ffx_perf_game_thread();
#ifdef _WIN32
    g_game_th = OpenThread(THREAD_ALL_ACCESS, FALSE, GetCurrentThreadId());
#endif
    char exe[1100], cmd[200];
    snprintf(exe, sizeof exe, "%s/%s", g_dir, g_exe);
    const char *args = getenv("FFX_ARGS");
    snprintf(cmd, sizeof cmd, "C:\\%s%s%s", g_exe, args ? " " : "", args ? args : "");
    ffx_modules_register();
    ffx_steam_register();
    ffx_wide_register();
    ffx_kernel32_register();
    ffx_locale_register();
    ffx_shell_register();
    ffx_user32_register();
    ffx_d3d11_register();
    ffx_dinput8_register();
    ffx_crypt_register();
    ffx_xinput_register();
    ffx_files_register();
    if (getenv("FFX_CRYPT_SELFTEST")) ffx_crypt_selftest();
    recomp_host_init();
    /* The window, made for Vulkan: the D3D11 layer draws into it (d3d11/vk.c). The game's own
     * window calls (CreateWindowExA) stand for this one. */
    hle_screen_gl = 2;
    if (hle_screen_open("FINAL FANTASY X/X-2 HD Remaster", getenv("FFX_FULLSCREEN") != NULL, getenv("FFX_HEADLESS") != NULL)) {
        fprintf(stderr, "[ffx] no window\n"); g_rc = 3; return NULL;
    }
    if (!ffx_release_check(exe, g_exe)) { fprintf(stderr, "[ffx] not started: %s\n", exe); g_rc = 4; return NULL; }
    hle_set_drive('c', g_dir);
    hle_set_command_line(cmd);
    /* the exe and the DLLs of its own that are lifted, each bound to the others and to
     * win32hle's shims (an import nothing answers stops the run, naming itself) */
    if (ffx_modules_boot(g_dir, exe)) { fprintf(stderr, "[ffx] boot failed: %s\n", exe); g_rc = 2; return NULL; }
    { uint32_t b, n; ffx_modules_exe(&b, &n); ffx_movie_patch(b, n); }   /* movies: native VP8 */
    ffx_sample_start();
    ffx_watch_start();
    fprintf(stderr, "[ffx] booted %s, entry %08X\n", exe, ffx_modules_entry());
    g_rc = (int)ffx_modules_run();
    fprintf(stderr, "[ffx] game returned %d\n", g_rc);
    return NULL;
}

#ifdef _WIN32
/* A crash in host code (the layer, SDL, a driver): the faulting address and the call stack as
 * addresses in ffx-host.exe, for addr2line (tools/crash.sh). */
#include <windows.h>
#include <dbghelp.h>
static LONG WINAPI on_crash(EXCEPTION_POINTERS *ep) {
    CONTEXT ctx = *ep->ContextRecord;
    HMODULE exe = GetModuleHandleA(NULL);
    fprintf(stderr, "[crash] exception 0x%08lX at %p (ffx-host.exe+0x%llx), reading %p\n",
            ep->ExceptionRecord->ExceptionCode, ep->ExceptionRecord->ExceptionAddress,
            (unsigned long long)((uintptr_t)ep->ExceptionRecord->ExceptionAddress - (uintptr_t)exe),
            ep->ExceptionRecord->NumberParameters > 1 ? (void *)ep->ExceptionRecord->ExceptionInformation[1] : NULL);
    fprintf(stderr, "[crash] guest: import %s, func %06X, esp %08X\n", g_cur_import ? g_cur_import : "-", g_cur_func, g_esp);
    if (ep->ExceptionRecord->NumberParameters > 1) {
        uintptr_t a = (uintptr_t)ep->ExceptionRecord->ExceptionInformation[1], b = (uintptr_t)g_mem_base;
        if (a >= b && a - b < 0x100000000ull) fprintf(stderr, "[crash] that is guest VA %08llX (%s)\n", (unsigned long long)(a - b),
                                                      ep->ExceptionRecord->ExceptionInformation[0] ? "writing" : "reading");
    }
    fprintf(stderr, "[crash] eax %08X ebx %08X ecx %08X edx %08X esi %08X edi %08X ebp %08X\n",
            g_eax, g_ebx, g_ecx, g_edx, g_esi, g_edi, g_ebp);
    if (getenv("FFX_CRASH_DUMP")) {                       /* FFX_CRASH_DUMP=reg+off,len: guest bytes there */
        char r[8]; unsigned off = 0, len = 64;
        if (sscanf(getenv("FFX_CRASH_DUMP"), "%3[a-z]+%x,%x", r, &off, &len) >= 1) {
            uint32_t base = !strcmp(r, "edi") ? g_edi : !strcmp(r, "esi") ? g_esi : !strcmp(r, "ebx") ? g_ebx : !strcmp(r, "ebp") ? g_ebp : !strcmp(r, "esp") ? g_esp : g_ecx;
            for (unsigned i = 0; i < len; i += 16) {
                fprintf(stderr, "[crash] %08X:", base + off + i);
                for (unsigned j = 0; j < 16; j += 4) fprintf(stderr, " %08X", MEM32(base + off + i + j));
                fprintf(stderr, "\n");
            }
        }
    }
    HANDLE proc = GetCurrentProcess(), th = GetCurrentThread();
    SymInitialize(proc, NULL, TRUE);
    STACKFRAME64 f = { 0 };
    f.AddrPC.Offset = ctx.Rip, f.AddrPC.Mode = AddrModeFlat;
    f.AddrFrame.Offset = ctx.Rbp, f.AddrFrame.Mode = AddrModeFlat;
    f.AddrStack.Offset = ctx.Rsp, f.AddrStack.Mode = AddrModeFlat;
    for (int i = 0; i < 32 && StackWalk64(IMAGE_FILE_MACHINE_AMD64, proc, th, &f, &ctx, NULL,
                                          SymFunctionTableAccess64, SymGetModuleBase64, NULL); i++) {
        DWORD64 base = SymGetModuleBase64(proc, f.AddrPC.Offset);
        char name[MAX_PATH] = "?";
        if (base) GetModuleFileNameA((HMODULE)(uintptr_t)base, name, sizeof name);
        const char *b = strrchr(name, '\\');
        fprintf(stderr, "[crash]   %s+0x%llx\n", b ? b + 1 : name, (unsigned long long)(f.AddrPC.Offset - base));
    }
    fflush(stderr);
    return EXCEPTION_EXECUTE_HANDLER;
}
#endif

#ifdef __ANDROID__
/* A crash on the device: the signal, the faulting address, the guest's state and the host
 * stack as library+offset (for llvm-addr2line on build/jniLibs/arm64-v8a/libffx.so). */
#include <android/log.h>
#include <dlfcn.h>
#include <signal.h>
#include <unwind.h>
typedef struct { int n; } bt_state;
static _Unwind_Reason_Code bt_one(struct _Unwind_Context *c, void *arg) {
    bt_state *st = arg;
    uintptr_t pc = _Unwind_GetIP(c);
    if (!pc || st->n++ >= 32) return _URC_END_OF_STACK;
    Dl_info di;
    if (dladdr((void *)pc, &di) && di.dli_fname) {
        const char *b = strrchr(di.dli_fname, '/');
        fprintf(stderr, "[crash]   %s+0x%llx %s\n", b ? b + 1 : di.dli_fname,
                (unsigned long long)(pc - (uintptr_t)di.dli_fbase), di.dli_sname ? di.dli_sname : "");
    } else fprintf(stderr, "[crash]   %p\n", (void *)pc);
    return _URC_NO_REASON;
}
static void on_signal(int sig, siginfo_t *si, void *uc) {
    (void)uc;
    uintptr_t a = (uintptr_t)si->si_addr, b = (uintptr_t)g_mem_base;
    fprintf(stderr, "[crash] signal %d at address %p\n", sig, si->si_addr);
    if (a >= b && a - b < 0x100000000ull) fprintf(stderr, "[crash] that is guest VA %08llX\n", (unsigned long long)(a - b));
    fprintf(stderr, "[crash] guest: import %s, func %06X, esp %08X\n", g_cur_import ? g_cur_import : "-", g_cur_func, g_esp);
    fprintf(stderr, "[crash] eax %08X ebx %08X ecx %08X edx %08X esi %08X edi %08X ebp %08X\n",
            g_eax, g_ebx, g_ecx, g_edx, g_esi, g_edi, g_ebp);
    if (getenv("FFX_BATTLE") && ffx_is_ffx()) {   /* test battles: FFX's list of waiting sounds (ffx-rust: g_OpOef2SoundCueRing) */
        unsigned h = MEM16(0x023C3640u), n = MEM16(0x023C3642u);
        fprintf(stderr, "[crash] sounds: first %u, %u waiting, state %u\n", h, n, MEM8(0x023C3644u));
        for (unsigned k = 0; k < 32; k++) {
            uint32_t c = MEM32(0x023C3540u + 4 * k), q = c >= 0x10000u && c < 0xC0000000u ? c : 0;
            if (q) fprintf(stderr, "[crash]   %u: %08X arg %X = %08X %08X %08X %08X %08X %08X %08X %08X\n", k, c, MEM32(0x023C35C0u + 4 * k),
                    MEM32(q - 8), MEM32(q - 4), MEM32(q), MEM32(q + 4), MEM32(q + 8), MEM32(q + 12), MEM32(q + 16), MEM32(q + 20));
        }
    }
    bt_state st = { 0 };
    _Unwind_Backtrace(bt_one, &st);
    fflush(stderr);
    __android_log_print(ANDROID_LOG_ERROR, "ffx", "crash: signal %d at %p (see ffx.log)", sig, si->si_addr);
    signal(sig, SIG_DFL);
    raise(sig);
}
static void crash_handlers(void) {
    struct sigaction sa;
    memset(&sa, 0, sizeof sa);
    sa.sa_sigaction = on_signal;
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigaction(SIGSEGV, &sa, NULL), sigaction(SIGBUS, &sa, NULL), sigaction(SIGILL, &sa, NULL);
    sigaction(SIGFPE, &sa, NULL), sigaction(SIGABRT, &sa, NULL);
}
#endif
static void load_env(void) {
    char path[1100], line[512];
    snprintf(path, sizeof path, "%s/ffx.env", g_dir);
    FILE *f = fopen(path, "r");
    if (!f) return;
    while (fgets(line, sizeof line, f)) {
        line[strcspn(line, "\r\n")] = 0;
        char *eq = strchr(line, '=');
        if (line[0] == '#' || !eq) continue;
        *eq = 0;
#ifdef _WIN32
        _putenv_s(line, eq + 1);
#else
        setenv(line, eq + 1, 1);
#endif
        fprintf(stderr, "[ffx] env %s=%s\n", line, eq + 1);
    }
    fclose(f);
}

/* FFX_WATCH=1: every 2 s, the import and game function running now (stall hunting). */
static void *watchdog(void *arg) {
    (void)arg;
    for (;;) {
        sleep(2);
        fprintf(stderr, "[watch] import %s, func %06X, esp %08X\n",
                g_cur_import ? g_cur_import : "-", g_cur_func, g_esp);
    }
    return NULL;
}

#ifdef _WIN32
/* FFX_PROF=seconds: a sampling profile of the game thread. 1000 times a second: the import
 * running now (or guest code), and the innermost frames of the game thread in this program
 * (its host side: the D3D11 layer, Vulkan, shims). Printed as [prof] lines when the time is up;
 * tools/crash.sh turns the ffx-host.exe+0x... offsets into function names. */
typedef struct { uint64_t key; uint32_t n; } prof_bin;
static void prof_add(prof_bin *t, int cap, uint64_t key) {
    uint32_t at = (uint32_t)((key * 0x9E3779B97F4A7C15ull) >> 40) & (uint32_t)(cap - 1);
    for (int i = 0; i < cap; i++, at = (at + 1) & (uint32_t)(cap - 1)) {
        if (t[at].key == key) { t[at].n++; return; }
        if (!t[at].key) { t[at].key = key, t[at].n = 1; return; }
    }
}
static int prof_cmp(const void *a, const void *b) { return (int)((const prof_bin *)b)->n - (int)((const prof_bin *)a)->n; }
static void prof_print(const char *what, prof_bin *t, int cap, uint32_t total, int names) {
    qsort(t, (size_t)cap, sizeof *t, prof_cmp);
    fprintf(stderr, "[prof] %s (of %u samples)\n", what, total);
    for (int i = 0; i < 40 && t[i].n; i++) {
        if (names == 1) fprintf(stderr, "[prof] %6.1f%%  %s\n", 100.0 * t[i].n / total, t[i].key == 1 ? "(guest code)" : (const char *)(uintptr_t)t[i].key);
        else if (names == 2 && t[i].key > 2) {
            const uint64_t *c = (const uint64_t *)(uintptr_t)t[i].key;
            fprintf(stderr, "[prof] %6.1f%%  chain ffx-host.exe+0x%llx ffx-host.exe+0x%llx ffx-host.exe+0x%llx ffx-host.exe+0x%llx\n",
                    100.0 * t[i].n / total, (unsigned long long)c[0], (unsigned long long)c[1], (unsigned long long)c[2], (unsigned long long)c[3]);
        } else fprintf(stderr, "[prof] %6.1f%%  ffx-host.exe+0x%llx\n", 100.0 * t[i].n / total, (unsigned long long)t[i].key);
    }
}
#include <tlhelp32.h>
/* one thread's innermost four frames in this program, as a chain key (0: none). The thread is
 * paused only while its registers and the top of its stack are copied: walking the stack takes
 * locks in Windows (dynamic function tables) that a paused thread may hold, so the walk runs
 * on the copy, after the thread goes on. */
#define PROF_STACK 16384
/* every sample's innermost instruction, by thread: what a thread is doing, wherever it is */
enum { RIPS = 1 << 16 };
static struct { uint64_t rip; uint32_t tid, n; } g_rips[RIPS];
static void prof_rip(uint64_t rip, uint32_t tid) {
    uint64_t h = (rip * 0x9E3779B97F4A7C15ull ^ tid) >> 48;
    for (uint32_t i = 0; i < RIPS; i++) {
        uint32_t k = (uint32_t)(h + i) & (RIPS - 1);
        if (g_rips[k].n && (g_rips[k].rip != rip || g_rips[k].tid != tid)) continue;
        g_rips[k].rip = rip, g_rips[k].tid = tid, g_rips[k].n++;
        return;
    }
}
static int rip_cmp(const void *a, const void *b) {
    uint32_t x = ((const uint32_t *)((const char *)a + 12))[0], y = ((const uint32_t *)((const char *)b + 12))[0];
    return x < y ? 1 : x > y ? -1 : 0;
}
static uint64_t prof_chain(HANDLE th, uint64_t lo, uint64_t hi, uint32_t tid) {
    enum { NCH = 1 << 14 };
    static uint64_t chains[NCH][5];
    static int nch;
    static uint8_t copy[PROF_STACK + 64];
    CONTEXT ctx;
    ctx.ContextFlags = CONTEXT_FULL;
    if (SuspendThread(th) == (DWORD)-1) return 0;
    if (!GetThreadContext(th, &ctx)) { ResumeThread(th); return 0; }
    uint64_t sp = ctx.Rsp;
    MEMORY_BASIC_INFORMATION mi;
    size_t n = PROF_STACK;
    /* only what is committed of the stack (VirtualQuery takes no lock a thread holds) */
    if (VirtualQuery((void *)(uintptr_t)sp, &mi, sizeof mi) && mi.State == MEM_COMMIT) {
        uint64_t end = (uint64_t)(uintptr_t)mi.BaseAddress + mi.RegionSize;
        if (end - sp < n) n = (size_t)(end - sp);
        memcpy(copy, (void *)(uintptr_t)sp, n);
    } else n = 0;
    ResumeThread(th);
    prof_rip(ctx.Rip, tid);
    /* the walk, on the copy: addresses on the stack moved by `delta` */
    int64_t delta = (int64_t)((uint64_t)(uintptr_t)copy - sp);
    ctx.Rsp += (uint64_t)delta;
    if (ctx.Rbp >= sp && ctx.Rbp < sp + n) ctx.Rbp += (uint64_t)delta;
    uint64_t rip = ctx.Rip, own[5] = { 0 };
    uint64_t clo = (uint64_t)(uintptr_t)copy, chi = clo + n;
    int no = 0;
    for (int d = 0; d < 40 && rip && no < 4; d++) {
        if (ctx.Rsp < clo || ctx.Rsp + 8 > chi) break;
        if (rip >= lo && rip < hi) own[no++] = rip - lo;
        DWORD64 base;
        PRUNTIME_FUNCTION fn = RtlLookupFunctionEntry(rip, &base, NULL);
        if (!fn) { rip = *(uint64_t *)(uintptr_t)ctx.Rsp; ctx.Rsp += 8; ctx.Rip = rip; continue; }
        void *hd; DWORD64 ef;
        RtlVirtualUnwind(0, base, rip, fn, &ctx, &hd, &ef, NULL);
        if (ctx.Rbp >= sp && ctx.Rbp < sp + n) ctx.Rbp += (uint64_t)delta;
        rip = ctx.Rip;
    }
    own[4] = tid;
    int k;
    for (k = 0; k < nch; k++) if (!memcmp(chains[k], own, sizeof own)) break;
    if (k == nch) { if (nch == NCH) return 0; memcpy(chains[nch++], own, sizeof own); }
    return (uint64_t)(uintptr_t)chains[k];
}
static void *profiler(void *arg) {
    int secs = (int)(intptr_t)arg;
    if (getenv("FFX_PROF_AT")) Sleep((DWORD)atoi(getenv("FFX_PROF_AT")) * 1000u);   /* start later: a scene, not the loading */
    enum { CAP = 1 << 15 };
    prof_bin *pc = calloc(CAP, sizeof *pc);
    uint64_t lo = (uint64_t)(uintptr_t)GetModuleHandleA(NULL), hi = lo + 0x40000000ull;
    DWORD me = GetCurrentThreadId(), pid = GetCurrentProcessId();
    timeBeginPeriod(1);
    uint32_t n = 0;
    HANDLE th[64];
    DWORD tid[64];
    int nth = 0;
    DWORD end = GetTickCount() + (DWORD)secs * 1000u, refresh = 0;
    while ((int)(GetTickCount() - end) < 0) {
        Sleep(1);
        if ((int)(GetTickCount() - refresh) >= 0) {          /* the threads, again every half second */
            for (int i = 0; i < nth; i++) CloseHandle(th[i]);
            nth = 0;
            HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPTHREAD, 0);
            THREADENTRY32 te = { .dwSize = sizeof te };
            for (BOOL ok = Thread32First(snap, &te); ok && nth < 64; ok = Thread32Next(snap, &te))
                if (te.th32OwnerProcessID == pid && te.th32ThreadID != me) {
                    HANDLE h = OpenThread(THREAD_ALL_ACCESS, FALSE, te.th32ThreadID);
                    if (h) th[nth] = h, tid[nth++] = te.th32ThreadID;
                }
            CloseHandle(snap);
            refresh = GetTickCount() + 500;
        }
        for (int i = 0; i < nth; i++) {
            uint64_t k = prof_chain(th[i], lo, hi, tid[i]);
            if (k) prof_add(pc, CAP, k);
        }
        n++;
    }
    /* innermost instructions: the module and offset, for llvm-addr2line (ffx-host.exe) or a
     * look at the module (the driver, ntdll, ...) */
    qsort(g_rips, RIPS, sizeof g_rips[0], rip_cmp);
    for (int i = 0; i < 4000 && g_rips[i].n; i++) {
        HMODULE m = NULL;
        char name[MAX_PATH] = "?";
        GetModuleHandleExA(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT, (LPCSTR)(uintptr_t)g_rips[i].rip, &m);
        if (m) { GetModuleFileNameA(m, name, sizeof name); char *b = strrchr(name, '\\'); if (b) memmove(name, b + 1, strlen(b)); }
        fprintf(stderr, "[rip] %u thread %u %s+0x%llx\n", g_rips[i].n, g_rips[i].tid, name,
                (unsigned long long)(g_rips[i].rip - (uint64_t)(uintptr_t)m));
    }
    qsort(pc, CAP, sizeof *pc, prof_cmp);
    fprintf(stderr, "[prof] every thread, innermost four frames in ffx-host.exe (%u samples a thread)\n", n);
    for (int i = 0; i < 3000 && pc[i].n; i++) {
        const uint64_t *c = (const uint64_t *)(uintptr_t)pc[i].key;
        fprintf(stderr, "[prof] %6.1f%% thread %llu chain ffx-host.exe+0x%llx ffx-host.exe+0x%llx ffx-host.exe+0x%llx ffx-host.exe+0x%llx\n",
                100.0 * pc[i].n / n, (unsigned long long)c[4], (unsigned long long)c[0], (unsigned long long)c[1],
                (unsigned long long)c[2], (unsigned long long)c[3]);
    }
    return NULL;
}
#endif

#ifdef __ANDROID__
__attribute__((visibility("default"))) int SDL_main(int argc, char **argv);   /* started by SDL's activity (dlsym), on its own thread */
int SDL_main(int argc, char **argv) {
#else
int main(int argc, char **argv) {
#endif
#ifdef _WIN32
    _fmode = _O_BINARY;   /* the runtime reads and writes every file as bytes, as on POSIX */
#endif
    SDL_SetMainReady();
#ifdef _WIN32
    SetUnhandledExceptionFilter(on_crash);
    /* 1 ms timers, as the game asks (timeBeginPeriod; win32hle answers it without doing it), so
     * the game's short Sleeps in its frame pacing are not rounded up to Windows' 15.6 ms tick.
     * (Measured: no change in the opening scene's frame rate either way.) */
    timeBeginPeriod(1);
#endif
#ifdef __ANDROID__
    SDL_SetHint(SDL_HINT_ORIENTATIONS, "LandscapeLeft LandscapeRight");
    const char *ext = getenv("FFX_DIR");
    if (!ext || !*ext) ext = SDL_AndroidGetExternalStoragePath();
    snprintf(g_dir, sizeof g_dir, "%s", ext ? ext : ".");
    const char *which = argc > 1 ? argv[1] : NULL;          /* the app's arguments: the exe, */
    for (int i = 2; i < argc; i++) {                         /* then FFX_ settings */
        char kv[256], *eq;
        snprintf(kv, sizeof kv, "%s", argv[i]);
        if ((eq = strchr(kv, '=')) && eq != kv && !strncmp(kv, "FFX_", 4)) { *eq = 0; setenv(kv, eq + 1, 1); }
    }
    char log[1100];
    snprintf(log, sizeof log, "%s/ffx.log", g_dir);
    if (!freopen(log, "w", stderr)) __android_log_print(ANDROID_LOG_ERROR, "ffx", "cannot write %s", log);
    __android_log_print(ANDROID_LOG_INFO, "ffx", "game folder %s, log in %s", g_dir, log);
    crash_handlers();
#else
    snprintf(g_dir, sizeof g_dir, "%s", argc > 1 ? argv[1] : ".");
    const char *which = argc > 2 ? argv[2] : NULL;
#endif
    for (char *c = g_dir; *c; c++) if (*c == '\\') *c = '/';
    if (which && *which && !strchr(which, '/') && !strchr(which, '\\')) snprintf(g_exe, sizeof g_exe, "%s", which);
    setvbuf(stderr, NULL, _IONBF, 0);
    load_env();
    if (chdir(g_dir) != 0) fprintf(stderr, "[ffx] cannot enter %s\n", g_dir);
    fprintf(stderr, "[ffx] game folder %s, %s\n", g_dir, g_exe);
    /* Lifted code nests deeply on the host stack: give it a big one. */
    pthread_attr_t a;
    pthread_attr_init(&a);
    pthread_attr_setstacksize(&a, 256u << 20);
    pthread_t t;
    if (pthread_create(&t, &a, game_thread, NULL) != 0) { fprintf(stderr, "[ffx] no game thread\n"); return 1; }
#ifdef _WIN32
    if (getenv("FFX_PROF")) { pthread_t pr; pthread_create(&pr, NULL, profiler, (void *)(intptr_t)atoi(getenv("FFX_PROF"))); }
#endif
    if (getenv("FFX_WATCH")) { pthread_t w; pthread_create(&w, NULL, watchdog, NULL); }
    if (getenv("FFX_REGCHECK")) hle_regcheck = 1;
    if (getenv("FFX_TRACE")) win32hle_trace = atoi(getenv("FFX_TRACE")) > 1 ? 2 : 1;
    pthread_join(t, NULL);
    fflush(stderr);
    return g_rc;
}
