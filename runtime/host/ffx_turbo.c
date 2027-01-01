/* Turbo and intro skip for FFX, ported from wwwroot's "FFX Cutscene Skip & Turbo" (MIT,
 * https://github.com/wwwroot/FFX-Cutscene-Skip-Turbo; ACKNOWLEDGMENTS.md). Its findings, for the
 * Steam FFX.exe, hold for the GOG one at the same addresses (checked 2026-12-13):
 *  - 0x820AE0, the frame's time step f(float dt): Turbo multiplies dt, so the game runs that
 *    much faster without drawing more frames;
 *  - 0x81FD30 says whether a longer time step may run more than one game step in a frame. The
 *    game answers no at a list of story moments and rooms (Kilika's woods is one, seen on the Thor
 *    2026-12-24), where Turbo then did nothing. Its own speed booster passes the list by
 *    (0x6F7330), and so does Turbo;
 *  - 0x70ADD0, dialogue and voice advance (thiscall, ret 8): while Turbo is on, it returns 0 at
 *    once, which fast-forwards text boxes and voiced lines;
 *  - 0x660400 reads the opening-logos flag at 0xCCB9C2: cleared, the logos are skipped;
 *  - battle (0x112A8E0, 0x112A8E4) and movie (0x112A008; the player at 0xCDED3C, +0x6D0) state:
 *    Turbo stands aside in movies (no torn movies). In battles the frame's clock still runs fast
 *    (for grinding; FFX_TURBO_BATTLE=0, the start screen's "Turbo in battles: Off", stops that),
 *    but battle text is never fast-forwarded: the mod stood aside there for stuck turns.
 * The functions are wrapped by tools/lift.py (HOOKS); the wrappers call the hooks here.
 *
 * Holding R2 fast-forwards: 8x and the dialogue advance, Turbo on or off, outside battles and movies
 * (a scene plays out in full, so every story flag is still set, only quickly).
 *
 * Select + R2 in a scene skips it (FFX_SKIP_SCENES=1): the same fast-forward at 16x without holding anything, with the
 * picture covered by GameActivity, until the player can walk again, a battle or movie starts, the game asks something,
 * a button is pressed, or two minutes are over. Every step of the scene still runs, so nothing of the story is missed.
 *
 * Select (Back) + X toggles Turbo. Environment: FFX_TURBO_SPEED (default 8), FFX_SKIP_INTRO
 * (default 1; 0 keeps the logos). */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "win32hle.h"
#include "ffx_addr.h"

void (*HOOK_FRAME_STEP)(void (*lifted)(void));
void (*HOOK_DIALOG_ADVANCE)(void (*lifted)(void));
void (*HOOK_MULTI_STEP)(void (*lifted)(void));

static int g_ffx;                 /* FFX.exe, checked */
static int g_skip_intro;
static float g_speed = 8.0f;
static volatile int g_turbo;      /* toggled by the pad */
volatile int ffx_turbo_shown;     /* Turbo on and in effect now (the Android badge reads it) */

static int in_battle(void) { return MEM8(BATTLE_MAIN) != 0 || MEM8(BATTLE_PHASE) != 0; }
static int in_movie(void) {
    if (MEM32(MOVIE_PLAY)) return 1;
    uint32_t v = MEM32(VIDEO_PLAYER);
    return v && MEM8(v + VIDEO_ACTIVE) != 0;
}
static int g_battle = 1;          /* FFX_TURBO_BATTLE (default 1): the clock runs fast in battles too */
static int active(void) { return g_turbo && !in_battle() && !in_movie(); }
uint8_t ffx_pad_rt(void);   /* ffx_xinput.c */
#define FF_SPEED 8.0f
/* R2 held: fast-forward, whatever Turbo is set to; never in battles or movies */
static volatile int g_skip;       /* a scene is being skipped: the presents since it began */
volatile int ffx_skip_shown;      /* ... for GameActivity's cover */
#define SKIP_SPEED 16.0f
static int ff(void) { return (g_skip || ffx_pad_rt() > 128) && !in_battle() && !in_movie(); }
/* the frame's time step: in battles too when asked (grinding); never in movies */
static int clock_active(void) { return g_turbo && !in_movie() && (g_battle || !in_battle()); }

/* ffx_extra.c: the 60 fps measuring test, off unless FFX_EXTRA is set */
void ffx_extra_pre(int calm);
void ffx_extra_post(void);
void ffx_face_step(void);     /* ffx_face.c: faces of modded characters */

/* f(float dt), cdecl: the argument is the caller's slot, scaled in place */
static int g_trace;   /* FFX_TURBO_TRACE=1: the hooks' calls, now and then */
static unsigned g_ntime, g_ndialog;
static void h_time(void (*lifted)(void)) {
    if (g_trace && ++g_ntime % 150 == 1) {
        float d; memcpy(&d, hle_ptr(g_esp + 4), 4);
        fprintf(stderr, "[turbo] time #%u dt %f active %d battle %u/%u movie %u dialog calls %u\n", g_ntime, d, active(),
                MEM8(BATTLE_MAIN), MEM8(BATTLE_PHASE), MEM32(MOVIE_PLAY), g_ndialog);
    }
    int fast = ff();
    if (fast || clock_active()) {
        float dt;
        memcpy(&dt, hle_ptr(g_esp + 4), 4);
        dt *= g_skip ? SKIP_SPEED : fast ? (g_speed > FF_SPEED ? g_speed : FF_SPEED) : g_speed;
        memcpy(hle_ptr(g_esp + 4), &dt, 4);
    }
    ffx_face_step();
    ffx_extra_pre(!fast && !g_turbo && !in_movie());
    lifted();
    ffx_extra_post();
}

/* f(): 1 when several steps may run in a frame */
static void h_multi(void (*lifted)(void)) {
    if (clock_active() || ff()) { RET(1, 0); }
    lifted();
}

/* thiscall f(op, arg), ret 8: done at once while Turbo is on */
static void h_dialog(void (*lifted)(void)) {
    g_ndialog++;
    if (active() || ff()) { RET(0, 2); }
    lifted();
}

/* --- skipping a scene --- */
#define CTRL_NOW  0x01326B28u     /* -> the current script control block: bit 1, the player can walk */
#define MSG_BANK  0x01326B82u     /* u8, which of the two sets of 8 message windows */
#define MSG_WIN   0x01326D70u     /* 0x2C bytes each: +0x14 state (1 opening, 2 open), +0x1D bit 1, it asks something */
static int g_skip_ok;             /* FFX_SKIP_SCENES */
/* a full screen of the game's own is up: a name to enter (that one only shows by its pace), a shop, the menu */
uint32_t ffx_game_divider(void);  /* ffx_extra.c */
static int in_menu(void) { return MEM32(MENU_MODE) != 0 || MEM8(MENU_OPEN) != 0 || ffx_game_divider() == 1; }
static int walking(void) { uint32_t c = MEM32(CTRL_NOW); return c >= 0x10000u && c < 0x7FFF0000u && (MEM8(c) & 2); }

/* For tests: FFX_BATTLE=field,group,formation (numbers of the encounter table) starts that battle once, 3 seconds
 * after the player can first walk, the way a random battle starts (names and addresses: ffx-rust). */
static void test_battle(void) {
    static int state, f, g, n, free_for;
    if (state == 2) return;
    if (!state) {
        const char *e = getenv("FFX_BATTLE");
        state = e && sscanf(e, "%d,%d,%d", &f, &g, &n) == 3 ? 1 : 2;
        return;
    }
    free_for = walking() ? free_for + 1 : 0;
    if (free_for < 90) return;
    MEM16(0x0112C256u) = (uint16_t)f, MEM8(0x0112C258u) = (uint8_t)g, MEM8(0x0112C259u) = (uint8_t)n, MEM8(0x0112A8E2u) = 1;
    fprintf(stderr, "[battle] test: %d, %d, %d\n", f, g, n);
    state = 2;
}
static int asking(void) {
    for (uint32_t i = 0; i < 8; i++) {
        uint32_t w = MSG_WIN + ((MEM8(MSG_BANK) & 1) * 8 + i) * 0x2C, s = MEM16(w + 0x14);
        if ((s == 1 || s == 2) && (MEM8(w + 0x1D) & 2)) return 1;
    }
    return 0;
}
static int held_calm = 1;         /* nothing is held since the skip began, so the next press ends it */
static volatile int g_ask_skip;
/* the window's thread, Select + R2 */
void ffx_scene_skip(void) { if (g_skip_ok) g_ask_skip = 1; }
uint16_t ffx_pad_buttons(void);   /* ffx_xinput.c */
static void skip_poll(void) {
    static int free_for, since, menu_for;
    int down = ffx_pad_buttons() != 0 || ffx_pad_rt() > 60;
    if (g_ask_skip) {
        g_ask_skip = 0;
        int no = walking() || asking() || in_menu() || in_battle() || in_movie();
        fprintf(stderr, "[skip] asked: %s\n", no ? "no scene to skip" : "on");
        if (!no && !g_skip) g_skip = 1, held_calm = 0, free_for = 0, since = 0, menu_for = 0;
    }
    if (!g_skip) { ffx_skip_shown = 0; return; }
    since++;
    if (!down) held_calm = 1;
    free_for = walking() ? free_for + 1 : 0;
    menu_for = in_menu() ? menu_for + 1 : 0;
    const char *why = free_for > 5 ? "the player can walk" : asking() ? "the game asks something" : menu_for > 20 ? "a menu" : in_battle() ? "a battle" : in_movie() ? "a movie"
                    : down && held_calm ? "a button" : since > 3600 ? "two minutes" : NULL;
    if (why) { fprintf(stderr, "[skip] over after %d pictures: %s\n", since, why); g_skip = 0; }
    ffx_skip_shown = g_skip;
}

/* the bottom screen's Cheats page: Turbo itself, and how fast */
int ffx_turbo_get(void) { return g_turbo; }
int ffx_turbo_speed(void) { return (int)g_speed; }
void ffx_turbo_toggle(void);
void ffx_turbo_set(int on, int speed) {
    if (speed >= 1 && speed <= 16) g_speed = (float)speed;
    if ((on != 0) != g_turbo) ffx_turbo_toggle();
}

void ffx_turbo_toggle(void) {
    if (!g_ffx) return;
    g_turbo = !g_turbo;
    fprintf(stderr, "[turbo] %s (%.1fx)\n", g_turbo ? "on" : "off", g_speed);
}

/* Shared AP (FFX_SHARED_AP=1; the start screen's option, a cheat, off by default). The game adds up a fight's AP for
 * everyone and at its end takes it back from whoever did not act, or is KO'd. During a fight this marks
 * everyone who is in the party now as having acted (0x2310EC4) and as on the results (0x2310EA0): then the game's own
 * rules do the rest, so the KO'd still get none and weapon abilities such as Double AP count. The marks were found by
 * Kaldaien's UnX (MIT); the game clears them itself before each fight. */
#define AP_LISTED 0x02310EA0u     /* u8 by character: on the results, one more battle fought */
#define AP_EARNS  0x02310EC4u     /* u8 by character: acted */
#define PLY_STATE(i) (0x01132088u + (i) * 0x94u)   /* 0 never met, 0x10 not here now, else in the party */
static volatile int g_shared_ap;
int ffx_shared_ap_get(void) { return g_shared_ap; }
void ffx_shared_ap_set(int on) { g_shared_ap = on != 0; }
static void shared_ap(void) {
    if (!in_battle()) return;
    for (uint32_t i = 0; i < 7; i++) {        /* Tidus .. Rikku */
        uint32_t s = MEM8(PLY_STATE(i));
        if (s == 0 || s == 0x10) continue;
        if (!MEM8(AP_LISTED + i)) MEM8(AP_LISTED + i) = 2;
        if (!MEM8(AP_EARNS + i)) MEM8(AP_EARNS + i) = 1;
    }
}

/* every present */
void ffx_turbo_poll(void) {
    if (ffx_is_ffx()) test_battle();
    static int state;   /* 0 unknown, 1 off (not FFX.exe), 2 on */
    if (state == 0) {
        if (!ffx_is_ffx()) { state = 1; return; }
        const char *e = getenv("FFX_TURBO_SPEED"), *i = getenv("FFX_SKIP_INTRO");
        if (e && atof(e) >= 1.0) g_speed = (float)atof(e);
        g_skip_intro = !(i && *i == '0');
        g_trace = getenv("FFX_TURBO_TRACE") != NULL;
        const char *b = getenv("FFX_TURBO_BATTLE");
        g_battle = !(b && *b == '0');
        const char *ap = getenv("FFX_SHARED_AP");
        g_shared_ap = ap && *ap == '1';
        const char *sk = getenv("FFX_SKIP_SCENES");
        g_skip_ok = sk && *sk == '1';
        if (g_shared_ap) fprintf(stderr, "[ap] shared by the whole party\n");
        HOOK_FRAME_STEP = h_time;
        HOOK_DIALOG_ADVANCE = h_dialog;
        HOOK_MULTI_STEP = h_multi;
        g_ffx = 1;
        state = 2;
        fprintf(stderr, "[turbo] ready: Select+X, %.1fx; in battles %s; intro logos %s\n", g_speed, g_battle ? "too" : "not",
                g_skip_intro ? "skipped" : "kept");
    }
    if (state != 2) return;
    if (g_shared_ap) shared_ap();
    if (g_skip_ok) skip_poll();
    if (g_skip_intro && MEM8(OPENING_FLAG)) MEM8(OPENING_FLAG) = 0;
    ffx_turbo_shown = clock_active() || ff();
}
