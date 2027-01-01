/* ffx_magicfix.c - spell effect data pointers above 2 GB (FFX).
 *
 * sub_007E3B70(dst, src) turns a spell's effect data from offsets into pointers when the data is
 * first used. One of its tables (src+0x18, count src+0x4C, entries of 16 bytes) is done in two
 * passes: the first turns a positive offset at +0xC into a pointer (src + off + [+8]); the second
 * takes any entry whose +0xC is then negative as an encoded reference and replaces it with a
 * value looked up by its low byte. On the PC the magic DLLs sit below 2 GB, so a pointer the
 * first pass made is never negative. Here they are lifted at addresses above 0x80000000
 * (tools/lift_magic.py), every such pointer looks negative, and the second pass destroyed it:
 * Rikku's Grenade (magic_0242) then handed the sound code 0x0FE01FEE and the game crashed.
 *
 * FFX-2 has the same function (sub_0067C9D0) with a different second pass: it replaces an entry
 * whose +0xC is below dst as a signed number (unless its top byte is F0/FF). With every address
 * under 2 GB on Windows that is an unsigned test; here a pointer above 2 GB into data whose dst
 * is below it looks smaller and would be destroyed the same way.
 *
 * The wrapper notes, before the call, which entries the first pass will turn into pointers and
 * what pointer each gets, and puts those pointers back after it.
 *
 * An encoded reference (0x80000003) means "the same as entry 3": the second pass copies that
 * entry's +0xC. When entry 3 held one of the pointers it had just destroyed, the copy is junk too:
 * the effect that opens Belgemine's fight on the Mi'ihen Highroad (magic_0568) handed the sound
 * code 0x13 and the game crashed (GitHub issue 4). So the references are done again afterwards, in
 * the game's order, from the pointers put back. 12 effects of FFX and 57 of FFX-2 have such. */
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include "win32hle.h"
#include "ffx_addr.h"

void (*HOOK_SPELL_DATA)(void (*lifted)(void));
void (*HOOK_SPELL_DATA_2)(void (*lifted)(void));

#define MAXE 4096
static uint32_t g_at[MAXE], g_val[MAXE], g_ref[MAXE], g_was[MAXE];
static int g_logged, g_ffx2;

static void h_fixup(void (*lifted)(void)) {
    uint32_t dst = MEM32(g_esp + 4), src = MEM32(g_esp + 8), n = 0, refs = 0, ents = 0;
    if (dst && src && !(src & 0xF) && MEM16(src + 0x40) == 0) {
        uint32_t count = MEM16(src + 0x4C);
        uint32_t offs = MEM32(src + 0x18) + src;
        ents = MEM32(dst + 0x18) + dst;
        for (uint32_t i = 0; i < count && n < MAXE; i++) {
            uint32_t off = MEM32(offs + 4 * i), e = ents + 0x10 * i;
            int32_t old8 = (int32_t)MEM32(e + 8), oldc = (int32_t)MEM32(e + 0xC);
            if (off && old8 < 0x100000 && MEM8(e) == 1 && oldc > 0) {
                uint32_t v = off + src + (uint32_t)old8;
                /* only those pass 2 can take here but not on Windows: above 2 GB, and (FFX-2) not below dst */
                if ((int32_t)v < 0 && (!g_ffx2 || v >= dst)) g_at[n] = e + 0xC, g_val[n] = v, n++;
            }
            uint32_t top = (uint32_t)oldc >> 24;
            if (MEM8(e) == 1 && oldc < 0 && (uint32_t)oldc != 0x80000000u && !(g_ffx2 && (top == 0xF0 || top == 0xFF)))
                if (refs < MAXE) g_ref[refs] = e + 0xC, g_was[refs] = (uint32_t)oldc, refs++;
        }
    }
    lifted();
    for (uint32_t k = 0; k < n; k++) MEM32(g_at[k]) = g_val[k];
    if (n && refs) {
        for (uint32_t k = 0; k < refs; k++) MEM32(g_ref[k]) = g_was[k];
        for (uint32_t k = 0; k < refs; k++) MEM32(g_ref[k]) = MEM32(ents + 0x10 * (g_was[k] & 0xFF) + 0xC);
    }
    if (n && g_logged < 8) { g_logged++; fprintf(stderr, "[magicfix] %u spell data pointers kept, %u references done again (data %08X)\n", n, n ? refs : 0, src); }
}

void ffx_magicfix_poll(void) {
    static int state;   /* 0 unknown, 1 off, 2 on */
    if (state) return;
    if (ffx_is_ffx()) HOOK_SPELL_DATA = h_fixup;
    else if (ffx_is_ffx2()) HOOK_SPELL_DATA_2 = h_fixup, g_ffx2 = 1;
    else { state = 1; return; }
    state = 2;
    fprintf(stderr, "[magicfix] on (%s)\n", g_ffx2 ? "FFX-2" : "FFX");
}
