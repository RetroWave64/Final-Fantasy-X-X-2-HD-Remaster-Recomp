package com.ffxthor.game;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Finds the games in the folder the player chose: laid out as on PC (data, magicFiles), or with
 *  the big file and the spell folder lying loose beside the exe; in the folder itself, or in the
 *  folders right inside it, one game in each if need be. Says what it did find when that is not
 *  enough. No Android in it, so tools/app_files_test.sh can run it on a PC. */
final class GameFolder {
    static final class Item {
        final String id, name; final boolean dir; final long size;
        Item(String id, String name, boolean dir, long size) { this.id = id; this.name = name; this.dir = dir; this.size = size; }
    }

    interface Lister { List<Item> in(String id) throws Exception; }

    /** What to say to the player, as it is. */
    static final class Missing extends Exception { Missing(String s) { super(s); } }

    /** A game whose exe, big file and spells are there; dlls: those of the shared files that are. */
    static final class Found {
        final Games.Game game;
        Item exe, vbf;
        List<Item> spells;
        final Map<String, Item> dlls = new LinkedHashMap<>();
        Found(Games.Game g) { game = g; }
    }

    static final String[] SHARED = { "msvcr110.dll", "msvcp110.dll", "fmodex.dll", "fmod_event.dll", "iggy_w32.dll" };

    private GameFolder() {}

    static Item find(List<Item> in, String name) {
        for (Item d : in) if (name.equalsIgnoreCase(d.name)) return d;
        return null;
    }
    private static Item file(List<Item> in, String name) { Item d = find(in, name); return d == null || d.dir ? null : d; }
    private static Item dir(List<Item> in, String name) { Item d = find(in, name); return d == null || !d.dir ? null : d; }
    private static String last(String path) { return path.substring(path.indexOf('/') + 1); }

    private static List<Item> dlls(List<Item> in) {
        List<Item> out = new ArrayList<>();
        for (Item d : in) if (!d.dir && d.name != null && d.name.toLowerCase(java.util.Locale.ROOT).endsWith(".dll")) out.add(d);
        return out;
    }

    /** The games there, at least one. */
    static List<Found> look(Lister l, String root) throws Exception {
        List<Item> top = l.in(root);
        if (top.isEmpty())
            throw new Missing("Android shows nothing in that folder. If a file app shows files there, take the card or drive out and put it in again, or restart the device. Then choose the folder again.");
        List<Found> out = new ArrayList<>();
        List<String> short_ = new ArrayList<>();
        List<List<Item>> under = null;
        for (Games.Game g : Games.ALL) {
            Found f = there(l, top, g, short_);
            if (f == null) {                             /* not in the folder itself, or not all of it: those right inside */
                if (under == null) {
                    under = new ArrayList<>();
                    for (Item d : top) if (d.dir && !"data".equalsIgnoreCase(d.name) && !"magicFiles".equalsIgnoreCase(d.name)) under.add(l.in(d.id));
                }
                for (List<Item> in : under) if ((f = there(l, in, g, short_)) != null) break;
            }
            if (f != null) out.add(f);
        }
        if (!out.isEmpty()) return out;
        if (!short_.isEmpty()) throw new Missing("That copy is not complete: " + short_.get(0));
        throw new Missing(noExe(top));
    }

    /** The game if all of it is there; if only its exe is, what is missing goes into short_. */
    private static Found there(Lister l, List<Item> in, Games.Game g, List<String> short_) throws Exception {
        if (file(in, g.exe) == null) return null;
        List<String> gone = new ArrayList<>();
        Found f = game(l, in, g, gone);
        if (f == null) short_.add(g.exe + " is there, but " + String.join(" and ", gone) + (gone.size() == 1 ? " is" : " are") + " missing.");
        return f;
    }

    private static Found game(Lister l, List<Item> in, Games.Game g, List<String> gone) throws Exception {
        Found f = new Found(g);
        f.exe = file(in, g.exe);
        Item data = dir(in, "data"), magic = dir(in, "magicFiles");
        if (data != null) f.vbf = file(l.in(data.id), last(g.data));
        if (f.vbf == null) f.vbf = file(in, last(g.data));
        Item spells = magic == null ? null : dir(l.in(magic.id), last(g.magic));
        if (spells != null) f.spells = dlls(l.in(spells.id));
        if (f.spells == null || f.spells.isEmpty()) {
            spells = dir(in, last(g.magic));
            if (spells != null) f.spells = dlls(l.in(spells.id));
        }
        for (String n : SHARED) { Item d = file(in, n); if (d != null) f.dlls.put(n, d); }
        if (f.vbf == null) gone.add(last(g.data));
        if (f.spells == null || f.spells.isEmpty()) gone.add("the spell folder magicFiles/" + last(g.magic));
        return gone.isEmpty() ? f : null;
    }

    private static String noExe(List<Item> top) {
        for (Games.Game g : Games.ALL)
            if (file(top, last(g.data)) != null)
                return "That folder has " + last(g.data) + " but not " + g.exe + ". Choose the folder that has " + g.exe + " in it: often the one above.";
        if (dlls(top).size() > 100)
            return "That folder has only the spell files. Go back and choose the folder that has FFX.exe or FFX-2.exe in it.";
        for (Item d : top)
            if (d.dir && ("FFX".equalsIgnoreCase(d.name) || "FFX-2".equalsIgnoreCase(d.name)) && top.size() <= 2)
                return "That folder has only the spell folders. Go back and choose the folder that has FFX.exe or FFX-2.exe in it.";
        StringBuilder s = new StringBuilder("FFX.exe and FFX-2.exe are not in that folder, nor in the folders right inside it. It has: ");
        for (int i = 0; i < top.size() && i < 4; i++) {
            String n = String.valueOf(top.get(i).name);
            s.append(i == 0 ? "" : ", ").append(n.length() > 30 ? n.substring(0, 29) + "..." : n);
        }
        if (top.size() > 4) s.append(" and ").append(top.size() - 4).append(" more");
        return s.append(". Choose the folder that has the exe in it.").toString();
    }
}
