/* A measuring test for 60 fps (docs/60fps.md): FFX draws a second time between two game steps. The game
 * still takes its 30 steps a second; nothing is blended, so the picture is no smoother. It answers what
 * the extra frames cost and what in the game runs double (the effects no longer do: ffx_effects.c). Off unless FFX_EXTRA is set: 1 in the field,
 * 2 in battles too. Never in movies, menus, at the title, or while Turbo or R2 is on.
 *
 * The game has the means itself: its main loop (0x820AE0) reads how many steps to take from EXEC_STEPS,
 * 0 being "draw only", and its frame limiter waits FRAME_DIVIDER screen refreshes of 59.94 Hz. That these
 * two do it was learnt from the FFX-60fps mod (https://github.com/peternguyenst/FFX-60fps, Apache-2.0);
 * the code here is our own.
 *
 * Known limits of the test: when the game asks for one refresh a frame by itself while the test is on, it
 * is not seen; there is no fallback, so where the frames do not fit the game runs slow, and the log says so. */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "win32hle.h"
#include "ffx_addr.h"

void ffx_effects_pre(int pass);   /* ffx_effects.c: STOCK, STEP or EXTRA */
void ffx_effects_post(void);

enum { STOCK, STEP, EXTRA };
static int g_mode = -1;          /* FFX_EXTRA: 0 off, 1 field, 2 battles too */
static int g_engaged, g_next_extra, g_kind;
static uint32_t g_wanted = 2;    /* the divider the game set */
/* the game's own pace, whatever this file made of it: 2 in play and in scenes (30 a second), 1 in its full-screen menus */
uint32_t ffx_game_divider(void) { return g_engaged ? g_wanted : MEM32(FRAME_DIVIDER); }
static double g_t0;
static struct { double cpu, wall; unsigned n; } g_game[3];
static volatile unsigned g_shown, g_epoch;
static volatile double g_draw[2];
static volatile unsigned g_ndraw[2];
static uint32_t g_clock0;        /* the save's play time, in game seconds */

static double sec(clockid_t c) { struct timespec t; clock_gettime(c, &t); return t.tv_sec + t.tv_nsec / 1e9; }

int ffx_extra_on(void) {
    if (g_mode < 0) { const char *e = getenv("FFX_EXTRA"); g_mode = e ? atoi(e) : 0; }
    return g_mode > 0;
}

static void restart(void) {
    memset(g_game, 0, sizeof g_game);
    g_t0 = sec(CLOCK_MONOTONIC), g_clock0 = MEM32(SAVE_TIME), g_epoch++;
}

static void report(void) {
    double s = sec(CLOCK_MONOTONIC) - g_t0;
    if (s < 5.0) return;
#define MS(k, f) (g_game[k].n ? g_game[k].f * 1e3 / g_game[k].n : 0.0)
    unsigned a = g_ndraw[0], b = g_ndraw[1];
    fprintf(stderr, "[extra] %.2f s: steps %.2f, extra %.2f, other %.2f a second; shown %.2f; game thread CPU: step %.2f, extra %.2f, other %.2f ms "
            "(wall %.2f, %.2f, %.2f); drawing thread CPU: %.2f and %.2f ms; play clock +%u s; battle %u\n", s, g_game[STEP].n / s, g_game[EXTRA].n / s,
            g_game[STOCK].n / s, g_shown / s, MS(STEP, cpu), MS(EXTRA, cpu), MS(STOCK, cpu), MS(STEP, wall), MS(EXTRA, wall), MS(STOCK, wall),
            a ? g_draw[0] * 1e3 / a : 0.0, b ? g_draw[1] * 1e3 / b : 0.0, MEM32(SAVE_TIME) - g_clock0, MEM8(BATTLE_MAIN) != 0 || MEM8(BATTLE_PHASE) != 0);
    restart();
}

static double g_cpu0, g_wall0;

/* before each pass of the main loop. calm: no movie, no Turbo */
void ffx_extra_pre(int calm) {
    if (!ffx_extra_on()) return;
    uint32_t div = MEM32(FRAME_DIVIDER);
    if (!g_engaged || div != 1) g_wanted = div;
    int battle = MEM8(BATTLE_MAIN) != 0 || MEM8(BATTLE_PHASE) != 0;
    int go = calm && g_wanted >= 2 && MEM32(SCENE) != 0x17 && MEM32(MENU_MODE) == 0 && !MEM8(MENU_OPEN) && (!battle || g_mode >= 2);
    if (go != g_engaged) {
        fprintf(stderr, "[extra] %s (the game's divider %u)\n", go ? "on" : "off", g_wanted);
        if (!go) MEM32(FRAME_DIVIDER) = g_wanted, MEM8(EXEC_STEPS) = 1;
        g_engaged = go, g_next_extra = 0;
        restart();
    }
    g_kind = STOCK;
    if (go) {
        MEM32(FRAME_DIVIDER) = 1;
        int behind = (int32_t)MEM32(STEPS_BEHIND) > 1;      /* catching up: always a step, and the pattern starts over */
        g_kind = g_next_extra && !behind ? EXTRA : STEP;
        g_next_extra = g_kind == STEP;
        MEM8(EXEC_STEPS) = g_kind == STEP;
    }
    ffx_effects_pre(g_kind);
    g_cpu0 = sec(CLOCK_THREAD_CPUTIME_ID), g_wall0 = sec(CLOCK_MONOTONIC);
}

void ffx_extra_post(void) {
    if (!ffx_extra_on()) return;
    ffx_effects_post();
    g_game[g_kind].cpu += sec(CLOCK_THREAD_CPUTIME_ID) - g_cpu0;
    g_game[g_kind].wall += sec(CLOCK_MONOTONIC) - g_wall0;
    g_game[g_kind].n++;
    report();
}

/* every present, on the drawing thread: its CPU time since the last, every other frame apart */
void ffx_extra_present(void) {
    if (!ffx_extra_on()) return;
    static double last; static unsigned epoch, odd;
    double t = sec(CLOCK_THREAD_CPUTIME_ID);
    if (epoch != g_epoch) epoch = g_epoch, g_shown = 0, g_draw[0] = g_draw[1] = 0, g_ndraw[0] = g_ndraw[1] = 0;
    else g_draw[odd & 1] += t - last, g_ndraw[odd & 1]++;
    odd++, g_shown++, last = t;
}
