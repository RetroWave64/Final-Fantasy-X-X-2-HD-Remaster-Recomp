/* ffx_cheats.c - both games' cheats and difficulty, off unless chosen: in the Options menu (the environment, set by
 * GameActivity) or on the bottom screen's Cheats page while playing (ffx_cheat_set, from ffx_jni.c).
 *   FFX_CHEATS  numbers in the order of the enum below, e.g. "0,0,0,0,0,1,1,0"
 * Most are the game's own test switches, a byte each in its battle globals. The game clears some of them when a
 * battle starts, so they are set again at every present, and put back to 0 once when switched off.
 * More AP and gil, and the difficulty, change the numbers of each enemy once, when it first shows up in a battle:
 * the game's own rules then work with those (its AP and gil switches only know "100 times"). A change of these
 * choices counts from the next battle.
 * FFX-2 has a table of the same kind. What is where there was first described by Kaldaien's UnX; for our FFX-2.exe
 * each was found again by the code that reads it (docs/cheats.md).
 * Names of FFX's values: ffx-rust (yutamago) and Fahrenheit; ACKNOWLEDGMENTS.md. */
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "win32hle.h"
#include "ffx_addr.h"

enum { C_SAFE, C_MP, C_OVERDRIVE, C_CRIT, C_RARE, C_AP, C_GIL, C_LEVEL, NCHEATS };
static volatile int g_set[NCHEATS] = { 0, 0, 0, 0, 0, 1, 1, 0 };   /* AP and gil: times; level: 0 normal, 1 easy, 2 hard, 3 very hard */
static volatile int g_used;                                       /* something was chosen at least once */

int ffx_cheat_get(int k) { return k >= 0 && k < NCHEATS ? g_set[k] : 0; }
void ffx_cheat_set(int k, int v) {
    if (k < 0 || k >= NCHEATS) return;
    if (k == C_AP || k == C_GIL) v = v < 1 ? 1 : v > 100 ? 100 : v;
    else if (k == C_LEVEL) v = v < 0 ? 0 : v > 3 ? 3 : v;
    else v = v != 0;
    if (g_set[k] == v) return;
    g_set[k] = v;
    g_used = 1;
    fprintf(stderr, "[cheats] %d = %d\n", k, v);
}

#define REC 0xF90u
static int ok(uint32_t va) { return va >= 0x10000u && va < 0x7FFF0000u; }

/* the game's switches: set while on, put back once when off */
static void flag(int k, uint32_t va) {
    static uint8_t was[NCHEATS];
    if (g_set[k]) { if (!MEM8(va)) MEM8(va) = 1; was[k] = 1; }
    else if (was[k]) { MEM8(va) = 0; was[k] = 0; }
}

/* FFX-2's battle records, 0x17E0 each: +0x384 and +0x3B4 HP, +0x396 strength, +0x398 magic, +0x69C experience,
 * +0x6A0 u16 AP, +0x6A4 gil. What an enemy gives is its own, so it is changed once with the rest. */
#define REC2 0x17E0u
static const double HP[4] = { 1, 0.7, 1.5, 2.5 }, HIT[4] = { 1, 0.6, 1.4, 2.0 };   /* damage dealt: about strength cubed */
static uint32_t times32(uint32_t v, int k) { return v > 99999999u / (uint32_t)k ? 99999999u : v * (uint32_t)k; }

static uint32_t times16(uint32_t v, int k) { v *= (uint32_t)k; return v > 0xFFFF ? 0xFFFF : v; }

/* enemies already seen in this battle, by slot, and the rewards already changed, by where they are: enemies
 * of one kind can share them, and they can stay loaded from one battle to the next */
static struct { uint16_t id; uint32_t mhp; } g_foe[8];
static struct { uint32_t at; uint16_t gil, ap, over; } g_loot[32];
static unsigned g_nloot;

static void loot(uint32_t l) {
    int ap = g_set[C_AP], gil = g_set[C_GIL];
    if (ap == 1 && gil == 1) return;
    for (int i = 0; i < 32; i++)
        if (g_loot[i].at == l && MEM16(l) == g_loot[i].gil && MEM16(l + 2) == g_loot[i].ap && MEM16(l + 4) == g_loot[i].over) return;
    unsigned i = g_nloot++ % 32;
    g_loot[i].at = l;
    MEM16(l) = g_loot[i].gil = (uint16_t)times16(MEM16(l), gil);
    MEM16(l + 2) = g_loot[i].ap = (uint16_t)times16(MEM16(l + 2), ap);
    MEM16(l + 4) = g_loot[i].over = (uint16_t)times16(MEM16(l + 4), ap);
}

static void stat(uint32_t va, double k) {
    double v = floor(MEM8(va) * k + 0.5);
    MEM8(va) = (uint8_t)(v > 255 ? 255 : v < 1 && MEM8(va) ? 1 : v);
}

static void enemies(void) {
    uint32_t e = MEM32(ENEMY_PTR);
    if (!ok(e)) return;
    for (uint32_t i = 0; i < 8; i++) {
        uint32_t r = e + i * REC, mhp = MEM32(r + 0x594);
        uint16_t id = MEM16(r + 0xE);
        if (!MEM8(r + 0x16) || !mhp || (id >> 12) != 1) continue;      /* there, and a monster */
        if (g_foe[i].id == id && g_foe[i].mhp == mhp) continue;
        int level = g_set[C_LEVEL], again = g_foe[i].id == id && g_foe[i].mhp;   /* again: only its HP changed in the fight */
        if (level) {
            uint32_t hp = MEM32(r + 0x5D0);
            uint32_t m = (uint32_t)(mhp * HP[level] + 0.5);
            MEM32(r + 0x594) = m ? m : 1;
            MEM32(r + 0x5D0) = hp >= mhp ? MEM32(r + 0x594) : (uint32_t)(hp * HP[level] + 0.5);
            if (!again) stat(r + 0x5A8, cbrt(HIT[level])), stat(r + 0x5AA, cbrt(HIT[level]));
        }
        uint32_t l = MEM32(r + 0xF88);
        if (ok(l)) loot(l);
        fprintf(stderr, "[cheats] enemy %u (%04x): HP %u -> %u, strength %u, magic %u, AP %u, gil %u\n", i, id, mhp, MEM32(r + 0x594),
                MEM8(r + 0x5A8), MEM8(r + 0x5AA), ok(l) ? MEM16(l + 2) : 0, ok(l) ? MEM16(l) : 0);
        g_foe[i].id = id;
        g_foe[i].mhp = MEM32(r + 0x594);
    }
}

static void enemies2(void) {
    uint32_t e = MEM32(X2_ENEMY_PTR);
    if (!ok(e)) return;
    for (uint32_t i = 0; i < 8; i++) {
        uint32_t r = e + i * REC2, mhp = MEM32(r + 0x384);
        uint16_t id = MEM16(r + 4);
        if (MEM8(r + 0x1784) != 1 || !MEM8(r + 0x1788) || !mhp) continue;
        if (g_foe[i].id == id && g_foe[i].mhp == mhp) continue;
        int level = g_set[C_LEVEL], again = g_foe[i].id == id && g_foe[i].mhp;   /* again: only its HP changed in the fight */
        if (level) {
            uint32_t hp = MEM32(r + 0x3B4), m = (uint32_t)(mhp * HP[level] + 0.5);
            MEM32(r + 0x384) = m ? m : 1;
            MEM32(r + 0x3B4) = hp >= mhp ? MEM32(r + 0x384) : (uint32_t)(hp * HP[level] + 0.5);
            if (!again) stat(r + 0x396, cbrt(HIT[level])), stat(r + 0x398, cbrt(HIT[level]));
        }
        if (!again) {
            MEM32(r + 0x69C) = times32(MEM32(r + 0x69C), g_set[C_AP]);
            MEM16(r + 0x6A0) = (uint16_t)times16(MEM16(r + 0x6A0), g_set[C_AP]);
            MEM32(r + 0x6A4) = times32(MEM32(r + 0x6A4), g_set[C_GIL]);
        }
        fprintf(stderr, "[cheats] enemy %u (%04x): HP %u -> %u, strength %u, magic %u, EXP %u, AP %u, gil %u\n", i, id, mhp, MEM32(r + 0x384),
                MEM8(r + 0x396), MEM8(r + 0x398), MEM32(r + 0x69C), MEM16(r + 0x6A0), MEM32(r + 0x6A4));
        g_foe[i].id = id;
        g_foe[i].mhp = MEM32(r + 0x384);
    }
}

static void poll2(void) {
    flag(C_SAFE, 0x00DF68B8u);
    flag(C_MP, 0x00DF68C5u);
    flag(C_CRIT, 0x00DF68CCu);
    flag(C_RARE, 0x00DF68D5u);
    uint32_t p = MEM32(X2_PARTY_PTR), e = MEM32(X2_ENEMY_PTR);
    int fight = 0;
    for (uint32_t i = 0; i < 3 && ok(p); i++) fight |= MEM8(p + i * REC2 + 0x1784) == 1 && MEM32(p + i * REC2 + 0x384);
    for (uint32_t i = 0; i < 8 && ok(e); i++) fight |= MEM8(e + i * REC2 + 0x1784) == 1 && MEM32(e + i * REC2 + 0x384);
    if (!fight) { memset(g_foe, 0, sizeof g_foe); return; }
    if (g_set[C_AP] != 1 || g_set[C_GIL] != 1 || g_set[C_LEVEL]) enemies2();
}

/* every present */
void ffx_cheats_poll(void) {
    static int state;   /* 0 unknown, 1 neither game, 2 FFX, 3 FFX-2 */
    if (state == 0) {
        state = 1;
        if (!ffx_is_ffx() && !ffx_is_ffx2()) return;
        state = ffx_is_ffx() ? 2 : 3;
        const char *s = getenv("FFX_CHEATS");
        for (int k = 0; s && k < NCHEATS; k++) {
            ffx_cheat_set(k, atoi(s));
            s = strchr(s, ',');
            if (s) s++;
        }
    }
    if (state < 2 || !g_used) return;
    if (state == 3) { poll2(); return; }
    flag(C_SAFE, 0x0112A8F9u);
    flag(C_MP, 0x0112A901u);
    flag(C_CRIT, 0x0112A90Du);
    flag(C_RARE, 0x0112A911u);
    if (MEM8(BATTLE_MAIN) == 0 && MEM8(BATTLE_PHASE) == 0) { memset(g_foe, 0, sizeof g_foe); return; }
    if (g_set[C_AP] != 1 || g_set[C_GIL] != 1 || g_set[C_LEVEL]) enemies();
    uint32_t p = MEM32(PARTY_PTR);
    if (g_set[C_OVERDRIVE] && ok(p))
        for (uint32_t i = 0; i < 18; i++) {
            uint32_t r = p + i * REC;
            if (MEM32(r + 0x594) && MEM8(r + 0x5BC) < MEM8(r + 0x5BD)) MEM8(r + 0x5BC) = MEM8(r + 0x5BD);
        }
}
