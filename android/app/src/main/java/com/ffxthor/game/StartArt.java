package com.ffxthor.game;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.Log;
import android.view.View;

import java.io.File;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/**
 * The start screen's art, all drawn here or read at run time from the user's own files:
 * the newest FFX save (play time, Gil, the party with their portraits, HP and MP), the
 * Sphere Grid that save uses (the game's own node layout, from the user's install) drawn as
 * a slowly turning constellation with the activated nodes lit, rising pyreflies, and a
 * backdrop tinted for the selected game.
 */
final class StartArt {
    private StartArt() {}

    /* The save is the game's save block as it sits in memory from 0x0112CA50 (see ffx_hud.c). */
    private static final int TIME = 0xFC, GIL = 0x3D88, PARTY = 0x3D98, PLY = 0x560C, PLY_REC = 0x94,
            NAMES = 0x638C, GRID = 0x222C, POS = 0x312C, SIZE = 0x6900;

    static final class Save {
        int slot, seconds, gil;
        long saved;
        final int[] party = new int[8];
        final String[] names = new String[8];
        final int[] hp = new int[8], mp = new int[8], maxHp = new int[8], maxMp = new int[8], pos = new int[8];
        byte[] data;
        /* an FFX-2 save: the party's places 0..2 (who: 0 Yuna, 1 Rikku, 2 Paine, 15.. a creature, -1 nobody) */
        final int[] who = { -1, -1, -1 }, job = new int[3], monster = new int[3];   /* monster: a creature's monster number */
        final long[] exp = new long[3];
        int grids, spheres;   /* spheres: a bit per dressphere icon (1..19) owned */

        String key() { return slot + ":" + saved; }

        int content(int node) { return data[GRID + node * 2] & 0xff; }
        int activated(int node) { return data[GRID + node * 2 + 1] & 0xff; }
    }

    private static int u16(byte[] b, int o) { return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8; }
    private static int s16(byte[] b, int o) { return (short) u16(b, o); }
    private static int u32(byte[] b, int o) { return u16(b, o) | u16(b, o + 2) << 16; }

    static File saveFolder(Context c) {
        return new File(Games.folder(c), "User/Documents/Square Enix/FINAL FANTASY X&X-2 HD Remaster/FINAL FANTASY X");
    }

    /** The most recently written FFX save, or null if there is none. */
    static Save newestSave(Context c) {
        Save[] all = saves(c);
        return all.length > 0 ? all[0] : null;
    }

    /** Every FFX save that reads, newest first. */
    static Save[] saves(Context c) {
        File[] files = saveFolder(c).listFiles();
        if (files == null) return new Save[0];
        java.util.List<Save> out = new java.util.ArrayList<>();
        for (File f : files)
            if (f.getName().matches("ffx_\\d{3}") && f.length() >= SIZE) {
                Save s = read(f);
                if (s != null) out.add(s);
            }
        out.sort((x, y) -> Long.compare(y.saved, x.saved));
        return out.toArray(new Save[0]);
    }

    /* An FFX-2 save is that game's memory from 0x00DF84D0 (see the X2_ addresses of ffx_hud.c). */
    private static final int X2_TIME = 0xFC, X2_GIL = 0x7818, X2_SEATS = 0x7828, X2_GRIDS = 0x7844, X2_SPHERES = 0x784C, X2_PLY = 0x81F0,
            X2_PLY_REC = 0x80, X2_NAMES = 0xCB2C, X2_NAME_REC = 0x28, X2_SITS = 0xD588, X2_SIZE = 0xD600;

    /** Every FFX-2 save that reads, newest first. */
    static Save[] savesX2(Context c) {
        File[] files = new File(saveFolder(c).getParentFile(), "FINAL FANTASY X-2").listFiles();
        if (files == null) return new Save[0];
        java.util.List<Save> out = new java.util.ArrayList<>();
        for (File f : files)
            if (f.getName().matches("ffx2_\\d{3}") && f.length() >= X2_SIZE) {
                Save s = readX2(f);
                if (s != null) out.add(s);
            }
        out.sort((x, y) -> Long.compare(y.saved, x.saved));
        return out.toArray(new Save[0]);
    }

    private static Save readX2(File file) {
        try {
            byte[] b = Files.readAllBytes(file.toPath());
            Save s = new Save();
            s.slot = Integer.parseInt(file.getName().substring(5)) + 1;
            s.saved = file.lastModified();
            s.seconds = u32(b, X2_TIME);
            s.gil = u32(b, X2_GIL);
            s.grids = Integer.bitCount(u32(b, X2_GRIDS)) + Integer.bitCount(u32(b, X2_GRIDS + 4));
            for (int j = 1; j < 32; j++) if (b[X2_SPHERES + j] != 0) s.spheres |= 1 << X2Art.picture(j);
            for (int i = 0; i < 3; i++) {
                int seat = b[X2_SEATS + i] & 0xff, id = seat < 3 ? b[X2_SITS + seat] & 0xff : 255;
                if (id > 22) continue;
                int r = X2_PLY + id * X2_PLY_REC, n = X2_NAMES + id * X2_NAME_REC;
                if (u32(b, r + 0x24) == 0) continue;
                s.who[i] = id;
                s.exp[i] = u32(b, r + 0x14) & 0xffffffffL;
                s.hp[i] = u32(b, r + 0x1C); s.mp[i] = u32(b, r + 0x20);
                s.maxHp[i] = u32(b, r + 0x24); s.maxMp[i] = u32(b, r + 0x28);
                s.job[i] = b[r + 0x36] & 0xff;
                if (id > 2) s.monster[i] = u16(b, r + 0x78);
                s.names[i] = GridData.text(java.util.Arrays.copyOfRange(b, n, n + X2_NAME_REC), 0);
            }
            return s;
        } catch (Exception e) {
            Log.w("ffx", "save not read: " + file, e);
            return null;
        }
    }

    private static Save read(File file) {
        try {
            byte[] b = Files.readAllBytes(file.toPath());
            Save s = new Save();
            s.data = b;
            s.slot = Integer.parseInt(file.getName().substring(4)) + 1;
            s.saved = file.lastModified();
            s.seconds = u32(b, TIME);
            s.gil = u32(b, GIL);
            for (int i = 0; i < 8; i++) {
                s.party[i] = b[PARTY + i] & 0xff;
                int r = PLY + i * PLY_REC;
                s.hp[i] = u32(b, r + 0x1C); s.mp[i] = u32(b, r + 0x20);
                s.maxHp[i] = u32(b, r + 0x24); s.maxMp[i] = u32(b, r + 0x28);
                s.names[i] = GridData.text(java.util.Arrays.copyOfRange(b, NAMES + i * 0x14, NAMES + i * 0x14 + 0x14), 0);
                s.pos[i] = u16(b, POS + i * 2);
            }
            return s;
        } catch (Exception e) {
            Log.w("ffx", "save not read: " + file, e);
            return null;
        }
    }

    /** A Sphere Grid's layout: node positions and the links between them. */
    static final class Grid {
        String name;
        int n;
        float[] x, y;
        int[] content, a, b;
    }

    private static final String[] LAYOUTS = { "dat01", "dat02", "dat03" },
            LAYOUT_NAMES = { "Sphere Grid", "Standard Sphere Grid", "Expert Sphere Grid" };

    /** The layout whose node contents match this save's grid best (the save does not say which grid it is). */
    static Grid grid(Context c, Save s) {
        File vbf = new File(Games.folder(c), "data/FFX_Data.vbf");
        Grid best = null;
        int bestScore = -1;
        try (BigFile f = new BigFile(vbf)) {
            GameFont.Archive arc = new GameFont.Archive(f);
            for (int k = 0; k < LAYOUTS.length; k++) {
                byte[] d;
                try { d = arc.read("ffx_ps2/ffx/master/jppc/menu/abmap/" + LAYOUTS[k] + ".dat"); }
                catch (Exception e) { continue; }
                if (d == null || d.length < 16) continue;
                int clusters = u16(d, 2), nodes = u16(d, 4), links = u16(d, 6);
                int no = 16 + clusters * 16, lo = no + nodes * 12;
                if (lo + links * 8 > d.length || nodes * 2 > 0x0F00) continue;
                Grid g = new Grid();
                g.name = LAYOUT_NAMES[k];
                g.n = nodes;
                g.x = new float[nodes]; g.y = new float[nodes]; g.content = new int[nodes];
                int score = 0;
                for (int i = 0; i < nodes; i++) {
                    int o = no + i * 12;
                    g.x[i] = s16(d, o); g.y[i] = s16(d, o + 2); g.content[i] = u16(d, o + 6);
                    if (s != null && s.content(i) == (g.content[i] & 0xff)) score++;
                }
                g.a = new int[links]; g.b = new int[links];
                for (int i = 0; i < links; i++) { g.a[i] = u16(d, lo + i * 8); g.b[i] = u16(d, lo + i * 8 + 2); }
                if (score > bestScore) { bestScore = score; best = g; }
            }
        } catch (Exception e) {
            Log.w("ffx", "sphere grid layout not read", e);
        }
        return best;
    }

    /* ---------------------------------------------------------------- the backdrop */

    /** Colours for X (deep sea blue) and X-2 (dusk violet and rose): top, middle, bottom, glow. */
    private static final int[][] SKY = {
            { Color.rgb(4, 14, 38), Color.rgb(12, 40, 82), Color.rgb(8, 58, 78), Color.argb(90, 110, 190, 255) },
            { Color.rgb(26, 8, 36), Color.rgb(84, 26, 78), Color.rgb(120, 58, 52), Color.argb(90, 255, 150, 200) } };

    private static int mix(int a, int b, float t) {
        return Color.argb(Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t),
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    /** Built once per save: the constellation picture is slow to draw, so it is kept, with the
     *  grid's name and how many nodes are lit. */
    private static final class Built { Bitmap bitmap; String name; int lit; }
    private static final java.util.HashMap<String, Built> built = new java.util.HashMap<>();
    private static final java.util.HashSet<String> building = new java.util.HashSet<>();

    static Built builtFor(Save s) {
        if (s == null) return null;
        synchronized (StartArt.class) { return built.get(s.key()); }
    }

    /** The saves whose pictures are kept, the last shown at the end: the pictures are large, so only
     *  a few (the names and counts of the others stay). */
    private static final java.util.ArrayList<String> kept = new java.util.ArrayList<>();
    private static void keep(String key) {
        kept.remove(key);
        kept.add(key);
        while (kept.size() > 3) {
            Built b = built.get(kept.remove(0));
            if (b != null) b.bitmap = null;
        }
    }

    static final class Backdrop extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final float[] sx = new float[90], sy = new float[90], sr = new float[90], ph = new float[90];
        private static final int FLIES = 34;
        boolean calm;   /* reduced animations: it stands still */
        private final float[] fx = new float[FLIES], fy = new float[FLIES], fv = new float[FLIES], fp = new float[FLIES], fs = new float[FLIES];
        private final int[] fc = new int[FLIES];
        private final Bitmap[] glow = new Bitmap[3];
        private static final int[] FLY = { Color.rgb(160, 255, 210), Color.rgb(140, 205, 255), Color.rgb(210, 170, 255) };
        private float game, target;   /* 0 X, 1 X-2 */
        private long last;
        private Bitmap sky;
        private float skyGame = -1;

        private final boolean top;   /* the top screen: the Sphere Grid is there, X-2's ring on the bottom one */

        Backdrop(Context c, Save save, boolean top) {
            super(c);
            this.top = top;
            Random r = new Random(10);
            for (int i = 0; i < sx.length; i++) { sx[i] = r.nextFloat(); sy[i] = r.nextFloat(); sr[i] = 0.5f + r.nextFloat() * 1.8f; ph[i] = r.nextFloat() * 6.3f; }
            for (int i = 0; i < FLIES; i++) {
                fx[i] = r.nextFloat(); fy[i] = r.nextFloat(); fv[i] = 0.012f + r.nextFloat() * 0.03f;
                fp[i] = r.nextFloat() * 6.3f; fs[i] = 0.6f + r.nextFloat() * 0.8f; fc[i] = r.nextInt(3);
            }
            float d = c.getResources().getDisplayMetrics().density;
            for (int k = 0; k < 3; k++) glow[k] = glowDot(FLY[k], Math.round(14 * d));
            setSave(save);
        }

        private Save save;
        private Save saveX2;
        /** The FFX-2 save whose dresspheres are lit in the web. */
        void setSaveX2(Save s) { saveX2 = s; invalidate(); }
        private Bitmap shown, before;   /* the constellation, and the one fading out */
        private long changed;

        /** The save whose grid is drawn: its constellation fades in, drawn first if need be. */
        void setSave(Save s) {
            save = s;
            if (s == null) return;
            synchronized (StartArt.class) {
                Built b = built.get(s.key());
                if (b != null && b.bitmap != null) keep(s.key());
                else if (building.add(s.key())) build(getContext(), s);
            }
            invalidate();
        }

        /** The selected game: the colours turn towards it over half a second. */
        void setGame(int g) { target = g; }

        private static Bitmap glowDot(int color, int r) {
            Bitmap b = Bitmap.createBitmap(r * 2, r * 2, Bitmap.Config.ARGB_8888);
            Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
            q.setShader(new RadialGradient(r, r, r, new int[] { Color.WHITE, color, Color.argb(70, Color.red(color), Color.green(color), Color.blue(color)), Color.TRANSPARENT },
                    new float[] { 0f, 0.12f, 0.35f, 1f }, Shader.TileMode.CLAMP));
            new Canvas(b).drawCircle(r, r, r, q);
            return b;
        }

        private void build(Context c, Save save) {
            Thread t = new Thread(() -> {
                Grid g = grid(c, save);
                if (g == null) { synchronized (StartArt.class) { building.remove(save.key()); } return; }
                GridData types = null;
                for (int i = 0; i < 50 && (types = GridData.get(c)) == null; i++) {
                    try { Thread.sleep(100); } catch (InterruptedException e) { return; }
                }
                Built out = new Built();
                out.name = g.name;
                out.bitmap = draw(g, save, types, 1600, out);
                synchronized (StartArt.class) { built.put(save.key(), out); building.remove(save.key()); keep(save.key()); }
                postInvalidate();
            }, "ffx-constellation");
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        }

        private static int typeColor(GridData types, int content) {
            GridData.Node n = types == null ? null : types.node(content);
            if (n == null) return Color.rgb(210, 220, 240);
            if ((n.mask & (GridData.STR | GridData.DEF | GridData.HP)) != 0) return Color.rgb(255, 140, 120);
            if ((n.mask & (GridData.MAG | GridData.MDEF | GridData.MP)) != 0) return Color.rgb(170, 150, 255);
            if ((n.mask & (GridData.AGI | GridData.EVA | GridData.ACC)) != 0) return Color.rgb(130, 235, 170);
            if ((n.mask & GridData.LUCK) != 0) return Color.rgb(255, 225, 120);
            if ((n.mask & GridData.ABILITY) != 0) return Color.rgb(140, 210, 255);
            if ((n.mask & GridData.LOCK) != 0) return Color.rgb(150, 150, 165);
            return Color.rgb(200, 205, 220);
        }

        private static Bitmap draw(Grid g, Save save, GridData types, int size, Built out) {
            float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            for (int i = 0; i < g.n; i++) {
                minX = Math.min(minX, g.x[i]); maxX = Math.max(maxX, g.x[i]);
                minY = Math.min(minY, g.y[i]); maxY = Math.max(maxY, g.y[i]);
            }
            /* close up, on the node where the party's leader stands: a circle of the grid that still
             * covers the screen's corners as it turns (u: the drawing's size against a 1080p screen) */
            float k = size * 1.555f / Math.max(maxX - minX, maxY - minY), cx = (minX + maxX) / 2, cy = (minY + maxY) / 2, u = size / 1782f;
            for (int i = 0; i < 3; i++) {
                int ch = save.party[i];
                if (ch > 7 || save.maxHp[ch] <= 0 || save.pos[ch] >= g.n) continue;
                cx = g.x[save.pos[ch]]; cy = g.y[save.pos[ch]];
                break;
            }
            float[] px = new float[g.n], py = new float[g.n];
            for (int i = 0; i < g.n; i++) { px[i] = size / 2f + (g.x[i] - cx) * k; py[i] = size / 2f + (g.y[i] - cy) * k; }
            Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
            q.setStrokeWidth(3f * u);
            int lit = 0;
            for (int i = 0; i < g.a.length; i++) {
                int a = g.a[i], e = g.b[i];
                if (a >= g.n || e >= g.n) continue;
                boolean on = save.activated(a) != 0 && save.activated(e) != 0;
                q.setColor(on ? Color.argb(150, 255, 230, 170) : Color.argb(55, 170, 200, 255));
                c.drawLine(px[a], py[a], px[e], py[e], q);
            }
            for (int i = 0; i < g.n; i++) {
                int col = typeColor(types, save.content(i));
                if (save.content(i) == 1) col = Color.rgb(120, 130, 150);   /* an empty node */
                if (save.activated(i) != 0) {
                    lit++;
                    q.setShader(new RadialGradient(px[i], py[i], 34 * u, Color.argb(170, Color.red(col), Color.green(col), Color.blue(col)), Color.TRANSPARENT, Shader.TileMode.CLAMP));
                    c.drawCircle(px[i], py[i], 34 * u, q);
                    q.setShader(null);
                    q.setColor(col);
                    c.drawCircle(px[i], py[i], 9.5f * u, q);
                    q.setColor(Color.WHITE);
                    c.drawCircle(px[i], py[i], 3.8f * u, q);
                } else {
                    q.setColor(Color.argb(120, Color.red(col), Color.green(col), Color.blue(col)));
                    c.drawCircle(px[i], py[i], 4.6f * u, q);
                }
            }
            /* where each party member stands: a gold ring */
            q.setStyle(Paint.Style.STROKE);
            q.setStrokeWidth(4.5f * u);
            q.setColor(Color.rgb(240, 200, 110));
            for (int ch = 0; ch < 8; ch++) {
                int n = save.pos[ch];
                if (n < g.n && save.maxHp[ch] > 0) c.drawCircle(px[n], py[n], 19 * u, q);
            }
            out.lit = lit;
            return b;
        }

        private void paintSky(int w, int h) {
            if (sky != null && sky.getWidth() == w && sky.getHeight() == h && Math.abs(skyGame - game) < 0.01f) return;
            if (sky == null || sky.getWidth() != w || sky.getHeight() != h) sky = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            skyGame = game;
            Canvas c = new Canvas(sky);
            Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
            int[] a = SKY[0], b = SKY[1];
            q.setShader(new LinearGradient(0, 0, 0, h, new int[] { mix(a[0], b[0], game), mix(a[1], b[1], game), mix(a[2], b[2], game) },
                    null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, q);
            q.setShader(new RadialGradient(w * 0.68f, h * 0.45f, Math.max(1, h * 0.65f), mix(a[3], b[3], game), Color.TRANSPARENT,
                    Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, q);
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            long now = System.currentTimeMillis();
            float dt = last == 0 ? 0 : Math.min(0.2f, (now - last) / 1000f);
            last = now;
            if (game != target) game = target > game ? Math.min(target, game + dt * 2.5f) : Math.max(target, game - dt * 2.5f);
            paintSky(w, h);
            c.drawBitmap(sky, 0, 0, null);
            if (calm) dt = 0;
            double t = calm ? 100 : now / 1000.0;

            /* the constellation (FFX's Sphere Grid), turning once in about ten minutes; not behind X-2 */
            Built b = builtFor(save);
            Bitmap con = b == null ? null : b.bitmap;
            if (con != shown) { before = shown; shown = con; changed = now; }
            float fade = Math.min(1f, (now - changed) / 400f);
            if (top && game < 0.999f) {
                float side = h * 1.65f, cx = w * 0.68f, cy = h * 0.59f;
                RectF to = new RectF(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2);
                c.save();
                c.rotate((float) (t * 0.6 % 360), cx, cy);
                float a = 255 * 0.85f * (1f - game);
                if (before != null && fade < 1f) { p.setAlpha(Math.round(a * (1f - fade))); c.drawBitmap(before, null, to, p); }
                if (shown != null) { p.setAlpha(Math.round(a * fade)); c.drawBitmap(shown, null, to, p); }
                c.restore();
                /* it fades out behind the title */
                p.setShader(new LinearGradient(0, 0, 0, h * 0.37f, new int[] { Color.argb(235, 3, 10, 28), Color.argb(178, 3, 10, 28), Color.argb(0, 3, 10, 28) },
                        new float[] { 0f, 0.6f, 1f }, Shader.TileMode.CLAMP));
                p.setAlpha(Math.round(255 * (1f - game)));
                c.drawRect(0, 0, w, h * 0.37f, p);
                p.setShader(null);
                p.setAlpha(255);
            }

            /* behind X-2: on the top screen its dresspheres, on the bottom one the ring of its dress-up
             * screen, turning as slowly */
            X2Art art = game > 0.001f ? X2Art.get(getContext()) : null;
            if (art != null && top) {
                art.web(c, p, w * 0.68f, h * 0.64f, h / 1080f, (float) Math.toRadians(t * 0.6 % 360), saveX2 == null ? -1 : saveX2.spheres, game);
                /* it fades out behind the title */
                p.setShader(new LinearGradient(0, 0, 0, h * 0.37f, new int[] { Color.argb(235, 24, 6, 32), Color.argb(166, 24, 6, 32), Color.argb(0, 24, 6, 32) },
                        new float[] { 0f, 0.6f, 1f }, Shader.TileMode.CLAMP));
                p.setAlpha(Math.round(255 * game));
                c.drawRect(0, 0, w, h * 0.37f, p);
                p.setShader(null);
                p.setAlpha(255);
            } else if (art != null) {
                float r = h * 0.52f, cx = w * 0.5f, cy = h * 0.52f;
                c.save();
                c.rotate((float) (t * 0.6 % 360), cx, cy);
                p.setAlpha(Math.round(255 * 0.55f * game));
                c.drawBitmap(art.ring, null, new RectF(cx - r, cy - r, cx + r, cy + r), p);
                c.restore();
                p.setAlpha(255);
            }

            for (int i = 0; i < sx.length; i++) {
                int a = (int) (70 + 120 * (0.5 + 0.5 * Math.sin(t * 1.1 + ph[i])));
                p.setColor(Color.argb(a, 225, 235, 255));
                c.drawCircle(sx[i] * w, sy[i] * h, sr[i], p);
            }

            /* pyreflies: rising, swaying, breathing */
            float unit = Math.min(w, h);
            for (int i = 0; i < FLIES; i++) {
                fy[i] -= fv[i] * dt;
                if (fy[i] < -0.05f) { fy[i] = 1.05f; fx[i] = (float) Math.random(); }
                float x = (float) (fx[i] * w + Math.sin(t * 0.7 + fp[i]) * unit * 0.025);
                float y = fy[i] * h;
                float pulse = (float) (0.55 + 0.45 * Math.sin(t * 1.7 + fp[i] * 2));
                int k = (game > 0.5f && fc[i] == 0) ? 2 : fc[i];
                Bitmap g = glow[k];
                float s = g.getWidth() * fs[i] * (0.8f + 0.3f * pulse);
                p.setAlpha(Math.round(255 * pulse));
                c.drawBitmap(g, null, new RectF(x - s / 2, y - s / 2, x + s / 2, y + s / 2), p);
            }
            p.setAlpha(255);
            postInvalidateDelayed(50);   /* 20 a second is smooth enough here, and cool */
        }
    }

    /* ---------------------------------------------------------------- the bottom screen */

    /** The bottom screen while the start screen is up: the save card, large, over its own sky.
     *  It never takes focus, so the controller stays with the menu on the top screen. */
    static final class BottomScreen extends android.app.Presentation {
        private final Save[] saves, savesX2;
        private int index, indexX2, game;
        private final java.util.function.IntConsumer pick;   /* a tap on the card's sides: -1 or +1 */
        Backdrop backdrop;
        View card, cardX2;

        BottomScreen(Context outer, android.view.Display display, Save[] saves, int index, Save[] savesX2, int indexX2, java.util.function.IntConsumer pick) {
            super(outer, display);
            this.saves = saves;
            this.index = index;
            this.savesX2 = savesX2;
            this.indexX2 = indexX2;
            this.pick = pick;
        }

        /** Show this save (an index into the list). */
        void setIndex(int i) {
            index = i;
            if (saves.length == 0) return;
            if (backdrop != null) backdrop.setSave(saves[i]);
            if (card instanceof SaveCard) ((SaveCard) card).show(saves[i], i, saves.length);
        }

        /** The same for FFX-2's saves. */
        void setIndexX2(int i) {
            indexX2 = i;
            if (cardX2 instanceof X2Card) ((X2Card) cardX2).show(savesX2[i], i, savesX2.length);
        }

        @Override protected void onCreate(android.os.Bundle b) {
            super.onCreate(b);
            BattlePanel.unfocused(getWindow());
            BottomLight.apply(getWindow(), BottomLight.chosen(getContext()));
            android.widget.FrameLayout root = new android.widget.FrameLayout(getContext());
            Save save = saves.length > 0 ? saves[index] : null;
            backdrop = new Backdrop(getContext(), save, false);
            backdrop.calm = StartActivity.calm(getContext());
            root.addView(backdrop, new android.widget.FrameLayout.LayoutParams(-1, -1));
            card = save != null ? new SaveCard(getContext(), save) : new EmptyCard(getContext(), "FINAL FANTASY X");
            if (save != null) ((SaveCard) card).show(save, index, saves.length);
            /* a tap on the left or right of the screen: the save before or after */
            root.setOnTouchListener((v, e) -> {
                if (e.getAction() != android.view.MotionEvent.ACTION_UP || (game == 0 ? saves : savesX2).length < 2) return true;
                if (e.getX() < v.getWidth() * 0.35f) pick.accept(-1);
                else if (e.getX() > v.getWidth() * 0.65f) pick.accept(1);
                return true;
            });
            cardX2 = savesX2.length > 0 ? new X2Card(getContext(), savesX2[indexX2], indexX2, savesX2.length, 0)
                    : new EmptyCard(getContext(), "FINAL FANTASY X-2");
            cardX2.setAlpha(0f);
            for (View v : new View[] { card, cardX2 })
                root.addView(v, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER));
            /* as large as the screen allows, keeping a margin */
            root.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> {
                for (View c : new View[] { card, cardX2 }) {
                    if (c.getWidth() == 0 || c instanceof X2Card) continue;   /* X2Card fills the screen by itself */
                    float k = Math.min((r - l) * 0.9f / c.getWidth(), (bt - t) * 0.85f / c.getHeight());
                    c.setScaleX(k); c.setScaleY(k);
                }
            });
            setContentView(root);
        }

        private View over;
        /** Something else in the card's place (the Options menu's descriptions), or null: the card again. */
        void setOver(View v) {
            android.widget.FrameLayout root = (android.widget.FrameLayout) backdrop.getParent();
            if (over != null) root.removeView(over);
            over = v;
            if (v != null) root.addView(v, new android.widget.FrameLayout.LayoutParams(-1, -1));
            card.setVisibility(v == null ? View.VISIBLE : View.INVISIBLE);
            cardX2.setVisibility(v == null ? View.VISIBLE : View.INVISIBLE);
        }

        void setGame(int g) {
            game = g;
            if (backdrop != null) backdrop.setGame(g);
            if (card != null) card.animate().alpha(g == 0 ? 1f : 0f).setDuration(400).start();
            if (cardX2 != null) cardX2.animate().alpha(g == 0 ? 0f : 1f).setDuration(400).start();
        }
    }

    /** A game with no save yet: its name, and that its progress will show here. */
    static final class EmptyCard extends View {
        private final String game;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;

        EmptyCard(Context c, String game) {
            super(c);
            this.game = game;
            d = c.getResources().getDisplayMetrics().density;
            p.setTypeface(Typeface.create(Typeface.SERIF, Typeface.NORMAL));
        }

        @Override protected void onMeasure(int ws, int hs) {
            setMeasuredDimension(Math.round(440 * d), Math.round(206 * d));
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), pad = 14 * d;
            SaveCard.frame(c, p, w, h, d);
            SaveCard.text(c, p, d, "NEW GAME", pad, pad + 12 * d, 13, SaveCard.GOLD, Paint.Align.LEFT);
            SaveCard.text(c, p, d, game, w / 2, h * 0.46f, 22, SaveCard.TEXT, Paint.Align.CENTER);
            SaveCard.text(c, p, d, "No save yet", w / 2, h * 0.46f + 30 * d, 16, SaveCard.DIM, Paint.Align.CENTER);
            SaveCard.text(c, p, d, "Your progress shows here once you save", w / 2, h - pad - 6 * d, 12, SaveCard.DIM, Paint.Align.CENTER);
        }
    }

    /* ---------------------------------------------------------------- the save card */

    static final class SaveCard extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        private static final int GOLD = Color.rgb(216, 181, 106), TEXT = Color.rgb(222, 230, 242), DIM = Color.rgb(160, 172, 196);

        private Save s;
        private int index, count = 1;

        /** Show this save, the index-th of count. */
        void show(Save save, int index, int count) {
            s = save; this.index = index; this.count = count;
            invalidate();
        }

        SaveCard(Context c, Save s) {
            super(c);
            this.s = s;
            d = c.getResources().getDisplayMetrics().density;
            p.setTypeface(Typeface.create(Typeface.SERIF, Typeface.NORMAL));
        }

        @Override protected void onMeasure(int ws, int hs) {
            float k = fit(ws);
            setMeasuredDimension(Math.round(440 * d * k), Math.round(232 * d * k));
        }

        /** Smaller where its place is too narrow, as on a squarer screen. */
        private float fit(int ws) {
            int room = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? 0 : MeasureSpec.getSize(ws);
            return room > 0 ? Math.min(1f, room / (440 * d)) : 1f;
        }

        private void text(Canvas c, String t, float x, float y, float sp, int col, Paint.Align al) { text(c, p, d, t, x, y, sp, col, al); }

        static void text(Canvas c, Paint p, float d, String t, float x, float y, float sp, int col, Paint.Align al) {
            p.setTextSize(sp * d);
            p.setColor(col);
            p.setTextAlign(al);
            p.setShadowLayer(3 * d, 0, 0, Color.BLACK);
            c.drawText(t, x, y, p);
            p.clearShadowLayer();
        }

        /** The card's panel: dark glass with a thin gold edge. */
        static void frame(Canvas c, Paint p, float w, float h, float d) {
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, 0, 0, h, Color.argb(190, 10, 16, 34), Color.argb(215, 6, 8, 18), Shader.TileMode.CLAMP));
            c.drawRoundRect(0, 0, w, h, 6 * d, 6 * d, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.5f * d);
            p.setColor(Color.argb(200, 216, 181, 106));
            c.drawRoundRect(d, d, w - d, h - d, 6 * d, 6 * d, p);
            p.setStyle(Paint.Style.FILL);
        }

        @Override protected void onDraw(Canvas c) {
            float w = 440 * d, h = 232 * d, pad = 14 * d;
            c.scale(getWidth() / w, getHeight() / h);
            frame(c, p, w, h, d);
            text(c, "CONTINUE", pad, pad + 12 * d, 13, GOLD, Paint.Align.LEFT);
            String when = new SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(new Date(s.saved));
            text(c, "Save " + s.slot + "  \u00B7  " + when, w - pad, pad + 12 * d, 12, DIM, Paint.Align.RIGHT);
            if (count > 1) text(c, "\u25C0  " + (index + 1) + " / " + count + "  \u25B6", w / 2, pad + 12 * d, 12, GOLD, Paint.Align.CENTER);
            String time = String.format(Locale.US, "%d:%02d", s.seconds / 3600, s.seconds / 60 % 60);
            text(c, "Play time  " + time + "      Gil  " + String.format(Locale.US, "%,d", s.gil), pad, pad + 36 * d, 16, TEXT, Paint.Align.LEFT);

            /* the front three, large, with HP and MP; the rest small */
            GameArt art = GameArt.get(getContext());
            float y = pad + 50 * d, ph = 46 * d, x = pad, col = (w - 2 * pad) / 3;
            int shown = 0;
            for (int i = 0; i < 3; i++) {
                int id = s.party[i];
                if (id > 7) continue;
                float px = x + shown * col;
                float pw = art != null ? art.portrait(c, id, px, y, ph, 255) : 0;
                if (pw == 0) pw = ph * 120f / 78f;
                text(c, s.names[id], px, y + ph + 15 * d, 13, TEXT, Paint.Align.LEFT);
                text(c, "HP " + s.hp[id] + "/" + s.maxHp[id], px, y + ph + 30 * d, 11, DIM, Paint.Align.LEFT);
                text(c, "MP " + s.mp[id] + "/" + s.maxMp[id], px, y + ph + 43 * d, 11, DIM, Paint.Align.LEFT);
                shown++;
            }
            float foot = 26 * d;   /* the hint line at the bottom */
            float ry = h - foot - pad - 22 * d, rx = pad;
            for (int i = 3; i < 8; i++) {
                int id = s.party[i];
                if (id > 7) continue;
                float pw = art != null ? art.portrait(c, id, rx, ry, 22 * d, 210) : 0;
                rx += (pw == 0 ? 34 * d : pw) + 6 * d;
            }
            Built b = builtFor(s);
            String name = b == null ? null : b.name;
            int lit = b == null ? 0 : b.lit;
            if (name != null) text(c, name + "  \u00B7  " + lit + (lit == 1 ? " node lit" : " nodes lit"), w - pad, h - foot - pad - 6 * d, 12, DIM, Paint.Align.RIGHT);
            p.setColor(Color.argb(90, 216, 181, 106));
            c.drawRect(pad, h - foot - 4 * d, w - pad, h - foot - 3 * d, p);
            text(c, "START  continue from this save" + (count > 1 ? "      \u25C0 \u25B6  other saves" : ""), w / 2, h - 10 * d, 11, GOLD, Paint.Align.CENTER);
            if (art == null || name == null) postInvalidateDelayed(250);   /* the art and grid load in the background */
        }
    }

    /** FFX-2's own menu art, read from the user's files: the stone plates and the ring of the
     *  dress-up screen, and the dresspheres' icons. */
    static final class X2Art {
        final Bitmap[] plates = new Bitmap[3];
        final Bitmap[] nodes = new Bitmap[20];   /* 1..19: a dressphere in a rune ring, glowing */
        Bitmap ring, icons, emblem;
        private static volatile X2Art loaded;
        private static boolean started;

        /** The art once it has loaded, or null (still loading, or the files are not there). */
        static X2Art get(Context c) {
            synchronized (X2Art.class) {
                if (!started) {
                    started = true;
                    File vbf = new File(Games.folder(c), "data/FFX2_Data.vbf");
                    Thread t = new Thread(() -> {
                        try { loaded = load(vbf); }
                        catch (Throwable e) { Log.w("ffx", "FFX-2 card art not loaded from " + vbf, e); }
                    }, "ffx-x2art");
                    t.setPriority(Thread.MIN_PRIORITY);
                    t.start();
                }
            }
            return loaded;
        }

        private static X2Art load(File vbf) throws Exception {
            final String menu = "ffx-2_data/gamedata/ps3data/menu/", dress = menu + "menu_dressup/d3d11/";
            X2Art a = new X2Art();
            try (BigFile f = new BigFile(vbf)) {
                GameFont.Archive arc = new GameFont.Archive(f);
                for (int i = 0; i < 3; i++) a.plates[i] = dxt1(arc.read(dress + "r0" + i + ".dds.phyre"), 512, 1024);
                /* the ring is stored squeezed: a circle of its own shape, cut out of the stone around it */
                Bitmap bg = dxt1(arc.read(dress + "bg.dds.phyre"), 512, 1024);
                a.ring = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888);
                android.graphics.BitmapShader cut = new android.graphics.BitmapShader(bg, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                android.graphics.Matrix m = new android.graphics.Matrix();
                m.setRectToRect(new RectF(51, 189, 461, 824), new RectF(0, 0, 800, 800), android.graphics.Matrix.ScaleToFit.FILL);
                cut.setLocalMatrix(m);
                Paint q = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                q.setShader(cut);
                new Canvas(a.ring).drawCircle(400, 400, 399, q);
                byte[] d = arc.read(menu + "d3d11/b_menu1.dds.phyre");
                Bitmap sheet = GameFont.dxt5(d, d.length - 1024 * 1024, 1024, 1024);
                a.icons = Bitmap.createBitmap(sheet, 0, 544, 720, 240);
                d = arc.read(menu + "menu_plate/tex/d3d11/12032_19_0_0_256_256.dds.phyre");
                Bitmap rune = Bitmap.createBitmap(GameFont.dxt5(d, d.length - 1024 * 1024, 1024, 1024), 6, 870, 146, 146);
                q.setShader(null);
                a.emblem = Bitmap.createBitmap(330, 330, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(a.emblem);
                c.drawBitmap(rune, null, new RectF(0, 0, 330, 330), q);
                c.drawBitmap(sheet, new android.graphics.Rect(778, 316, 1018, 570), new RectF(77, 69, 257, 259), q);
                for (int k = 1; k < 20; k++) {
                    a.nodes[k] = Bitmap.createBitmap(180, 180, Bitmap.Config.ARGB_8888);
                    c = new Canvas(a.nodes[k]);
                    q.setColor(Color.BLACK);
                    q.setShader(new RadialGradient(90, 90, 88, Color.argb(190, 255, 190, 225), Color.argb(0, 255, 190, 225), Shader.TileMode.CLAMP));
                    c.drawCircle(90, 90, 88, q);
                    q.setShader(null);
                    q.setColor(Color.argb(190, 44, 14, 48));
                    c.drawCircle(90, 90, 52, q);
                    q.setColor(Color.BLACK);
                    c.drawBitmap(rune, null, new RectF(16, 16, 164, 164), q);
                    a.draw(c, k, new RectF(48, 48, 132, 132), q);
                }
            }
            return a;
        }

        /** The icon of a job. */
        static int picture(int job) {
            return job == 24 || job == 25 ? 12 : job == 26 || job == 27 ? 14 : job >= 15 && job <= 23 ? 15 + (job - 15) / 3
                    : job == 28 ? 18 : job >= 29 && job <= 31 ? 19 : job;
        }

        /** The dresspheres as a web: eight around the emblem, eleven around those, joined, the owned
         *  ones lit (all without a save). It turns; the pictures stay upright. u: a 1080p screen's pixel. */
        void web(Canvas c, Paint p, float cx, float cy, float u, float turn, int owned, float alpha) {
            float[] x = new float[20], y = new float[20];
            for (int k = 1; k < 20; k++) {
                double t = k < 9 ? (k - 0.7) / 8 * 2 * Math.PI + turn : (k - 8.9) / 11 * 2 * Math.PI + turn;
                float r = (k < 9 ? 275 : 520) * u;
                x[k] = cx + r * (float) Math.cos(t); y[k] = cy + r * (float) Math.sin(t);
            }
            p.setStrokeWidth(3 * u);
            for (int k = 1; k < 20; k++) {
                line(c, p, x, y, k, k == 8 ? 1 : k == 19 ? 9 : k + 1, owned, alpha);
                /* an outer one also hangs on the inner one nearest to it; both rings turn alike, so that stays */
                if (k > 8) line(c, p, x, y, k, 1 + Math.round(((k - 8.9f) / 11 * 8 - 0.3f)) % 8, owned, alpha);
            }
            p.setColor(Color.BLACK);
            p.setAlpha(Math.round(240 * alpha));
            float r = 165 * u;
            c.drawBitmap(emblem, null, new RectF(cx - r, cy - r, cx + r, cy + r), p);
            for (int k = 1; k < 20; k++) {
                p.setAlpha(Math.round(((owned >> k & 1) != 0 ? 255 : 80) * alpha));
                r = 90 * u;
                c.drawBitmap(nodes[k], null, new RectF(x[k] - r, y[k] - r, x[k] + r, y[k] + r), p);
            }
            p.setAlpha(255);
        }

        private static void line(Canvas c, Paint p, float[] x, float[] y, int a, int b, int owned, float alpha) {
            boolean lit = (owned >> a & 1) != 0 && (owned >> b & 1) != 0;
            p.setColor(Color.argb(Math.round((lit ? 107 : 40) * alpha), 255, 214, 230));
            c.drawLine(x[a], y[a], x[b], y[b], p);
        }

        /** A dressphere's icon: nine to a row, 80 pixels each, in the order of the jobs; the
         *  trainers, mascots, festivalists and special dresspheres share one or have one a girl. */
        void icon(Canvas c, int job, RectF to, Paint p) {
            int k = picture(job);
            if (k >= 1 && k <= 19) draw(c, k, to, p);
        }

        private void draw(Canvas c, int k, RectF to, Paint p) {
            int x = k % 9 * 80, y = k / 9 * 80;
            c.drawBitmap(icons, new android.graphics.Rect(x, y, x + 80, y + 80), to, p);
        }

        /** An opaque DXT1 picture, the last thing in its file, stored bottom-up. */
        static Bitmap dxt1(byte[] d, int w, int h) {
            int[] px = new int[w * h], col = new int[4];
            int off = d.length - w * h / 2, bw = w / 4;
            for (int b = 0; b < bw * (h / 4); b++) {
                int o = off + b * 8, bx = b % bw * 4, by = b / bw * 4, c0 = u16(d, o), c1 = u16(d, o + 2), bits = u32(d, o + 4);
                int r0 = (c0 >> 11) * 255 / 31, g0 = (c0 >> 5 & 63) * 255 / 63, b0 = (c0 & 31) * 255 / 31;
                int r1 = (c1 >> 11) * 255 / 31, g1 = (c1 >> 5 & 63) * 255 / 63, b1 = (c1 & 31) * 255 / 31;
                col[0] = Color.rgb(r0, g0, b0); col[1] = Color.rgb(r1, g1, b1);
                if (c0 > c1) {
                    col[2] = Color.rgb((2 * r0 + r1) / 3, (2 * g0 + g1) / 3, (2 * b0 + b1) / 3);
                    col[3] = Color.rgb((r0 + 2 * r1) / 3, (g0 + 2 * g1) / 3, (b0 + 2 * b1) / 3);
                } else { col[2] = Color.rgb((r0 + r1) / 2, (g0 + g1) / 2, (b0 + b1) / 2); col[3] = Color.BLACK; }
                for (int p = 0; p < 16; p++) px[(h - 1 - by - (p >> 2)) * w + bx + (p & 3)] = col[bits >>> (2 * p) & 3];
            }
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        }
    }

    /** An FFX-2 save: the party on that game's stone plates, in their dresspheres. Drawn on a
     *  1240 x 1080 sheet, the bottom screen's size; the ring behind it is the backdrop's. */
    static final class X2Card extends View {
        private static final int TEXT = Color.rgb(236, 236, 230), GOLD = Color.rgb(248, 220, 104),
                AMBER = Color.rgb(212, 172, 104), MP = Color.rgb(118, 214, 160);
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final int width;
        private Save s;
        private int index, count;

        /** width: how wide, in pixels, or 0 for as large as fits. */
        X2Card(Context c, Save save, int index, int count, int width) {
            super(c);
            this.width = width;
            p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
            show(save, index, count);
        }

        /** Show this save, the index-th of count. */
        void show(Save save, int index, int count) {
            s = save; this.index = index; this.count = count;
            invalidate();
        }

        @Override protected void onMeasure(int ws, int hs) {
            float k = width > 0 ? width / 1240f : Math.min(MeasureSpec.getSize(ws) / 1240f, MeasureSpec.getSize(hs) / 1080f);
            setMeasuredDimension(Math.round(1240 * k), Math.round(1080 * k));
        }

        private void text(Canvas c, String t, float x, float y, float size, int col, Paint.Align al) {
            p.setTextSize(size);
            p.setColor(col);
            p.setTextAlign(al);
            p.setShadowLayer(8, 0, 0, Color.BLACK);
            c.drawText(t, x, y, p);
            p.clearShadowLayer();
        }

        @Override protected void onDraw(Canvas c) {
            final Paint.Align left = Paint.Align.LEFT, right = Paint.Align.RIGHT;
            c.save();
            c.scale(getWidth() / 1240f, getHeight() / 1080f);
            text(c, "CONTINUE", 60, 80, 34, AMBER, left);
            String when = new SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(new Date(s.saved));
            text(c, (s.slot == 1 ? "Autosave" : "Save " + (s.slot - 1)) + "  \u00B7  " + when, 1180, 80, 32, TEXT, right);
            if (count > 1) text(c, "\u25C0  " + (index + 1) + " / " + count + "  \u25B6", 620, 80, 34, GOLD, Paint.Align.CENTER);
            text(c, String.format(Locale.US, "Play time  %d:%02d", s.seconds / 3600, s.seconds / 60 % 60), 60, 144, 44, TEXT, left);
            text(c, String.format(Locale.US, "%,d Gil", s.gil), 1180, 144, 44, TEXT, right);

            X2Data data = X2Data.get(getContext());
            X2Art art = X2Art.get(getContext());
            boolean wait = data == null || art == null;
            final float y = 190, w = 388, h = 640;
            for (int i = 0; i < 3; i++) {
                int who = s.who[i];
                if (who < 0) continue;
                float x = 28 + i * 398;
                p.setColor(Color.argb(110, 0, 0, 0));
                c.drawRect(x + 6, y + 10, x + w + 6, y + h + 10, p);
                p.setColor(Color.rgb(60, 58, 46));   /* until the plate has loaded */
                if (art == null) c.drawRect(x, y, x + w, y + h, p);
                p.setColor(Color.BLACK);   /* pictures take the paint's opacity: whole */
                if (art != null) c.drawBitmap(art.plates[i], null, new RectF(x, y, x + w, y + h), p);
                int creature = data == null || who < 3 ? 0 : data.creature(s.monster[i]);
                Bitmap face = data == null ? null : data.face(who, s.job[i], creature);
                if (face != null) {
                    float k = Math.min(300f / face.getHeight(), 312f / face.getWidth());
                    float fw = face.getWidth() * k, fh = face.getHeight() * k, mid = x + w / 2;
                    c.drawBitmap(face, null, new RectF(mid - fw / 2, y + 390 - fh, mid + fw / 2, y + 390), p);
                } else if (who < 3 || creature > 0) wait = true;
                float l = x + 46, r = x + w - 46;
                text(c, s.names[i], l, y + 440, 48, TEXT, left);
                if (data != null) {
                    if (who < 3) text(c, "Lv " + data.level(who, s.exp[i])[0], r, y + 440, 36, TEXT, right);
                    if (art != null) { p.setColor(Color.BLACK); art.icon(c, s.job[i], new RectF(l - 4, y + 448, l + 60, y + 512), p); }
                    String job = data.job(s.job[i]);
                    p.setTextSize(38);
                    float room = r - l - 68, wide = p.measureText(job);
                    text(c, job, l + 68, y + 494, wide > room ? 38 * room / wide : 38, GOLD, left);
                }
                text(c, "HP " + s.hp[i], l, y + 546, 34, TEXT, left);
                text(c, "MP " + s.mp[i], r, y + 546, 34, MP, right);
            }
            text(c, s.grids + (s.grids == 1 ? " garment grid" : " garment grids"), 60, 930, 36, TEXT, left);
            text(c, "START  continue from this save" + (count > 1 ? "      \u25C0 \u25B6  other saves" : ""), 620, 1000, 34, GOLD, Paint.Align.CENTER);
            c.restore();
            if (wait) postInvalidateDelayed(250);   /* the names, plates and portraits load in the background */
        }
    }
}
