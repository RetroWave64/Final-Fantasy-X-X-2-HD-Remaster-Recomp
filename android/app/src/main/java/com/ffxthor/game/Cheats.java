package com.ffxthor.game;

import android.content.SharedPreferences;

/** Cheats and difficulty: what the Options menu and the Cheats page of FFX's bottom screen both offer. The
 *  game's side is ffx_cheats.c, ffx_turbo.c and ffx_tweaks.c; the numbers are those of BattlePanel.nativeCheat. */
final class Cheats {
    final int id;                /* nativeCheat's */
    final String key, name, says, note;
    final String[] choices;
    final int[] values;          /* what the game is told, by choice */

    private Cheats(int id, String key, String name, String says, String note, String[] choices, int... values) {
        this.id = id; this.key = key; this.name = name; this.says = says; this.note = note; this.choices = choices; this.values = values;
    }

    private static final String[] ONOFF = { "Off", "On" }, TIMES = { "1x", "2x", "5x", "10x", "100x" };

    static final Cheats[] ALL = {
        new Cheats(7, "difficulty", "Difficulty", "How tough enemies are. Hard gives them 1.5 times the HP and hits harder; Very hard 2.5 times the HP and about twice the damage.",
                "Counts from the next battle.", new String[] { "Normal", "Easy", "Hard", "Very hard" }, 0, 1, 2, 3),
        new Cheats(5, "cheat_ap", "AP", "More AP from every enemy, and EXP in FFX-2.", "Counts from the next battle.", TIMES, 1, 2, 5, 10, 100),
        new Cheats(6, "cheat_gil", "Gil", "More gil from every enemy.", "Counts from the next battle.", TIMES, 1, 2, 5, 10, 100),
        new Cheats(0, "cheat_safe", "No damage", "Enemies can't take HP from your party.", "They can still cause ailments.", ONOFF, 0, 1),
        new Cheats(1, "cheat_mp", "Free MP", "Magic and skills cost no MP.", "", ONOFF, 0, 1),
        new Cheats(3, "cheat_crit", "Always critical", "Every attack that can be a critical hit is one.", "Enemies' attacks too.", ONOFF, 0, 1),
        new Cheats(4, "cheat_rare", "Rare items", "Steals and drops are always the rare item.", "", ONOFF, 0, 1),
        new Cheats(2, "cheat_od", "Overdrive ready", "Everyone's Overdrive gauge stays full in battle, aeons' too.", "", ONOFF, 0, 1),
        new Cheats(10, StartActivity.ENCOUNTERS, "Random battles", "How often battles start while you walk. 10x is the game's own setting for more of them. Story battles always start.",
                "With None you miss the AP and gil. 10x ignores No Encounters gear.", new String[] { "Normal", "None", "10x" }, 1, 0, 2),
        new Cheats(11, StartActivity.SHARED_AP, "Shared AP", "Everyone in the party earns AP from a battle, even without taking a turn.",
                "Anyone knocked out at the end still earns none.", ONOFF, 0, 1),
    };

    /** FFX-2 has no Overdrives, and its random battles and AP sharing are not ours to change. */
    boolean both() { return id != 2 && id < 8; }

    /** The choice kept; Shared AP is kept as yes or no, as it was before there were others. */
    int get(SharedPreferences p) {
        int i = id == 11 ? p.getBoolean(key, false) ? 1 : 0 : p.getInt(key, 0);
        return i >= 0 && i < values.length ? i : 0;
    }

    void set(SharedPreferences p, int i) {
        if (id == 11) p.edit().putBoolean(key, i == 1).apply();
        else p.edit().putInt(key, i).apply();
    }

    /** FFX_CHEATS: the values of 0..7 in order. */
    static String line(SharedPreferences p) {
        int[] v = new int[8];
        for (Cheats c : ALL) if (c.id < 8) v[c.id] = c.values[c.get(p)];
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 8; i++) b.append(i > 0 ? "," : "").append(v[i]);
        return b.toString();
    }
}
