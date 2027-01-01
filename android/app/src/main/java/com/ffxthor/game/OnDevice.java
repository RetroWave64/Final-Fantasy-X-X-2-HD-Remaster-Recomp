package com.ffxthor.game;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.StatFs;
import android.provider.DocumentsContract;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** The public APK (BuildConfig.ON_DEVICE) holds no game code: it copies the user's own game files
 *  into the app and makes each game's library from them on the device. The APK carries what does it
 *  (tools/pack_ondevice.py): Python, clang and lld as lib*.so, where an app may run programs, and
 *  toolchain.zip, unpacked once. tools/ondevice_build.py does the work and goes on where it was
 *  if it is stopped. BuildService runs these. */
final class OnDevice {
    interface Progress { void at(String text, int thousandths); }

    /** A reason to show as it is. */
    static final class Problem extends Exception { Problem(String s) { super(s); } }

    /** Room a build needs beside the game files: the C and objects while it runs, and the library. */
    static final long BUILD_ROOM = 5L << 30;

    private OnDevice() {}

    static File library(Context c, Games.Game g) { return new File(c.getFilesDir(), "game/lib" + g.lib + ".so"); }
    private static File marker(Context c, Games.Game g) { return new File(c.getFilesDir(), "game/built-" + g.lib + ".txt"); }
    static File log(Context c, Games.Game g) { return new File(Games.folder(c), g.lib + "build.log"); }
    private static File work(Context c, Games.Game g) { return new File(c.getFilesDir(), "build-" + g.lib); }

    private static String versions;

    private static String version(Context c) {
        if (versions == null) versions = asset(c, "toolchain.version");
        return versions;
    }

    private static String asset(Context c, String name) {
        try (InputStream in = c.getAssets().open(name)) {
            return new String(readAll(in), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            throw new IllegalStateException(name + " is not in the app", e);
        }
    }

    /** The game's library is there, made with what this APK carries. */
    static boolean built(Context c, Games.Game g) {
        try {
            return library(c, g).isFile() && marker(c, g).isFile() && read(marker(c, g)).equals(version(c));
        } catch (IOException e) {
            return false;
        }
    }

    /** Its parts are kept from an earlier version of the app or a build that was stopped. */
    static boolean begun(Context c, Games.Game g) { return new File(work(c, g), "STAMP").isFile(); }

    /** It was made by an earlier version of the app, whole. */
    static boolean outdated(Context c, Games.Game g) { return begun(c, g) && library(c, g).isFile() && !built(c, g); }

    private static String read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) { return new String(readAll(in), StandardCharsets.UTF_8).trim(); }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[1 << 16];
        for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        return out.toByteArray();
    }

    private static void deleteTree(File f) {
        if (!java.nio.file.Files.isSymbolicLink(f.toPath())) {
            File[] in = f.listFiles();
            if (in != null) for (File k : in) deleteTree(k);
        }
        f.delete();
    }

    // ---------------------------------------------------------------- building

    private static volatile Process running;
    static volatile boolean stop;

    /** Ends the build under way: the script and, as its input closes, the programs it started. */
    static void stop() {
        stop = true;
        Process p = running;
        if (p != null) p.destroy();
    }

    static void build(Context c, Games.Game g, Progress p) throws Exception {
        File tc = new File(c.getFilesDir(), "toolchain"), dir = Games.folder(c), work = work(c, g);
        long free = new StatFs(c.getFilesDir().getPath()).getAvailableBytes();
        if (!begun(c, g) && free < BUILD_ROOM)
            throw new Problem("Building needs " + gb(BUILD_ROOM) + " free on the device; there is " + gb(free) + ".");
        try (PrintWriter out = new PrintWriter(new FileOutputStream(log(c, g)), true)) {
            out.println("app " + version(c) + ", " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                    + ", Android " + android.os.Build.VERSION.RELEASE + ", " + (free >> 20) + " MB free");
            p.at("Unpacking the build tools", 0);
            unpack(c, tc, f -> p.at("Unpacking the build tools", (int) (f * 20)));
            String bin = c.getApplicationInfo().nativeLibraryDir;
            List<String> cmd = new ArrayList<>(Arrays.asList(bin + "/libexe_python.so", "-u", tc + "/ffx/tools/ondevice_build.py",
                    "--game", g.lib, "--files", dir.getPath(), "--work", work.getPath(), "--out", library(c, g).getPath(),
                    "--tc", tc.getPath(), "--clang", bin + "/libexe_clang.so", "--lld", bin + "/libexe_lld.so",
                    "--convert", bin + "/libexe_convert.so", "--pool", bin + "/libexe_pool.so", "--libs", bin,
                    "--watch", "--jobs", String.valueOf(jobs(c)), "--stamp", asset(c, "convert.version")));
            if (BigFile.picked(new File(dir, g.data))) cmd.add("--no-archive");   /* GameFiles checked it: the build has no way to it, nor use for it */
            ProcessBuilder pb = new ProcessBuilder(cmd).directory(c.getFilesDir()).redirectErrorStream(true);
            Map<String, String> env = pb.environment();
            env.put("LD_LIBRARY_PATH", tc + "/lib");
            env.put("PYTHONHOME", tc + "/py");
            env.put("PYTHONDONTWRITEBYTECODE", "1");
            env.put("PYTHONUTF8", "1");
            env.put("LIBCAPSTONE_PATH", tc + "/lib");
            env.put("HOME", c.getFilesDir().getPath());
            env.put("TMPDIR", c.getCacheDir().getPath());
            if (stop) throw new Problem("Stopped.");
            Process pr = pb.start();
            running = pr;
            if (stop) pr.destroy();
            String failed = null;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream(), StandardCharsets.UTF_8))) {
                for (String s; (s = r.readLine()) != null; ) {
                    if (s.startsWith("@ ")) {
                        String[] f = s.split(" ", 3);
                        p.at(f[2], Integer.parseInt(f[1]));
                        continue;
                    }
                    out.println(s);
                    if (s.startsWith("FAILED ")) failed = s.substring(7);
                }
            } catch (IOException e) {   /* the stream closes when it is stopped */
                if (!stop) throw e;
            }
            int rc = pr.waitFor();
            running = null;
            if (stop) { out.println("stopped"); throw new Problem("Stopped. It goes on from here next time."); }
            if (rc != 0) {
                out.println("exit " + rc);
                throw new Problem(failed != null ? failed : "The build ended early (" + rc + "). Start it again: it goes on where it was.");
            }
            /* test app only: a copy to read crash addresses with, when a file `keeplib` lies in its folder */
            File keep = new File(c.getExternalFilesDir(null), "keeplib");
            if (c.getPackageName().endsWith(".foldertest") && keep.isFile())
                try (OutputStream o = new FileOutputStream(keep.getPath() + "-" + g.lib + ".so")) { java.nio.file.Files.copy(library(c, g).toPath(), o); }
            try (OutputStream o = new FileOutputStream(marker(c, g))) { o.write(version(c).getBytes(StandardCharsets.UTF_8)); }
        }
    }

    /** As many compiles at once as leave two cores and 3 GB to the rest: one takes up to 450 MB. */
    private static int jobs(Context c) {
        android.app.ActivityManager.MemoryInfo m = new android.app.ActivityManager.MemoryInfo();
        c.getSystemService(android.app.ActivityManager.class).getMemoryInfo(m);
        long byMemory = (m.availMem - (3L << 30)) / (450L << 20);
        return (int) Math.max(1, Math.min(Runtime.getRuntime().availableProcessors() - 2, byMemory));
    }

    static String gb(long bytes) { return String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1e9); }

    private interface Fraction { void at(double f); }

    private static void unpack(Context c, File dir, Fraction f) throws IOException {
        File mark = new File(dir, "VERSION");
        if (mark.isFile() && read(mark).equals(version(c))) return;
        File tmp = new File(dir.getPath() + ".new");
        deleteTree(tmp);
        long size;
        try (android.content.res.AssetFileDescriptor fd = c.getAssets().openFd("toolchain.zip")) {
            size = fd.getLength();
        } catch (IOException e) {   /* kept compressed in the APK */
            size = 85L << 20;
        }
        final long all = size;
        final long[] at = { 0 };
        byte[] b = new byte[1 << 16];
        String root = tmp.getCanonicalPath() + File.separator;
        try (ZipInputStream z = new ZipInputStream(new FilterInputStream(c.getAssets().open("toolchain.zip")) {
            @Override public int read(byte[] d, int o, int n) throws IOException {
                int k = super.read(d, o, n);
                if (k > 0) f.at(Math.min(1, (at[0] += k) / (double) all));
                return k;
            }
        })) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                File to = new File(tmp, e.getName());
                if (!to.getCanonicalPath().startsWith(root)) throw new IOException("bad name in toolchain.zip");
                to.getParentFile().mkdirs();
                try (OutputStream o = new FileOutputStream(to)) { for (int n; (n = z.read(b)) > 0; ) o.write(b, 0, n); }
                if (stop) throw new IOException("stopped");
            }
        }
        try (OutputStream o = new FileOutputStream(new File(tmp, "VERSION"))) { o.write(version(c).getBytes(StandardCharsets.UTF_8)); }
        deleteTree(dir);
        if (!tmp.renameTo(dir)) throw new IOException("the build tools could not be put in place");
    }

    // ---------------------------------------------------------------- the user's game files

    private static List<GameFolder.Item> list(ContentResolver cr, Uri tree, String parent) throws IOException {
        List<GameFolder.Item> out = new ArrayList<>();
        String[] cols = { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE };
        try (Cursor q = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent), cols, null, null, null)) {
            if (q == null) throw new java.io.FileNotFoundException("no answer for " + parent);
            while (q.moveToNext())
                out.add(new GameFolder.Item(q.getString(0), q.getString(1), DocumentsContract.Document.MIME_TYPE_DIR.equals(q.getString(2)), q.isNull(3) ? -1 : q.getLong(3)));
        }
        return out;
    }

    /** Copies what the games in the chosen folder need. The folder is only read. Files already
     *  copied whole are kept, so a copy that was stopped goes on. play: the archives stay where they
     *  are and are played from there (Picked); only the small files are copied. */
    static void copy(Context c, Uri tree, boolean play, Progress p) throws Exception {
        try { copyFrom(c, tree, play, p); }
        catch (SecurityException | IllegalArgumentException | IllegalStateException | java.io.FileNotFoundException e) {
            android.util.Log.w("ffx", "folder not readable", e);
            throw new Problem("The folder can't be read. Is the SD card or drive still connected? Then choose the folder again.");
        }
    }

    private static void copyFrom(Context c, Uri tree, boolean play, Progress p) throws Exception {
        ContentResolver cr = c.getContentResolver();
        File to = Games.folder(c);
        p.at("Looking at the folder", 0);
        List<GameFolder.Found> found;
        try { found = GameFolder.look(id -> list(cr, tree, id), DocumentsContract.getTreeDocumentId(tree)); }
        catch (GameFolder.Missing e) { throw new Problem(e.getMessage()); }

        Map<String, GameFolder.Item> all = new LinkedHashMap<>(), stay = new LinkedHashMap<>();
        List<Games.Game> brought = new ArrayList<>();
        for (GameFolder.Found f : found) for (Map.Entry<String, GameFolder.Item> e : f.dlls.entrySet()) all.putIfAbsent(e.getKey(), e.getValue());
        for (String n : GameFolder.SHARED) if (!all.containsKey(n)) throw new Problem("That copy is not complete: " + n + " is missing.");
        for (GameFolder.Found f : found) {
            Games.Game g = f.game;
            all.put(g.exe, f.exe);
            for (GameFolder.Item d : f.spells) all.put(g.magic + "/" + d.name, d);
            brought.add(g);
            if (play) stay.put(vbfName(g), f.vbf); else all.put(g.data, f.vbf);
        }

        for (GameFolder.Item d : stay.values()) {
            try { Picked.test(c, DocumentsContract.buildDocumentUriUsingTree(tree, d.id)); }
            catch (IOException e) { throw new Problem(d.name + " can't be played from there: " + e.getMessage() + ". You can still copy the files into the app."); }
        }

        long total = 0, need = 0;
        for (Map.Entry<String, GameFolder.Item> e : all.entrySet()) {
            long size = Math.max(0, e.getValue().size);
            total += size;
            if (!same(new File(to, e.getKey()), e.getValue())) need += size;
        }
        long free = new StatFs(to.getPath()).getAvailableBytes();
        if (free < need + BUILD_ROOM)
            throw new Problem("Not enough free space: " + gb(need) + " for the game files and " + gb(BUILD_ROOM) + " to build, " + gb(free) + " free.");
        long[] done = { 0 };
        final long sum = Math.max(1, total);
        for (Map.Entry<String, GameFolder.Item> e : all.entrySet()) {
            File f = new File(to, e.getKey());
            GameFolder.Item d = e.getValue();
            String text = "Copying " + (e.getKey().startsWith("magicFiles") ? "the spell files" : d.name);
            if (same(f, d)) done[0] += d.size;
            else copy(cr, tree, d, f, n -> p.at(text, (int) ((done[0] += n) * 1000 / sum)));
            p.at(text, (int) (done[0] * 1000 / sum));
        }
        for (Games.Game g : brought) {   /* last, when everything else is in place */
            if (play) Picked.keep(c, vbfName(g), DocumentsContract.buildDocumentUriUsingTree(tree, stay.get(vbfName(g)).id));
            else Picked.forget(c, vbfName(g));
        }
    }

    private static String vbfName(Games.Game g) { return g.data.substring(g.data.indexOf('/') + 1); }

    /** Copied before: the small files are copied again all the same (another store's exe may have
     *  the same size); GameFiles checks what is in them. */
    private static boolean same(File f, GameFolder.Item d) { return d.size > (64 << 20) && f.length() == d.size; }

    private interface Bytes { void copied(long n); }

    private static void copy(ContentResolver cr, Uri tree, GameFolder.Item d, File f, Bytes p) throws Exception {
        f.getParentFile().mkdirs();
        File part = new File(f.getPath() + ".part");
        try (InputStream in = cr.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, d.id)); OutputStream out = new FileOutputStream(part)) {
            if (in == null) throw new IOException(d.name + " cannot be opened");
            byte[] b = new byte[1 << 20];
            for (;;) {
                int n;
                try { n = in.read(b); }
                catch (IOException e) {
                    android.util.Log.w("ffx", d.name + " not read", e);
                    part.delete();
                    throw new Problem("The folder stopped answering at " + d.name + ". Is the SD card or drive still connected? Files already copied are kept.");
                }
                if (n <= 0 || stop) break;
                out.write(b, 0, n);
                p.copied(n);
            }
        }
        if (stop) { part.delete(); throw new Problem("Stopped. Files already copied are kept."); }
        if (d.size >= 0 && part.length() != d.size) { part.delete(); throw new IOException(d.name + " was not copied completely"); }
        if (!part.renameTo(f)) throw new IOException(d.name + " could not be put in place");
    }
}
