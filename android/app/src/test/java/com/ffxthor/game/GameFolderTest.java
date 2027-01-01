package com.ffxthor.game;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** GameFolder on made-up folders: tools/app_folder_test.sh. */
public final class GameFolderTest {
    static int bad, ran;
    static final String DLLS = "msvcr110.dll msvcp110.dll fmodex.dll fmod_event.dll iggy_w32.dll ";

    /** The folder's contents from its paths, "x/" being an empty folder; * stands for the five DLLs, # for spells. */
    static List<GameFolder.Item> list(String[] paths, String at) {
        TreeSet<String> seen = new TreeSet<>();
        for (String p : paths) {
            if (!p.startsWith(at)) continue;
            String r = p.substring(at.length());
            if (r.isEmpty()) continue;
            int k = r.indexOf('/');
            seen.add(k < 0 ? r : r.substring(0, k + 1));
        }
        List<GameFolder.Item> out = new ArrayList<>();
        for (String s : seen) {
            boolean d = s.endsWith("/");
            out.add(new GameFolder.Item(at + s, d ? s.substring(0, s.length() - 1) : s, d, d ? -1 : 1));
        }
        return out;
    }

    static String[] paths(String text) {
        List<String> out = new ArrayList<>();
        for (String t : text.trim().split("\\s+")) {
            if (t.isEmpty()) continue;
            if (t.endsWith("*")) for (String d : DLLS.trim().split(" ")) out.add(t.substring(0, t.length() - 1) + d);
            else if (t.endsWith("#")) for (int i = 0; i < 581; i++) out.add(t.substring(0, t.length() - 1) + "m" + i + ".dll");
            else out.add(t);
        }
        return out.toArray(new String[0]);
    }

    static void is(String name, String text, String want) {
        String[] p = paths(text);
        String got;
        try {
            StringBuilder s = new StringBuilder();
            for (GameFolder.Found f : GameFolder.look(id -> list(p, id), ""))
                s.append(f.exe.id).append(' ').append(f.vbf.id).append(' ').append(f.spells.get(0).id.replaceAll("m\\d+\\.dll$", "")).append(' ')
                        .append(f.spells.size()).append('/').append(f.dlls.size()).append("; ");
            got = s.toString().trim();
        } catch (GameFolder.Missing e) { got = "! " + e.getMessage(); }
        catch (Exception e) { got = "CRASH " + e; }
        ran++;
        boolean ok = want.startsWith("! ") ? got.startsWith("! ") && got.contains(want.substring(2)) : got.equals(want);
        if (!ok) bad++;
        System.out.println((ok ? "ok   " : "BAD  ") + name + (ok && !want.startsWith("! ") ? "" : ": " + got));
    }

    public static void main(String[] a) {
        String x = "FFX.exe * data/FFX_Data.vbf magicFiles/FFX/#", y = "FFX-2.exe * data/FFX2_Data.vbf magicFiles/FFX-2/#";
        String X = "FFX.exe data/FFX_Data.vbf magicFiles/FFX/ 581/5;", Y = "FFX-2.exe data/FFX2_Data.vbf magicFiles/FFX-2/ 581/5;";
        is("as on PC, FFX", x, X);
        is("as on PC, both", x + " " + y, X + " " + Y);
        is("the folder above", "Game/FFX.exe Game/* Game/data/FFX_Data.vbf Game/magicFiles/FFX/#", "Game/FFX.exe Game/data/FFX_Data.vbf Game/magicFiles/FFX/ 581/5;");
        is("loose, FFX", "FFX.exe * FFX_Data.vbf FFX/#", "FFX.exe FFX_Data.vbf FFX/ 581/5;");
        is("loose, FFX-2", "FFX-2.exe * FFX2_Data.vbf FFX-2/#", "FFX-2.exe FFX2_Data.vbf FFX-2/ 581/5;");
        is("loose, side by side", "FFX/FFX.exe FFX/* FFX/FFX_Data.vbf FFX/FFX/# FFX-2/FFX-2.exe FFX-2/* FFX-2/FFX2_Data.vbf FFX-2/FFX-2/#",
                "FFX/FFX.exe FFX/FFX_Data.vbf FFX/FFX/ 581/5; FFX-2/FFX-2.exe FFX-2/FFX2_Data.vbf FFX-2/FFX-2/ 581/5;");
        is("as on PC, side by side", "a/FFX.exe a/* a/data/FFX_Data.vbf a/magicFiles/FFX/# b/FFX-2.exe b/* b/data/FFX2_Data.vbf b/magicFiles/FFX-2/#",
                "a/FFX.exe a/data/FFX_Data.vbf a/magicFiles/FFX/ 581/5; b/FFX-2.exe b/data/FFX2_Data.vbf b/magicFiles/FFX-2/ 581/5;");
        is("half loose", "FFX.exe * FFX_Data.vbf magicFiles/FFX/#", "FFX.exe FFX_Data.vbf magicFiles/FFX/ 581/5;");
        is("other letter case", "ffx.EXE * DATA/ffx_data.VBF MagicFiles/ffx/#", "ffx.EXE DATA/ffx_data.VBF MagicFiles/ffx/ 581/5;");
        is("both exes, one game's files (Steam)", x + " FFX-2.exe", X);
        is("a broken copy beside a whole one", "a/FFX.exe b/FFX.exe b/* b/FFX_Data.vbf b/FFX/#", "b/FFX.exe b/FFX_Data.vbf b/FFX/ 581/5;");
        is("half moved out of the install folder",
                "FFX.exe FFX-2.exe * data/metamenu.vbf magicFiles/a.txt FFX/FFX.exe FFX/* FFX/FFX_Data.vbf FFX/FFX/# FFX2/FFX-2.exe FFX2/* FFX2/FFX2_Data.vbf FFX2/FFX-2/#",
                "FFX/FFX.exe FFX/FFX_Data.vbf FFX/FFX/ 581/5; FFX2/FFX-2.exe FFX2/FFX2_Data.vbf FFX2/FFX-2/ 581/5;");
        is("nothing listed", "", "! Android shows nothing");
        is("the spell folder", "#", "! only the spell files");
        is("the magicFiles folder", "FFX/# FFX-2/#", "! only the spell folders");
        is("the data folder", "FFX_Data.vbf", "! but not FFX.exe");
        is("no big file", "FFX.exe * FFX/#", "! FFX_Data.vbf is missing");
        is("no spells", "FFX.exe * FFX_Data.vbf", "! magicFiles/FFX is missing");
        is("exe alone", "FFX.exe", "! are missing");
        is("two folders up", "Games/Square/FFX/FFX.exe Music/a.mp3", "! It has: Games, Music.");
        is("another folder", "DCIM/a Download/b Movies/c Music/d Notes/e x.txt", "! and 2 more");
        System.out.println(ran + " run, " + bad + " bad");
        System.exit(bad == 0 ? 0 : 1);
    }
}
