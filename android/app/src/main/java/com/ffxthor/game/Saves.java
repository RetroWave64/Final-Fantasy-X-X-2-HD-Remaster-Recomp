package com.ffxthor.game;

import android.content.Context;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** Saves brought in from a PC: each file the player picks becomes one more save in its game's list. Nothing
 *  there is replaced. What a file is shows by its size and its check number, not its name. */
final class Saves {
    static final int SIZE_X = 26880, SIZE_X2 = 91808;
    static final int SLOTS = 200;                    /* the game's list */

    static File folder(Context c, boolean x2) {
        return new File(Games.folder(c), "User/Documents/Square Enix/FINAL FANTASY X&X-2 HD Remaster/FINAL FANTASY X" + (x2 ? "-2" : ""));
    }

    /** What is wrong with a file, or null for a save. */
    static String wrong(byte[] b) {
        if (b.length != SIZE_X && b.length != SIZE_X2) return "is not a save of the PC version of FFX or FFX-2";
        if (b.length == SIZE_X && (b[0x1A] != b[0x64F4] || b[0x1B] != b[0x64F5])) return "is damaged, or a save of something else";
        boolean some = false;
        for (int i = 0; i < 64; i++) some |= b[i] != 0;
        return some ? null : "is empty";
    }

    /** Takes the files in; what happened, for the player. */
    static String add(Context c, List<Uri> files) {
        int x = 0, x2 = 0;
        StringBuilder bad = new StringBuilder();
        Games.openSaves(c);
        for (Uri u : files) {
            String name = name(c, u), why;
            try {
                byte[] b = read(c, u);
                why = wrong(b);
                if (why == null) {
                    boolean two = b.length == SIZE_X2;
                    File to = free(folder(c, two), two);
                    if (to == null) why = "has no room: the list is full";
                    else {
                        put(to, b);
                        if (two) x2++; else x++;
                    }
                }
            } catch (IOException | SecurityException e) { why = "could not be read or copied"; }
            if (why != null) bad.append(bad.length() > 0 ? "\n" : "").append(name).append(' ').append(why).append('.');
        }
        Games.openSaves(c);
        String good = x + x2 == 0 ? "" : "Added " + (x > 0 ? x + (x == 1 ? " save" : " saves") + " to FFX" : "")
                + (x > 0 && x2 > 0 ? " and " : "") + (x2 > 0 ? x2 + (x2 == 1 ? " save" : " saves") + " to FFX-2" : "") + ". Your other saves are as they were.";
        return good + (good.isEmpty() || bad.length() == 0 ? "" : "\n\n") + bad;
    }

    /** The first place nothing is in, after the autosave's (number 0). */
    static File free(File dir, boolean x2) {
        for (int i = 1; i < SLOTS; i++) {
            File f = new File(dir, String.format(java.util.Locale.US, x2 ? "ffx2_%03d" : "ffx_%03d", i));
            if (!f.exists()) return f;
        }
        return null;
    }

    private static void put(File to, byte[] b) throws IOException {
        File part = new File(to.getParentFile(), to.getName() + ".part");
        try (FileOutputStream o = new FileOutputStream(part)) { o.write(b); o.getFD().sync(); }
        if (part.length() != b.length || !part.renameTo(to)) { part.delete(); throw new IOException(); }
    }

    private static byte[] read(Context c, Uri u) throws IOException {
        try (InputStream in = c.getContentResolver().openInputStream(u)) {
            if (in == null) throw new IOException();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0 && o.size() <= SIZE_X2; ) o.write(b, 0, n);   /* a larger file is no save */
            return o.toByteArray();
        }
    }

    private static String name(Context c, Uri u) {
        try (android.database.Cursor q = c.getContentResolver().query(u, new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (q != null && q.moveToFirst() && q.getString(0) != null) return q.getString(0);
        } catch (RuntimeException e) { /* a place that tells no names */ }
        return "A file";
    }
}
