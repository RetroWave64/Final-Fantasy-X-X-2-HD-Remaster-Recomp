/* ffx_tweaks.c - small FFX options that only set the game's own values (docs/ffx-battle-options.md):
 *   FFX_HIDE_HUD=1   the top screen's battle display goes: the party's HP and MP by the game's own switch
 *                    for it, the turn order by moving its window off the right edge. Its left and right
 *                    edges are two constants that only its drawing routine reads. Commands, help, enemy
 *                    names and damage stay. GameActivity sets it only when the bottom screen shows both.
 *   FFX_ENCOUNTERS   0 no random battles, 2 the game's own "more" setting (steps count ten times, and No
 *                    Encounters gear is passed by); anything else leaves the game alone. Battles the
 *                    story starts do not ask.
 *   FFX_HIDE_MAP=1   the top screen's mini-map goes, by the game's own switch for it, which only a debug tool
 *                    of the game's sets. Where the area fills its map in as one walks it stays: the game does
 *                    that while drawing it. GameActivity sets it only when the bottom screen has the map.
 * Names of the values: ffx-rust (yutamago) and Fahrenheit; ACKNOWLEDGMENTS.md. */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "win32hle.h"
#include "ffx_addr.h"

static float getf(uint32_t va) { float f; memcpy(&f, hle_ptr(va), 4); return f; }
static void setf(uint32_t va, float f) { memcpy(hle_ptr(va), &f, 4); }

static volatile int rate = 1;
int ffx_encounters_get(void) { return rate; }
void ffx_encounters_set(int r) { if (r >= 0 && r <= 2) rate = r; }

/* every present */
void ffx_tweaks_poll(void) {
    static int state, hide, map, was = 1;   /* state: 0 unknown, 1 nothing to do, 2 on */
    if (state == 0) {
        state = 1;
        if (!ffx_is_ffx()) return;
        const char *h = getenv("FFX_HIDE_HUD"), *e = getenv("FFX_ENCOUNTERS"), *m = getenv("FFX_HIDE_MAP");
        hide = h && *h == '1';
        map = m && *m == '1';
        if (e && (*e == '0' || *e == '2')) rate = *e - '0';
        if (hide) {
            float l = getf(CTB_WIN_LEFT), r = getf(CTB_WIN_RIGHT);
            if (l == 1637.0f && r == 1765.0f) setf(CTB_WIN_LEFT, l + 4000.0f), setf(CTB_WIN_RIGHT, r + 4000.0f);
            else fprintf(stderr, "[tweaks] turn order window at %f..%f, not as expected: left alone\n", l, r);
        }
        if (hide || map || rate != 1) state = 2, fprintf(stderr, "[tweaks] battle display %s, mini-map %s, random battles %s\n",
                hide ? "hidden" : "shown", map ? "hidden" : "shown", rate == 0 ? "off" : rate == 2 ? "more" : "normal");
    }
    if (!ffx_is_ffx()) return;
    if (rate != 1 && MEM32(ENCOUNT_MODE) != (uint32_t)rate) MEM32(ENCOUNT_MODE) = (uint32_t)rate;
    else if (rate == 1 && was != 1) MEM32(ENCOUNT_MODE) = 1;   /* chosen back while playing */
    was = rate;
    if (state != 2) return;
    if (hide && MEM8(PARTY_WIN_SHOWN)) MEM8(PARTY_WIN_SHOWN) = 0;
    if (map) {
        uint32_t sys = MEM32(YN_MAP_SYSTEM), guide = sys >= 0x10000u && sys < 0x7FFF0000u ? MEM32(sys + 4) : 0;
        uint32_t on = guide >= 0x10000u && guide < 0x7FFF0000u && MEM32(guide + 0x70) != 0;
        if (MEM32(GUIDE_ON) != on) {
            MEM32(GUIDE_ON) = on;
            uint32_t v = MEM32(MINIMAP_VIEW);
            if (!on && v >= 0x10000u && v < 0x7FFF0000u) MEM8(v + 0x78) = 0;   /* nothing of it left on the screen */
        }
    }
}
