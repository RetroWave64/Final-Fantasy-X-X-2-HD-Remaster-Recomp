package com.ffxthor.game;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The mods there are, each with its own switch (Options > Mods). A mod is a folder in `mods`, put there as it
 *  was unpacked: the game's files are looked for inside it. `mods` can be in the folder of the player's own copy
 *  of the game, the one they picked, beside FFX.exe, or in the app's own folder. Files put straight into
 *  data/mods there, as on PC, count as one more mod. The list's order counts: of two mods with the same file the
 *  upper one's is used. The picked folder has no path: its files are asked for one by one through Android, so it
 *  is looked at away from the screen's thread. The game's side (ffx_mods.c, ffx_face.c) asks for tell(). */
final class Mods {
    static final String FOLDER = "mods", KEY = "mod:", ADDED = "added:", THEIRS = "folder:";
    private static final int DEEP = 5, MANY = 20000;

    /** A file or folder, in the app's folder or in the picked one. */
    private static abstract class Node {
        String name; boolean dir; long size;
        private List<Node> in;
        abstract List<Node> look();
        final List<Node> children() {     /* by name; looked up once */
            if (in == null) { in = dir ? look() : List.of(); in.sort((a, b) -> a.name.compareToIgnoreCase(b.name)); }
            return in;
        }
        final Node child(String n) { for (Node x : children()) if (x.name.equalsIgnoreCase(n)) return x; return null; }
        abstract InputStream open(Context c) throws IOException;
    }
    private static final class Plain extends Node {
        final File f;
        Plain(File f) { this.f = f; name = f.getName(); dir = f.isDirectory(); size = dir ? 0 : f.length(); }
        @Override List<Node> look() {
            List<Node> out = new ArrayList<>();
            File[] l = f.listFiles();
            if (l != null) for (File x : l) if (!x.getName().startsWith(".")) out.add(new Plain(x));
            return out;
        }
        @Override InputStream open(Context c) throws IOException { return new java.io.FileInputStream(f); }
    }
    private static final class Doc extends Node {
        final ContentResolver cr; final Uri tree; final String id;
        Doc(ContentResolver cr, Uri tree, String id, String name, boolean dir, long size) { this.cr = cr; this.tree = tree; this.id = id; this.name = name; this.dir = dir; this.size = size; }
        Uri uri() { return DocumentsContract.buildDocumentUriUsingTree(tree, id); }
        @Override List<Node> look() {
            List<Node> out = new ArrayList<>();
            String[] cols = { Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE };
            try (Cursor q = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), cols, null, null, null)) {
                while (q != null && q.moveToNext()) {
                    String n = q.getString(1);
                    if (n != null && !n.startsWith(".")) out.add(new Doc(cr, tree, q.getString(0), n, Document.MIME_TYPE_DIR.equals(q.getString(2)), q.isNull(3) ? 0 : q.getLong(3)));
                }
            } catch (Exception e) {       /* the drive is away, the folder renamed or the permission gone */
                android.util.Log.i("ffx", "mods: a folder is not there: " + e);
            }
            return out;
        }
        @Override InputStream open(Context c) throws IOException {
            try { return cr.openInputStream(uri()); } catch (RuntimeException e) { throw new IOException(e); }
        }
    }

    static final class Mod {
        String id, name;                  /* what its switch is kept by; how it is shown */
        boolean theirs, loose;            /* in the player's own folder; lying straight in data/mods */
        private Node root;                /* where ffx_data and its like are; null: nothing of a game found */
        int game;                         /* OptionsMenu.BOTH, X or X2 */
        private final List<Node> faces = new ArrayList<>();
        final Set<String> rigs = new HashSet<>();      /* whose bone files it has: "lulu" */
        boolean usable() { return root != null; }
        volatile Seen seen;               /* what is inside, once it has been read */
    }
    private static final class Seen { final Set<String> files = new HashSet<>(); long bytes; }

    private static volatile List<Mod> found = new ArrayList<>();      /* the picked folder's, as last looked at */
    static volatile boolean looking;

    /** What can be said at once: the app's own folder, and the picked one as it was last time. */
    static List<Mod> list(Context c) {
        List<Mod> out = new ArrayList<>();
        in(new Plain(Games.folder(c)), false, "", out);
        out.addAll(found);
        return sorted(c, out);
    }

    /** As the menu shows them, and as they count: by game; the zip added last first, as on PC, where what is unpacked
     *  last replaces the rest; then by name; files without a mod's folder last. */
    private static List<Mod> sorted(Context c, List<Mod> l) {
        SharedPreferences p = c.getSharedPreferences(StartActivity.PREFS, Context.MODE_PRIVATE);
        java.util.Map<Mod, Long> at = new java.util.IdentityHashMap<>();
        for (Mod m : l) at.put(m, p.getLong(ADDED + m.id, 0));
        l.sort((a, b) -> a.game != b.game ? a.game - b.game : a.loose != b.loose ? (a.loose ? 1 : -1)
                : !at.get(a).equals(at.get(b)) ? Long.compare(at.get(b), at.get(a)) : a.name.compareToIgnoreCase(b.name));
        return l;
    }

    /** Looks at the picked folder again; done runs on the screen's thread afterwards. */
    static void look(Context c, Runnable done) {
        Context app = c.getApplicationContext();
        looking = !games(app).isEmpty();
        if (!looking) { found = new ArrayList<>(); return; }
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            List<Mod> l = theirs(app);
            h.post(() -> { found = l; looking = false; done.run(); });
        }, "mods-folder").start();
    }

    /** Whether two lists show the same. */
    static String sign(List<Mod> l) {
        StringBuilder s = new StringBuilder();
        for (Mod m : l) s.append(m.id).append('|').append(m.game).append('\n');
        return s.toString();
    }

    private static List<Mod> theirs(Context c) {
        List<Mod> out = new ArrayList<>();
        for (Uri t : games(c)) {
            Node top = new Doc(c.getContentResolver(), t, DocumentsContract.getTreeDocumentId(t), "", true, 0);
            List<Node> at = new ArrayList<>();
            if (hasExe(top)) at.add(top);
            else for (Node x : top.children()) if (x.dir && hasExe(x)) at.add(x);   /* the folder above the games', as in GameFolder */
            for (Node x : at) in(x, true, at.size() > 1 ? x.name : "", out);
        }
        return out;
    }

    private static boolean hasExe(Node n) {
        for (Games.Game g : Games.ALL) if (n.child(g.exe) != null) return true;
        return false;
    }

    /** The folders picked: those a game plays from, and the last one picked (its files may have been copied into the app). */
    private static Set<Uri> games(Context c) {
        Set<Uri> out = new java.util.LinkedHashSet<>();
        for (Uri u : Picked.all(c)) out.add(DocumentsContract.buildTreeDocumentUri(u.getAuthority(), DocumentsContract.getTreeDocumentId(u)));
        UriPermission last = null;
        for (UriPermission p : c.getContentResolver().getPersistedUriPermissions())
            if (p.isReadPermission() && DocumentsContract.isTreeUri(p.getUri()) && (last == null || p.getPersistedTime() > last.getPersistedTime())) last = p;
        if (last != null) out.add(last.getUri());
        return out;
    }

    /** The mods in a game's folder, or in the app's. beside: this folder's name, when each game has one of its own. */
    private static void in(Node top, boolean theirs, String beside, List<Mod> out) {
        String own = theirs ? THEIRS : "";
        Node mods = top.child(FOLDER), data = top.child("data"), loose = data == null ? null : data.child("mods");
        if (mods != null) for (Node f : mods.children()) if (f.dir) add(out, of(f, own + f.name, tidy(f.name), theirs));
        if (loose != null && holdsGame(loose)) {
            Mod m = beside.isEmpty() ? of(loose, own, "Files in data/mods", theirs) : of(loose, own + "data/mods in " + beside, "Files in data/mods (" + beside + ")", theirs);
            m.loose = true;
            Node modules = top.child("modules");
            if (modules != null) faces(modules, 0, m.faces);
            for (Node d : m.faces) for (Node r : rigs(d)) m.rigs.add(r.name.substring(0, r.name.length() - 4).toLowerCase(Locale.ROOT));
            add(out, m);
        }
    }
    private static void add(List<Mod> out, Mod m) { for (Mod o : out) if (o.id.equals(m.id)) return; out.add(m); }

    private static Mod of(Node f, String id, String name, boolean theirs) {
        Mod m = new Mod();
        m.id = id;
        m.name = name;
        m.theirs = theirs;
        m.root = root(f);
        faces(f, 0, m.faces);
        for (Node d : m.faces) for (Node r : rigs(d)) m.rigs.add(r.name.substring(0, r.name.length() - 4).toLowerCase(Locale.ROOT));
        boolean x = false, x2 = false;
        if (m.root != null) {
            Node ps2 = m.root.child("ffx_ps2");
            x = m.root.child("ffx_data") != null || ps2 != null && ps2.child("ffx") != null;
            x2 = m.root.child("ffx-2_data") != null || ps2 != null && ps2.child("ffx2") != null;
        }
        m.game = x == x2 ? OptionsMenu.BOTH : x ? OptionsMenu.X : OptionsMenu.X2;
        return m;
    }

    /** A download's name as it is shown: without the site's numbers behind it, and no longer than a row. */
    static String tidy(String s) {
        String t = plain(s).replaceAll("(?i)\\s*[(\\[]\\s*External File Loader\\s*[)\\]]", "").trim();      /* how it is loaded on PC; says nothing here */
        if (t.isEmpty()) t = plain(s);
        return t.length() <= 40 ? t : t.substring(0, 39).trim() + "\u2026";
    }
    private static String plain(String s) {
        String t = s.replaceAll("\\s+\\d+\\s+[\\w.]+\\s+\\d{4}-\\d\\d-\\d\\dT.*$", "").replaceAll("-\\d+(-\\w+)*-\\d{10}$", "").replace('_', ' ').trim();
        return t.isEmpty() ? s : t;
    }

    private static boolean holdsGame(Node f) {
        for (Node x : f.children()) if (x.dir && (x.name.equalsIgnoreCase("ffx_data") || x.name.equalsIgnoreCase("ffx-2_data") || x.name.equalsIgnoreCase("ffx_ps2"))) return true;
        return false;
    }

    /** The folder that holds ffx_data or its like: the nearest one, and of several there the first by name. */
    private static Node root(Node top) {
        List<Node> now = List.of(top);
        for (int d = 0; d < DEEP && !now.isEmpty(); d++) {
            List<Node> next = new ArrayList<>();
            for (Node f : now) {
                if (holdsGame(f)) return f;
                for (Node x : f.children()) if (x.dir) next.add(x);
            }
            now = next;
        }
        return null;
    }

    /** Folders with the bone files of the PS2 characters (ffx_face.c). */
    private static void faces(Node f, int d, List<Node> out) {
        if (d < DEEP) for (Node x : f.children()) {
            if (!x.dir || x.name.toLowerCase(Locale.ROOT).startsWith("ffx")) continue;
            if (x.name.equalsIgnoreCase("restoreps2") && !rigs(x).isEmpty()) out.add(x);
            else faces(x, d + 1, out);
        }
    }
    private static List<Node> rigs(Node dir) {
        List<Node> out = new ArrayList<>();
        for (Node x : dir.children()) if (!x.dir && x.name.toLowerCase(Locale.ROOT).endsWith(".rig")) out.add(x);
        return out;
    }

    static boolean on(SharedPreferences p, Mod m) { return p.getBoolean(KEY + m.id, true); }

    /** For the running game, on its own thread: the mods that are on, in their order, a line each. A folder with a
     *  path is that path, and the game looks through it; one without is "content:", then a line for each of its files:
     *  a tab, size, tab, address, tab, name. "rig:" and a folder: bone files, brought into the app where they had no path. */
    static String tell(Context c) {
        long t = System.nanoTime();
        List<Mod> all = new ArrayList<>();
        in(new Plain(Games.folder(c)), false, "", all);
        all.addAll(theirs(c));
        SharedPreferences p = c.getSharedPreferences(StartActivity.PREFS, Context.MODE_PRIVATE);
        StringBuilder s = new StringBuilder();
        int[] n = { 0 };
        int faces = 0;
        for (Mod m : sorted(c, all)) {
            if (m.root == null || !on(p, m)) continue;
            if (m.root instanceof Plain) s.append(((Plain) m.root).f.getPath()).append('\n');
            else { s.append("content:\n"); for (Node x : m.root.children()) if (x.dir && x.name.toLowerCase(Locale.ROOT).startsWith("ffx")) files(x, x.name, 0, s, n); }
            for (Node f : m.faces) {
                File d = f instanceof Plain ? ((Plain) f).f : new File(c.getCacheDir(), "rigs/" + faces++);
                if (!(f instanceof Plain)) try { bring(c, f, d); } catch (IOException e) { android.util.Log.w("ffx", "mods: bone files not read: " + e); continue; }
                s.append("rig:").append(d.getPath()).append('\n');
            }
        }
        android.util.Log.i("ffx", "mods: looked through in " + (System.nanoTime() - t) / 1000000 + " ms, " + n[0] + " files in the picked folder");
        return s.toString();
    }

    private static void files(Node f, String rel, int d, StringBuilder s, int[] n) {
        if (d < 24) for (Node x : f.children()) {
            if (n[0] >= MANY) return;
            if (x.dir) { files(x, rel + "/" + x.name, d + 1, s, n); continue; }
            if (x.size <= 0 || x.size > Integer.MAX_VALUE || x.name.indexOf('\n') >= 0 || !(x instanceof Doc)) continue;
            s.append('\t').append(x.size).append('\t').append(((Doc) x).uri()).append('\t').append(rel).append('/').append(x.name).append('\n');
            n[0]++;
        }
    }

    private static void bring(Context c, Node from, File to) throws IOException {
        File[] old = to.listFiles();
        if (old != null) for (File x : old) x.delete();
        to.mkdirs();
        int k = 0;
        for (Node x : rigs(from)) {
            if (x.size > 4 << 20) continue;
            try (InputStream i = x.open(c); OutputStream o = new java.io.FileOutputStream(new File(to, k++ + ".rig"))) {
                if (i == null) throw new IOException(x.name);
                byte[] b = new byte[65536];
                for (int r; (r = i.read(b)) > 0; ) o.write(b, 0, r);
            }
        }
    }

    /** A file of a mod in the picked folder, opened for the game (ffx_mods.c), or -1. */
    static int open(Context c, String uri) {
        try { return Picked.open(c, Uri.parse(uri)).detachFd(); }
        catch (Exception e) { android.util.Log.w("ffx", "a mod's file not opened: " + e); return -1; }
    }

    /** Reads what is in each mod, away from the screen's thread; done runs on that thread afterwards. */
    static void read(List<Mod> mods, Runnable done) {
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        Thread t = new Thread(() -> {
            for (Mod m : mods) {
                if (m.seen != null && m.theirs) continue;      /* read before, and slow to read */
                Seen s = new Seen();
                if (m.root != null) walk(m.root, "", 0, s);
                m.seen = s;
                h.post(done);
            }
        }, "mods");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void walk(Node f, String rel, int d, Seen s) {
        if (d < 24) for (Node x : f.children()) {
            String n = x.name.toLowerCase(Locale.ROOT);
            if (s.files.size() >= MANY) return;
            if (d == 0 && !(x.dir && n.startsWith("ffx"))) continue;     /* a read-me beside the game's folders */
            if (x.dir) { walk(x, rel + n + "/", d + 1, s); continue; }
            s.files.add(rel + n);
            s.bytes += x.size;
        }
    }

    private static final Map<String, Integer> shared = new HashMap<>();
    private static int same(Mod a, Mod b) {
        return shared.computeIfAbsent(a.id + "\n" + b.id + "\n" + a.seen.files.size() + "\n" + b.seen.files.size(), k -> {
            int n = 0;
            for (String s : a.seen.files) if (b.seen.files.contains(s)) n++;
            return n;
        });
    }

    /** A line about a mod for the bottom screen. */
    static String about(SharedPreferences p, List<Mod> all, Mod m) {
        if (m.root == null) return "Nothing for either game found in this folder, so it does nothing.";
        if (!p.getBoolean(StartActivity.MODS, true)) return "All mods are off at the top of this page.";
        Seen s = m.seen;
        if (s == null) return "Looking at its files\u2026";
        for (Mod o : all) {
            if (o == m) break;
            int n = o.seen == null || !on(p, o) || !on(p, m) ? 0 : same(m, o);
            if (n > 0) return n + (n == 1 ? " file is" : " files are") + " also in " + o.name + ". That one is higher in the list, so its files are used.";
        }
        double mb = s.bytes / 1048576.0;
        return s.files.size() + (s.files.size() == 1 ? " file, " : " files, ") + (mb < 10 ? String.format(Locale.ROOT, "%.1f", mb) : Math.round(mb)) + " MB.";
    }

    // ---------------------------------------------------------------- a mod from a downloaded zip

    static volatile String adding = "", said = "";       /* what is being added; how the last one went */

    private static final class Problem extends Exception { Problem(String s) { super(s); } }

    /** Unpacks the zips the player chose, each into a folder of its own in the app's `mods`, in place of an older one of
     *  that name. Programs in them are left out: they can't run here. One that fails does not stop the others. done runs
     *  on the screen's thread, also on the way. */
    static void add(Context c, List<Uri> zips, Runnable done) {
        if (!adding.isEmpty()) return;
        Context app = c.getApplicationContext();
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        int n = zips.size();
        adding = n == 1 ? "Adding the mod\u2026" : "Adding mod 1 of " + n + "\u2026";
        said = "";
        h.post(done);
        new Thread(() -> {
            File dir = new File(Games.folder(app), FOLDER), part = new File(dir, ".adding");
            String last = "", wrong = "";
            List<Uri> done1 = new ArrayList<>();
            int good = 0;
            for (int i = 0; i < n; i++) {
                String now = "Adding mod " + (i + 1) + " of " + n + "\u2026", name = "";
                if (i > 0) h.post(() -> { adding = now; done.run(); });
                try {
                    name = nameOf(app, zips.get(i));
                    last = unpack(app, zips.get(i), name, dir, part);
                    good++;
                    if (deletable(app, zips.get(i))) done1.add(zips.get(i));
                } catch (Exception e) {
                    if (!(e instanceof Problem)) android.util.Log.w("ffx", "mods: zip not added", e);
                    String why = e instanceof Problem ? e.getMessage() : "The zip could not be read. Download it again, or unpack it and copy the folder.";
                    if (wrong.isEmpty()) wrong = n == 1 ? why : tidy(name.replaceAll("(?i)\\.zip$", "")) + ": " + why;
                }
                delete(part);
            }
            String end = n == 1 ? (good == 1 ? last : wrong) : good == n ? (n == 2 ? "Both" : "All " + n) + " mods are added and on. They count from the next game start." : good + " of " + n + " added. " + wrong;
            h.post(() -> { adding = ""; said = end; spare = done1; done.run(); });
        }, "mods-add").start();
    }

    /** The zips of the last time that are in place and could be deleted, until the player has been asked. */
    static List<Uri> spare = new ArrayList<>();

    private static boolean deletable(Context c, Uri zip) {
        try (Cursor q = c.getContentResolver().query(zip, new String[] { Document.COLUMN_FLAGS }, null, null, null)) {
            return q != null && q.moveToFirst() && (q.getInt(0) & Document.FLAG_SUPPORTS_DELETE) != 0;
        } catch (Exception e) { return false; }
    }
    /** Deletes the zips the player said yes to. done runs on the screen's thread. */
    static void deleteZips(Context c, List<Uri> zips, Runnable done) {
        Context app = c.getApplicationContext();
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            int n = 0;
            for (Uri u : zips) try { if (DocumentsContract.deleteDocument(app.getContentResolver(), u)) n++; }
            catch (Exception e) { android.util.Log.w("ffx", "mods: zip not deleted", e); }
            String end = n < zips.size() ? "Android did not let the app delete " + (zips.size() == 1 ? "the zip." : zips.size() - n + " of the zips.") : n == 1 ? "The zip is deleted. The mod stays." : "The zips are deleted. The mods stay.";
            h.post(() -> { said = end; done.run(); });
        }, "mods-zips").start();
    }

    private static String nameOf(Context c, Uri zip) {
        try (Cursor q = c.getContentResolver().query(zip, new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (q != null && q.moveToFirst() && q.getString(0) != null) return q.getString(0);
        }
        return "";
    }

    private static String unpack(Context c, Uri zip, String name, File dir, File part) throws Exception {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".7z") || lower.endsWith(".rar")) throw new Problem("Only zip files can be added. Unpack this one and copy its folder into mods.");
        name = plain(name.replaceAll("(?i)(\\.zip)?( \\(\\d+\\))?$", "").replaceAll("(?i)\\.zip$", "")).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("^[. ]+", "").trim();
        if (name.isEmpty()) name = "Mod";
        if (name.length() > 80) name = name.substring(0, 80).trim();
        delete(part);
        if (!part.mkdirs()) throw new IOException("no folder " + part);
        String in = part.getCanonicalPath() + "/";
        int n = 0, programs = 0;
        long total = 0;
        byte[] b = new byte[1 << 18];
        try (InputStream raw = c.getContentResolver().openInputStream(zip); java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.BufferedInputStream(raw, 1 << 18))) {
            for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.isDirectory()) continue;
                String rel = e.getName().replace('\\', '/'), l = rel.toLowerCase(Locale.ROOT);
                if (l.endsWith("/")) continue;
                if (l.endsWith(".dll") || l.endsWith(".exe")) { programs++; continue; }
                File f = new File(part, rel);
                if (!f.getCanonicalPath().startsWith(in)) throw new Problem("This zip has files that point outside its folder. It was not added.");
                if (++n > MANY * 2) throw new Problem("This zip has too many files. Unpack it and copy its folder into mods.");
                File up = f.getParentFile();
                if (!up.isDirectory() && !up.mkdirs()) throw new IOException("no folder " + up);
                try (OutputStream o = new java.io.FileOutputStream(f)) {
                    for (int r; (r = z.read(b)) > 0; ) {
                        if ((total += r) >> 26 != total - r >> 26 && part.getUsableSpace() < 512L << 20) throw new Problem("Not enough free space for this mod.");
                        o.write(b, 0, r);
                    }
                }
            }
        }
        if (n + programs == 0) throw new Problem("That is not a zip file, or it is empty.");
        if (of(new Plain(part), "", "", false).root == null)
            throw new Problem(programs > 0 ? "This mod is a program for Windows. It can't run here." : "There is nothing for FFX or FFX-2 in this zip.");
        String base = extra(new Plain(part), dir, name);
        if (base != null) { on(c, base); return tidy(name) + " is put into " + tidy(base) + ". It counts from the next game start."; }
        File to = new File(dir, name);
        List<File[]> away = new ArrayList<>();                /* older versions, also one copied in under its long name: aside until this one is in place */
        File[] have = dir.listFiles(File::isDirectory);
        boolean ok = true;
        if (have != null) for (File f : have) if (!f.getName().startsWith(".") && plain(f.getName()).equalsIgnoreCase(name)) {
            File old = new File(dir, ".old" + away.size());
            delete(old);
            if (!(ok = f.renameTo(old))) break;
            away.add(new File[] { f, old });
        }
        if (!ok || !part.renameTo(to)) {
            for (File[] a : away) a[1].renameTo(a[0]);
            throw new IOException("not put in place: " + to);
        }
        for (File[] a : away) delete(a[1]);
        boolean before = !away.isEmpty();
        on(c, name);
        return tidy(name) + (before ? " is updated." : " is added and on.") + " It counts from the next game start.";
    }

    /** A mod just added is on, also when an older one of that name was switched off, and counts before the others. */
    private static void on(Context c, String id) {
        c.getSharedPreferences(StartActivity.PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY + id, true).putLong(ADDED + id, System.currentTimeMillis()).apply();
    }

    /** An extra of a PS2 character (other hair) is meant to be unpacked over the character's main file. If this is one
     *  and its main file is here, that is done: the main file's name, else null and the zip is a mod of its own. */
    private static String extra(Plain part, File dir, String name) throws IOException {
        Mod x = of(part, "", "", false);
        boolean marked = name.toLowerCase(Locale.ROOT).replaceAll("[ _-]", "").contains("restoreps2") || part.child("RestorePS2") != null;
        if (!marked || !(x.root instanceof Plain)) return null;
        java.util.Map<String, File> files = new java.util.HashMap<>();
        plainFiles(((Plain) x.root).f, "", files);
        File[] have = dir.listFiles(File::isDirectory);
        if (have != null) for (File f : have) {
            if (f.getName().startsWith(".") || plain(f.getName()).equalsIgnoreCase(name)) continue;
            Mod m = of(new Plain(f), "", "", false);
            if (m.rigs.isEmpty() || !m.rigs.containsAll(x.rigs) || !(m.root instanceof Plain)) continue;
            java.util.Map<String, File> old = new java.util.HashMap<>();
            plainFiles(((Plain) m.root).f, "", old);
            if (!old.keySet().containsAll(files.keySet())) continue;
            for (Node d : x.faces) for (Node g : rigs(d)) for (Node e : m.faces) for (Node h : rigs(e))
                if (h.name.equalsIgnoreCase(g.name)) over(((Plain) g).f, ((Plain) h).f);
            for (java.util.Map.Entry<String, File> e : files.entrySet()) over(e.getValue(), old.get(e.getKey()));
            return f.getName();
        }
        return null;
    }
    private static void over(File from, File to) throws IOException {
        if (!from.renameTo(to)) throw new IOException("not replaced: " + to);
    }
    private static void plainFiles(File f, String rel, java.util.Map<String, File> out) {
        File[] in = f.listFiles();
        if (in != null) for (File x : in) {
            String r = rel + "/" + x.getName().toLowerCase(Locale.ROOT);
            if (x.isDirectory()) plainFiles(x, r, out); else out.put(r, x);
        }
    }

    /** One of this class's own folders and what is in it. */
    private static void delete(File f) {
        File[] in = f.isDirectory() && !java.nio.file.Files.isSymbolicLink(f.toPath()) ? f.listFiles() : null;
        if (in != null) for (File x : in) delete(x);
        f.delete();
    }

    private Mods() {}
}
