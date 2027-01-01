/* ffx_xinput.c - XInput: one pad, always connected, as GOG's own input wrapper gives the game
 * (goginput.ini: keyboardandmouse = TRUE). The game's input expects a pad; with none it
 * reads through a NULL device.
 *
 * The pad is whatever SDL sees: the first game controller (on the Thor, its built-in
 * controls), or else the keyboard:
 *   arrows: d-pad          W A S D: left stick       I J K L: right stick
 *   Enter or Z: A          Backspace or X: B         C: X          V: Y
 *   Q, E: shoulders        1, 3: triggers            Tab: Back     Esc: Start
 *   F (left stick click), G (right stick click)
 *
 * The pad is read on the window's thread, in the screen's event loop (hle_screen_poll_hook),
 * and XInputGetState hands the game the latest reading. SDL finds controllers only there:
 * on Android through the Java side, which a game thread's SDL_PumpEvents never reached, so
 * the Thor's controls were never opened.
 */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <SDL2/SDL.h>
#include "win32hle.h"

#define ERROR_DEVICE_NOT_CONNECTED 1167u

enum {
    XI_UP = 0x0001, XI_DOWN = 0x0002, XI_LEFT = 0x0004, XI_RIGHT = 0x0008, XI_START = 0x0010, XI_BACK = 0x0020,
    XI_LTHUMB = 0x0040, XI_RTHUMB = 0x0080, XI_LSHOULDER = 0x0100, XI_RSHOULDER = 0x0200,
    XI_A = 0x1000, XI_B = 0x2000, XI_X = 0x4000, XI_Y = 0x8000,
};

typedef struct { uint16_t buttons; uint8_t lt, rt; int16_t lx, ly, rx, ry; } pad_t;

static SDL_GameController *g_pad;
static int g_sdl_ready;
static uint32_t g_packet;
static pad_t g_last;

static void open_pad(void) {
    if (!g_sdl_ready) {
        g_sdl_ready = 1;
        if (SDL_InitSubSystem(SDL_INIT_GAMECONTROLLER) != 0) fprintf(stderr, "[xinput] SDL game controllers: %s\n", SDL_GetError());
    }
    static int told = -1;
    if (SDL_NumJoysticks() != told) {
        told = SDL_NumJoysticks();
        fprintf(stderr, "[xinput] %d joystick(s)\n", told);
        for (int i = 0; i < told; i++)
            fprintf(stderr, "[xinput]   %d: %s%s\n", i, SDL_JoystickNameForIndex(i), SDL_IsGameController(i) ? "" : " (no controller mapping)");
    }
    if (g_pad && SDL_GameControllerGetAttached(g_pad)) return;
    if (g_pad) SDL_GameControllerClose(g_pad), g_pad = NULL;
    for (int i = 0; i < SDL_NumJoysticks(); i++)
        if (SDL_IsGameController(i) && (g_pad = SDL_GameControllerOpen(i))) {
            fprintf(stderr, "[xinput] pad: %s\n", SDL_GameControllerName(g_pad));
            break;
        }
}

static int16_t axis(SDL_GameControllerAxis a, int flip) {
    int v = SDL_GameControllerGetAxis(g_pad, a);
    if (flip) v = v == -32768 ? 32767 : -v;                /* SDL's y points down, XInput's up */
    return (int16_t)v;
}

/* FFX_PAD_SCRIPT (a test's input, the PC host's mostly): "t0-t1:what,what;t0-t1:..." with times
 * in seconds since the first reading and what one of a b x y start back up down left right lb rb,
 * a stick as lx=-1..1 / ly=-1..1 (up is +), or a button with /period to tap it on and off
 * ("a/0.4"). E.g. "200-212:lx=-0.7,ly=-0.7;212-400:a/0.5" walks down-left, then taps A. */
/* FFX_PAD_FILE: the same, live: a file whose contents are such a script, read again whenever it
 * changes, its times then counted from that moment (a test's driver writes it as it goes). */
static void script_pad(pad_t *p) {
    static const char *sc = (const char *)-1;
    static uint64_t t0;
    static char live[4096];
    static const char *file = (const char *)-1;
    if (file == (const char *)-1) file = getenv("FFX_PAD_FILE");
    if (file) {
        static uint64_t next;
        static char last[4096];
        uint64_t now = SDL_GetTicks64();
        if (now >= next) {
            next = now + 250;
            FILE *f = fopen(file, "rb");
            char buf[4096] = { 0 };
            if (f) { size_t n = fread(buf, 1, sizeof buf - 1, f); buf[n] = 0; fclose(f); }
            if (strcmp(buf, last)) {
                memcpy(last, buf, sizeof last), memcpy(live, buf, sizeof live);
                for (char *c = live; *c; c++) if (*c == '\n' || *c == '\r') *c = ';';
                t0 = now ? now : 1, sc = live;
                fprintf(stderr, "[xinput] pad file: %s\n", live);
            }
        }
    } else if (sc == (const char *)-1) sc = getenv("FFX_PAD_SCRIPT");
    if (!sc || sc == (const char *)-1 || !*sc) return;
    if (!t0) t0 = SDL_GetTicks64() ? SDL_GetTicks64() : 1;
    double t = (double)(SDL_GetTicks64() - t0) / 1000.0;
    static const struct { const char *n; uint16_t x; } names[] = {
        { "a", XI_A }, { "b", XI_B }, { "x", XI_X }, { "y", XI_Y }, { "start", XI_START }, { "back", XI_BACK },
        { "up", XI_UP }, { "down", XI_DOWN }, { "left", XI_LEFT }, { "right", XI_RIGHT },
        { "lb", XI_LSHOULDER }, { "rb", XI_RSHOULDER },
    };
    for (const char *c = sc; *c;) {
        while (*c == ';' || *c == ' ') c++;
        if (!*c) break;
        double a = 0, b = 0;
        int used = 0;
        if (sscanf(c, "%lf-%lf:%n", &a, &b, &used) < 2 || !used) return;
        c += used;
        const char *end = strchr(c, ';');
        if (!end) end = c + strlen(c);
        int on = t >= a && t < b;
        while (c < end) {
            char tok[32];
            size_t n = strcspn(c, ",;");
            if (n >= sizeof tok) n = sizeof tok - 1;
            memcpy(tok, c, n), tok[n] = 0;
            c += n;
            if (*c == ',') c++;
            if (!on) continue;
            double v;
            if (sscanf(tok, "lx=%lf", &v) == 1) { p->lx = (int16_t)(v * 32767); continue; }
            if (sscanf(tok, "ly=%lf", &v) == 1) { p->ly = (int16_t)(v * 32767); continue; }
            char *slash = strchr(tok, '/');
            double per = 0;
            if (slash) per = atof(slash + 1), *slash = 0;
            if (per > 0 && (long)((t - a) / per) % 2) continue;
            if (!strcmp(tok, "l2")) p->lt = 255;
            if (!strcmp(tok, "r2")) p->rt = 255;
            for (size_t i = 0; i < sizeof names / sizeof names[0]; i++)
                if (!strcmp(tok, names[i].n)) p->buttons |= names[i].x;
        }
        c = *end ? end + 1 : end;
    }
}

static void read_pad(pad_t *p) {
    memset(p, 0, sizeof *p);
    open_pad();
    if (g_pad) {
        static const struct { SDL_GameControllerButton b; uint16_t x; } map[] = {
            { SDL_CONTROLLER_BUTTON_DPAD_UP, XI_UP }, { SDL_CONTROLLER_BUTTON_DPAD_DOWN, XI_DOWN },
            { SDL_CONTROLLER_BUTTON_DPAD_LEFT, XI_LEFT }, { SDL_CONTROLLER_BUTTON_DPAD_RIGHT, XI_RIGHT },
            { SDL_CONTROLLER_BUTTON_START, XI_START }, { SDL_CONTROLLER_BUTTON_BACK, XI_BACK },
            { SDL_CONTROLLER_BUTTON_LEFTSTICK, XI_LTHUMB }, { SDL_CONTROLLER_BUTTON_RIGHTSTICK, XI_RTHUMB },
            { SDL_CONTROLLER_BUTTON_LEFTSHOULDER, XI_LSHOULDER }, { SDL_CONTROLLER_BUTTON_RIGHTSHOULDER, XI_RSHOULDER },
            { SDL_CONTROLLER_BUTTON_A, XI_A }, { SDL_CONTROLLER_BUTTON_B, XI_B },
            { SDL_CONTROLLER_BUTTON_X, XI_X }, { SDL_CONTROLLER_BUTTON_Y, XI_Y },
        };
        for (size_t i = 0; i < sizeof map / sizeof map[0]; i++)
            if (SDL_GameControllerGetButton(g_pad, map[i].b)) p->buttons |= map[i].x;
        p->lt = (uint8_t)(SDL_GameControllerGetAxis(g_pad, SDL_CONTROLLER_AXIS_TRIGGERLEFT) >> 7);
        p->rt = (uint8_t)(SDL_GameControllerGetAxis(g_pad, SDL_CONTROLLER_AXIS_TRIGGERRIGHT) >> 7);
        p->lx = axis(SDL_CONTROLLER_AXIS_LEFTX, 0), p->ly = axis(SDL_CONTROLLER_AXIS_LEFTY, 1);
        p->rx = axis(SDL_CONTROLLER_AXIS_RIGHTX, 0), p->ry = axis(SDL_CONTROLLER_AXIS_RIGHTY, 1);
    }
    /* the keyboard, added to the pad */
    const Uint8 *k = SDL_GetKeyboardState(NULL);
    if (!k) return;
    static const struct { SDL_Scancode s; uint16_t x; } keys[] = {
        { SDL_SCANCODE_UP, XI_UP }, { SDL_SCANCODE_DOWN, XI_DOWN }, { SDL_SCANCODE_LEFT, XI_LEFT }, { SDL_SCANCODE_RIGHT, XI_RIGHT },
        { SDL_SCANCODE_RETURN, XI_A }, { SDL_SCANCODE_Z, XI_A }, { SDL_SCANCODE_BACKSPACE, XI_B }, { SDL_SCANCODE_X, XI_B },
        { SDL_SCANCODE_C, XI_X }, { SDL_SCANCODE_V, XI_Y }, { SDL_SCANCODE_Q, XI_LSHOULDER }, { SDL_SCANCODE_E, XI_RSHOULDER },
        { SDL_SCANCODE_TAB, XI_BACK }, { SDL_SCANCODE_ESCAPE, XI_START }, { SDL_SCANCODE_F, XI_LTHUMB }, { SDL_SCANCODE_G, XI_RTHUMB },
    };
    for (size_t i = 0; i < sizeof keys / sizeof keys[0]; i++) if (k[keys[i].s]) p->buttons |= keys[i].x;
    if (k[SDL_SCANCODE_1]) p->lt = 255;
    if (k[SDL_SCANCODE_3]) p->rt = 255;
    if (k[SDL_SCANCODE_A]) p->lx = -32767;
    if (k[SDL_SCANCODE_D]) p->lx = 32767;
    if (k[SDL_SCANCODE_W]) p->ly = 32767;
    if (k[SDL_SCANCODE_S]) p->ly = -32767;
    if (k[SDL_SCANCODE_J]) p->rx = -32767;
    if (k[SDL_SCANCODE_L]) p->rx = 32767;
    if (k[SDL_SCANCODE_I]) p->ry = 32767;
    if (k[SDL_SCANCODE_K]) p->ry = -32767;
    script_pad(p);
}

static void put_pad(uint32_t at, const pad_t *p) {               /* XINPUT_GAMEPAD: 12 bytes */
    MEM16(at) = p->buttons, MEM8(at + 2) = p->lt, MEM8(at + 3) = p->rt;
    MEM16(at + 4) = (uint16_t)p->lx, MEM16(at + 6) = (uint16_t)p->ly;
    MEM16(at + 8) = (uint16_t)p->rx, MEM16(at + 10) = (uint16_t)p->ry;
}

static SDL_SpinLock g_lock;
static pad_t g_now;                                        /* the latest reading */

/* The window's thread, after each round of events. */
void ffx_turbo_toggle(void);   /* ffx_turbo.c */
void ffx_scene_skip(void);
static void poll_pad(void) {
    pad_t p;
    read_pad(&p);
    /* Select (Back) + X: Turbo on or off; the X is the combo's, not the game's */
    static uint16_t held;
    if ((p.buttons & XI_BACK) && (p.buttons & XI_X)) {
        if (!(held & XI_X)) ffx_turbo_toggle();
        held = p.buttons;
        p.buttons &= (uint16_t)~XI_X;
    } else held = p.buttons;
    /* Select + R2: skip the scene */
    static int both;
    int now = (p.buttons & XI_BACK) && p.rt > 128;
    if (now && !both) ffx_scene_skip();
    both = now;
    SDL_AtomicLock(&g_lock);
    g_now = p;
    SDL_AtomicUnlock(&g_lock);
}

/* the right trigger now, 0..255 (ffx_turbo.c: held, it fast-forwards scenes) */
uint8_t ffx_pad_rt(void) {
    SDL_AtomicLock(&g_lock);
    uint8_t v = g_now.rt;
    SDL_AtomicUnlock(&g_lock);
    return v;
}

/* the buttons held now (ffx_continue.c's trace) */
uint16_t ffx_pad_buttons(void) {
    SDL_AtomicLock(&g_lock);
    uint16_t b = g_now.buttons;
    SDL_AtomicUnlock(&g_lock);
    return b;
}

uint16_t ffx_continue_buttons(void);   /* ffx_continue.c */
uint16_t ffx_change_buttons(int busy); /* ffx_change.c */
#define PUSHED(a) ((a) > 12000 || (a) < -12000)
static void x_XInputGetState(void) {                       /* (index, &XINPUT_STATE) */
    static int first = 1;
    if (first) first = 0, fprintf(stderr, "[xinput] the game reads pad %u\n", A32(0));
    if (A32(0) != 0) RET(ERROR_DEVICE_NOT_CONNECTED, 2);
    pad_t p;
    SDL_AtomicLock(&g_lock);
    p = g_now;
    SDL_AtomicUnlock(&g_lock);
    p.buttons |= ffx_continue_buttons();                   /* Continue's taps on the load list */
    p.buttons |= ffx_change_buttons(p.buttons || p.lt > 60 || p.rt > 60 || PUSHED(p.lx) || PUSHED(p.ly));   /* a change by touch */
    if (memcmp(&p, &g_last, sizeof p)) g_packet++, g_last = p;
    if (A32(1)) { MEM32(A32(1)) = g_packet; put_pad(A32(1) + 4, &p); }
    RET(0, 2);
}
int ffx_rumble(int low, int high);   /* ffx_jni.c: the device's own motor; 0 when it is not to be used */
static void x_XInputSetState(void) {                       /* (index, &XINPUT_VIBRATION) */
    if (A32(0) != 0) RET(ERROR_DEVICE_NOT_CONNECTED, 2);
    if (A32(1)) {
        static int first = 1;
        uint16_t lo = MEM16(A32(1)), hi = MEM16(A32(1) + 2);
        if (first && (lo || hi)) first = 0, fprintf(stderr, "[xinput] the game asks for vibration: %u %u\n", lo, hi);
        if (!ffx_rumble(lo, hi) && g_pad) SDL_GameControllerRumble(g_pad, lo, hi, 200);
    }
    RET(0, 2);
}
static void x_XInputGetCapabilities(void) {                /* (index, flags, &XINPUT_CAPABILITIES) */
    if (A32(0) != 0) RET(ERROR_DEVICE_NOT_CONNECTED, 3);
    uint32_t c = A32(2);
    if (c) {
        memset(hle_ptr(c), 0, 20);
        MEM8(c) = 1, MEM8(c + 1) = 1;                     /* XINPUT_DEVTYPE_GAMEPAD, XINPUT_DEVSUBTYPE_GAMEPAD */
        pad_t all = { 0xF3FF, 255, 255, -1, -1, -1, -1 };  /* every control there */
        put_pad(c + 4, &all);
        MEM16(c + 16) = 0xFFFF, MEM16(c + 18) = 0xFFFF;    /* both motors */
    }
    RET(0, 3);
}
static void x_XInputEnable(void) { RET(0, 1); }

static const win32hle_shim g_xinput[] = {
    { "XInputGetState",        x_XInputGetState },
    { "XInputSetState",        x_XInputSetState },
    { "XInputGetCapabilities", x_XInputGetCapabilities },
    { "XInputEnable",          x_XInputEnable },
    { 0, 0 }
};
/* ---- WMI, as much as the game's XInput check asks of it ----
 * The game makes its XInput pad only for a DirectInput game controller (ffx_dinput8.c lists
 * one) that WMI calls an XInput device: Microsoft's IsXInputDevice sample (FFX.exe 0x006244F0)
 * asks WbemLocator for root\cimv2's Win32_PNPEntity objects and looks for one whose DeviceID
 * has "IG_" and the controller's VID/PID. With no WbemLocator the game had no pad at all.
 * One object here: an Xbox 360 pad, VID 045E PID 028E, as the DirectInput listing gives it. */
#define S_OK_ 0u
#define S_FALSE_ 1u
#define E_FAIL_ 0x80004005u
static uint32_t g_vt_loc, g_vt_svc, g_vt_enum, g_vt_obj;

static void wmi_unused(void) { hle_fatal("[wmi] a WMI method the game was not expected to call"); }
static uint32_t wmi_new(uint32_t vt) { uint32_t o = hle_com_new(vt, 12); MEM32(o + 8) = 0; return o; }

static void loc_ConnectServer(void) {          /* (this, ns, user, pw, locale, flags, authority, ctx, &services) */
    if (A32(8)) MEM32(A32(8)) = wmi_new(g_vt_svc);
    RET(S_OK_, 9);
}
static void svc_CreateInstanceEnum(void) {     /* (this, class, flags, ctx, &enum) */
    if (A32(4)) MEM32(A32(4)) = wmi_new(g_vt_enum);
    RET(S_OK_, 5);
}
static void enum_Reset(void) { MEM32(A32(0) + 8) = 0; RET(S_OK_, 1); }
static void enum_Next(void) {                  /* (this, timeout, count, objects[], &returned) */
    uint32_t self = A32(0), n = 0;
    if (!MEM32(self + 8) && A32(2) && A32(3)) MEM32(A32(3)) = wmi_new(g_vt_obj), MEM32(self + 8) = 1, n = 1;
    if (A32(4)) MEM32(A32(4)) = n;
    RET(n == A32(2) ? S_OK_ : S_FALSE_, 5);
}
static void obj_Get(void) {                    /* (this, name, flags, &VARIANT, &type, &flavor) */
    static const char id[] = "USB\\VID_045E&PID_028E&IG_00\\6&1F2E3D4C&0&00";
    uint32_t name = A32(1), var = A32(3);
    const char *want = "DeviceID";
    int match = name != 0;
    for (int i = 0; match && (want[i] || MEM16(name + 2 * i)); i++) match = MEM16(name + 2 * i) == (uint16_t)want[i];
    if (!match || !var) RET(E_FAIL_, 6);
    uint32_t n = (uint32_t)sizeof id - 1;
    uint32_t b = hle_va(hle_heap_alloc(4 + 2 * n + 2, 1));      /* a BSTR: length, WCHARs, NUL */
    MEM32(b) = 2 * n;
    for (uint32_t i = 0; i < n; i++) MEM16(b + 4 + 2 * i) = (uint8_t)id[i];
    memset(hle_ptr(var), 0, 16);
    MEM16(var) = 8, MEM32(var + 8) = b + 4;                         /* VT_BSTR */
    if (A32(4)) MEM32(A32(4)) = 8;                                  /* CIM_STRING */
    if (A32(5)) MEM32(A32(5)) = 0;
    RET(S_OK_, 6);
}

static uint32_t loc_create(const uint8_t *iid, uint32_t *out) {
    (void)iid;
    if (out) *out = wmi_new(g_vt_loc);
    return S_OK_;
}

static void wmi_register(void) {
#define IU(c) { c "::QueryInterface", hle_com_QueryInterface }, { c "::AddRef", hle_com_AddRef }, { c "::Release", hle_com_Release }
#define NO(c, m) { c "::" m, wmi_unused }
    static const win32hle_shim loc[] = { IU("IWbemLocator"), { "IWbemLocator::ConnectServer", loc_ConnectServer }, { 0, 0 } };
    static const win32hle_shim svc[] = { IU("IWbemServices"),                      /* CreateInstanceEnum is slot 18 */
        NO("IWbemServices", "OpenNamespace"), NO("IWbemServices", "CancelAsyncCall"), NO("IWbemServices", "QueryObjectSink"),
        NO("IWbemServices", "GetObject"), NO("IWbemServices", "GetObjectAsync"), NO("IWbemServices", "PutClass"),
        NO("IWbemServices", "PutClassAsync"), NO("IWbemServices", "DeleteClass"), NO("IWbemServices", "DeleteClassAsync"),
        NO("IWbemServices", "CreateClassEnum"), NO("IWbemServices", "CreateClassEnumAsync"), NO("IWbemServices", "PutInstance"),
        NO("IWbemServices", "PutInstanceAsync"), NO("IWbemServices", "DeleteInstance"), NO("IWbemServices", "DeleteInstanceAsync"),
        { "IWbemServices::CreateInstanceEnum", svc_CreateInstanceEnum }, { 0, 0 } };
    static const win32hle_shim en[] = { IU("IEnumWbemClassObject"),
        { "IEnumWbemClassObject::Reset", enum_Reset }, { "IEnumWbemClassObject::Next", enum_Next }, { 0, 0 } };
    static const win32hle_shim ob[] = { IU("IWbemClassObject"),
        NO("IWbemClassObject", "GetQualifierSet"), { "IWbemClassObject::Get", obj_Get }, { 0, 0 } };
#undef IU
#undef NO
    g_vt_loc = hle_com_vtable(loc), g_vt_svc = hle_com_vtable(svc);
    g_vt_enum = hle_com_vtable(en), g_vt_obj = hle_com_vtable(ob);
    static const uint8_t CLSID_WbemLocator[16] = { 0x11, 0xF8, 0x90, 0x45, 0x3A, 0x1D, 0xD0, 0x11,
                                                   0x89, 0x1F, 0x00, 0xAA, 0x00, 0x4B, 0x2E, 0x24 };
    hle_com_register_class(CLSID_WbemLocator, loc_create);
}

void ffx_xinput_register(void) {
    win32hle_register(g_xinput);
    wmi_register();
    hle_screen_poll_hook = poll_pad;
}
