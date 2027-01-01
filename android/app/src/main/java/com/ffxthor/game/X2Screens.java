package com.ffxthor.game;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/**
 * FFX-2 on the bottom screen: the fight (the girls in the dresspheres they wear, the ATB gauges,
 * the enemies), and out of it the party, how much of each dressphere is learned, and the garment
 * grids. Drawn with the panel's own pieces (BattlePanel.PanelView).
 */
final class X2Screens {
    /* the colours of FFX-2's own menus: khaki plates on dark marble, HP in gold, MP in green, bronze labels */
    static final int TEXT = Color.rgb(236, 236, 230), SOFT = Color.rgb(208, 206, 190), DIM = Color.rgb(212, 172, 104),
            FAINT = Color.rgb(150, 148, 134), GOLD = Color.rgb(248, 220, 104), GAIN = Color.rgb(140, 226, 184), LOW = Color.rgb(255, 120, 84),
            HP = Color.rgb(240, 200, 64), MP = Color.rgb(118, 214, 160), ATB = Color.rgb(226, 128, 170), LIT = Color.argb(190, 150, 143, 100);
    static final String[] TABS = { "Party", "Dresses", "Grids", "Story", "Cheats" }, GIRLS = { "Yuna", "Rikku", "Paine" };

    /** The statuses that are on or off, by bit (KO is seen by the HP). */
    private static final String[] ON = { null, "Petrify", "Sleep", "Silence", "Darkness", "Poison", "Confuse", "Berserk", "Curse",
            "Defend", "Eject", "Max HP x2", "Max MP x2", "MP 0", "9999", "Critical", "Pointless", "Itchy", "Auto-Life" };
    private static final int ON_GOOD = 1 << 9 | 0x1F << 11 | 1 << 18;
    /** Those with time left, or a level up or down. */
    private static final String[] TIMED = { "Shell", "Protect", "Reflect", "Regen", "Haste", "Slow", "Stop", "Strength", "Magic",
            "Defense", "Magic Def.", "Accuracy", "Evasion", "Luck", "Doom", "No Physical", "No Magic", "Invincible" };

    /** The dresspheres in the runtime's order (x2_snapshot): the job for each girl. */
    static int job(int row, int who) {
        switch (row) {
            case 11: return who == 0 ? 12 : 23 + who;
            case 13: return who == 0 ? 14 : 25 + who;
            case 14: return 28;
            case 15: return 29 + who;
            case 16: return 15 + 3 * who;
            default: return row + 1;
        }
    }
    static final int ROWS = 17;

    private final BattlePanel.PanelView v;
    private X2Data data;
    private JSONObject field;
    private int page;
    int sheet;
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    X2Screens(BattlePanel.PanelView v) { this.v = v; grid = new X2Grid(this, v); }

    void field(JSONObject f) {
        field = f;
        follow(f.optInt("sc"));
        if (data == null) data = X2Data.get(v.getContext());
        if (dress == null) dress = new X2Dress(this, v);
        if (data != null) dress.news(f, data);
    }

    /* the game's own menu, followed when the player wants it: the page that goes with the screen just
       opened, and back when it closes, unless the player went somewhere else by then */
    private int gameAt, cameFrom = -1, wentTo;
    private Boolean follows;
    private void follow(int at) {
        if (follows == null) follows = v.getContext().getSharedPreferences(StartActivity.PREFS, 0).getBoolean(StartActivity.FOLLOW_X2, false);
        if (!follows || at == gameAt) return;
        gameAt = at;
        int to = at == 2 ? 0 : at == 3 ? 2 : at == 4 || at == 6 ? 1 : -1;   /* Equip; Garment Grids; Abilities, Dresspheres */
        if (to >= 0 && to != page) {
            if (cameFrom < 0) cameFrom = page;
            open(to);
            wentTo = to;
        } else if (at == 0 && cameFrom >= 0) {
            if (page == wentTo) open(cameFrom);
            cameFrom = -1;
        }
    }

    static void statuses(BattlePanel.Actor a) {
        for (int b = 1; b < ON.length; b++) if ((a.s & 1 << b) != 0) BattlePanel.PanelView.want(a, ON[b], (ON_GOOD & 1 << b) != 0);
        for (int k = 0; k < TIMED.length; k++) {
            int n = a.levels[k];
            if (n == 0) continue;
            if (k >= 7 && k <= 13) BattlePanel.PanelView.want(a, TIMED[k] + (n > 0 ? " +" : " ") + n, n > 0);
            else BattlePanel.PanelView.want(a, k == 14 ? "Doom " + (n & 0xff) : TIMED[k], k != 5 && k != 6 && k != 14);
        }
    }

    // ---------------------------------------------------------------- touch

    /** What can be touched on the page as it was last drawn. */
    private static final class Spot { final RectF r = new RectF(); Runnable act; }
    private final java.util.ArrayList<Spot> spots = new java.util.ArrayList<>();
    private int used;
    private float downX, downY;
    private final RectF lit = new RectF();
    private long litAt, downAt;
    /** Opened from the list: a member of the party. */
    private int person = -1;
    private X2Dress dress;
    private final X2Grid grid;
    private boolean gridUp;    /* in a fight: a garment grid in place of it */
    X2Dress dress() { if (dress == null) dress = new X2Dress(this, v); dress.tables(data); return dress; }
    private void openGrid(int who) { grid.follow(who); gridUp = true; }
    private int picked = -1;   /* in a fight: the party's member looked at, else the enemy chosen */

    void spot(float x, float y, float w, float h, Runnable act) {
        if (used == spots.size()) spots.add(new Spot());
        Spot s = spots.get(used++);
        s.r.set(x, y, x + w, y + h);
        s.act = act;
    }

    /** True when the page changes. A tap does what is under it; a swipe turns the page. */
    boolean touch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = x; downY = y;
            downAt = SystemClock.uptimeMillis();
            held.setEmpty();
            for (int i = used - 1; i >= 0; i--) if (spots.get(i).r.contains(x, y)) { held.set(spots.get(i).r); break; }
            return false;
        }
        if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) held.setEmpty();
        if (e.getActionMasked() != MotionEvent.ACTION_UP) return false;
        float dx = x - downX;
        if (Math.abs(dx) > 14 * v.u && Math.abs(dx) > 1.5f * Math.abs(y - downY)) {
            held.setEmpty();
            int by = dx < 0 ? 1 : -1;
            if (v.battle) {   /* to the garment grid of the one whose turn it is; there, on to the next girl */
                if (gridUp) grid.swipe(by);
                else {
                    BattlePanel.Actor who = null;
                    for (BattlePanel.Actor a : v.party) if (a.plate >= 0 && (who == null || a.slot == v.turn)) who = a;
                    if (who == null || data == null || data.layout(who.plate) == null) return false;
                    openGrid(who.who);
                }
                return true;
            }
            if (page == 0 && person >= 0) person = Math.floorMod(person + by, Math.max(1, v.party.size()));
            else if (page == 2 && !grid.list) grid.swipe(by);
            else if (page != 1 || dress == null || !dress.swipe(by)) sheet += by;
            return true;
        }
        if (Math.hypot(dx, y - downY) > 9 * v.u) { held.setEmpty(); return false; }   /* a drag, not a tap */
        Spot hit = null;
        float near = 2.4f * v.u;
        for (int i = used - 1; i >= 0; i--) {   /* the last drawn is on top */
            Spot s = spots.get(i);
            float ox = Math.max(0, Math.max(s.r.left - downX, downX - s.r.right)), oy = Math.max(0, Math.max(s.r.top - downY, downY - s.r.bottom));
            float far = Math.max(ox, oy);
            if (far == 0) { hit = s; break; }
            if (far < near) { near = far; hit = s; }
        }
        if (hit != null) {
            lit.set(hit.r);
            litAt = SystemClock.uptimeMillis();
            hit.act.run();
            return true;
        }
        return false;
    }

    private void open(int to) { page = to; sheet = 0; person = -1; if (dress != null) dress.home(); grid.home(); if (to == 3 && story != null) story.opened(); }

    // what the story tracker draws with
    private X2Story story;
    /** The story's pages have the fight's backdrop. */
    boolean dark() { return data != null && page == 3; }
    void first() { sheet = 0; }
    int sheet(int pages) { return Math.floorMod(sheet, pages); }
    Bitmap placePicture(int room) { return data == null ? null : data.place(room); }
    void picture(Canvas c, Bitmap b, float x, float y, float w, float h) {
        src.set(0, 0, b.getWidth(), b.getHeight());
        dst.set(x, y, x + w, y + h);
        v.fill.setColor(Color.BLACK);
        v.fill.setFilterBitmap(true);
        c.drawBitmap(b, src, dst, v.fill);
    }
    void outline(Canvas c, float x, float y, float w, float h, int col) {
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(0.24f * v.u);
        edge.setColor(col);
        c.drawRect(x, y, x + w, y + h, edge);
    }
    void check(Canvas c, float x, float y, float s, int col) {
        shape.rewind();
        shape.moveTo(x + 0.22f * s, y + 0.52f * s);
        shape.lineTo(x + 0.43f * s, y + 0.74f * s);
        shape.lineTo(x + 0.79f * s, y + 0.27f * s);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(0.13f * s);
        edge.setColor(col);
        c.drawPath(shape, edge);
    }
    void foot(Canvas c, int at, int pages, float right, float y) { foot(c, at, pages, 0, right, y); }
    /** A page turner with an arrow, for the pages with big text. */
    void turn(Canvas c, int at, int pages, float x, float y, float w, float h) {
        if (pages < 2) return;
        v.fill.setColor(Color.argb(90, 0, 0, 0));
        c.drawRect(x, y, x + w, y + h, v.fill);
        outline(c, x, y, w, h, Color.rgb(136, 144, 168));
        v.small.setTextAlign(Paint.Align.CENTER);
        v.smallText(c, "Page " + (at + 1) + " of " + pages + "   >", x + w / 2, y + h / 2 + 1.25f * v.u, 3.6f * v.u, TEXT);
        v.small.setTextAlign(Paint.Align.LEFT);
        spot(x, y, w, h, () -> sheet++);
    }
    void ribbonNote(Canvas c, String t, float x, float y) { v.smallText(c, t, x, y, 3.5f * v.u, TEXT); }

    /** From one of the party to her dressphere, and back. */
    private void openSphere(int row, int who) { page = 1; sheet = 0; dress.open(who, row, true); }
    void backToPerson() { page = 0; sheet = 0; }

    /** A button: a lighter plate. */
    void button(Canvas c, String s, float x, float y, float w, float h, boolean on, Runnable act) {
        v.highlight(c, x, y, w, h, on ? LIT : Color.argb(110, 150, 143, 100));
        v.small.setTextAlign(Paint.Align.CENTER);
        v.smallText(c, s, x + w / 2, y + h / 2 + 1.2f * v.u, 3.3f * v.u, on ? TEXT : SOFT);
        v.small.setTextAlign(Paint.Align.LEFT);
        spot(x, y, w, h, act);
    }

    /** What an enemy is, once its table is read. */
    void elements(BattlePanel.Actor a) { if (data != null) data.elements(a.id, a.el); }

    void draw(Canvas c, int w, int h, long now, float dt) {
        if (data == null) data = X2Data.get(v.getContext());
        v.clearText(true);
        used = 0;
        if (v.battle) {
            if (gridUp && (data == null || !grid.fight(c, data, w, h, () -> gridUp = false))) gridUp = false;
            if (!gridUp) fight(c, w, h, now, dt);
        } else {
            if (gridUp) { gridUp = false; grid.home(); }
            picked = -1;
            toldOf = null;
            out(c, w, h, now, dt);
        }
        if (now - litAt < 300) v.live((lc, t) -> {   /* a thin gold edge on what was touched, gone at once */
            float f = 1 - (t - litAt) / 200f;
            if (f > 0) outline(lc, lit.left, lit.top, lit.width(), lit.height(), Color.argb((int) (120 * Math.min(1, f)), 248, 220, 104));
        });
        v.clearText(false);
    }

    // ---------------------------------------------------------------- pieces

    private Bitmap stone;
    private final LinearGradient metal = new LinearGradient(0, 0, 1, 0,
            new int[] { Color.argb(238, 98, 94, 70), Color.argb(238, 60, 58, 46), Color.argb(238, 32, 32, 30) },
            new float[] { 0, 0.45f, 1 }, Shader.TileMode.CLAMP);
    private final Matrix fit = new Matrix();

    /** Dark marble with worn rings cut into it, drawn once. */
    void backdrop(Canvas c, int w, int h) {
        if (stone == null || stone.getWidth() != w || stone.getHeight() != h) {
            stone = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas b = new Canvas(stone);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(new LinearGradient(0, 0, w * 0.4f, h, Color.rgb(78, 78, 80), Color.rgb(36, 36, 39), Shader.TileMode.CLAMP));
            b.drawRect(0, 0, w, h, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            float s = Math.min(w, h) / 100f;
            java.util.Random n = new java.util.Random(2003);
            for (int i = 0; i < 70; i++) {   /* the veins */
                float x = n.nextFloat() * w, y = n.nextFloat() * h, dir = -0.5f + n.nextFloat() * 0.9f;
                p.setColor(n.nextInt(3) == 0 ? Color.argb(20, 220, 220, 214) : Color.argb(46, 10, 10, 12));
                for (int k = 0; k < 14; k++) {
                    float a = dir + (n.nextFloat() - 0.5f) * 1.5f, l = (1 + 3 * n.nextFloat()) * s;
                    float x2 = x + l * (float) Math.cos(a), y2 = y + l * (float) Math.sin(a);
                    p.setStrokeWidth((0.1f + 0.5f * n.nextFloat()) * s);
                    b.drawLine(x, y, x2, y2, p);
                    x = x2;
                    y = y2;
                }
            }
            ring(b, p, w * 0.06f, h * 0.16f, 34 * s, s);
            ring(b, p, w * 0.95f, h * 0.88f, 46 * s, s);
        }
        c.drawBitmap(stone, 0, 0, null);
    }

    private static void ring(Canvas b, Paint p, float x, float y, float r, float s) {
        for (int k = 0; k < 2; k++) {   /* cut in: a dark edge and a light one beside it */
            float d = k * 0.25f * s;
            p.setColor(k == 0 ? Color.argb(90, 12, 12, 14) : Color.argb(34, 230, 230, 220));
            p.setStrokeWidth(0.3f * s);
            for (float f : new float[] { 1, 0.93f, 0.7f, 0.66f, 0.3f }) b.drawCircle(x + d, y + d, r * f, p);
            for (int t = 0; t < 48; t++) {
                double a = t * Math.PI / 24;
                float cx = (float) Math.cos(a), cy = (float) Math.sin(a);
                b.drawLine(x + d + cx * r * 0.93f, y + d + cy * r * 0.93f, x + d + cx * r * (t % 4 == 0 ? 0.7f : 0.87f), y + d + cy * r * (t % 4 == 0 ? 0.7f : 0.87f), p);
            }
        }
    }

    /** A plate as FFX-2's menus have them: khaki metal into black, square, a lit edge, a shadow. */
    void plate(Canvas c, float x, float y, float w, float h) {
        float e = Math.max(1f, 0.25f * v.u), d = 0.9f * v.u;
        v.fill.setColor(Color.argb(90, 0, 0, 0));
        c.drawRect(x + d, y + d, x + w + d, y + h + d, v.fill);
        fit.setScale(w, 1);
        fit.postTranslate(x, 0);
        metal.setLocalMatrix(fit);
        v.fill.setColor(Color.BLACK);
        v.fill.setShader(metal);
        c.drawRect(x, y, x + w, y + h, v.fill);
        v.fill.setShader(null);
        v.fill.setColor(Color.argb(200, 174, 168, 128));
        c.drawRect(x, y, x + w, y + e, v.fill);
        c.drawRect(x, y, x + e, y + h, v.fill);
        v.fill.setColor(Color.argb(150, 12, 12, 10));
        c.drawRect(x, y + h - e, x + w, y + h, v.fill);
        c.drawRect(x + w - e, y, x + w, y + h, v.fill);
    }

    /** The face, as big as this room lets it be, standing on its bottom edge; until it has
     *  loaded, the initial. */
    private void face(Canvas c, BattlePanel.Actor a, float x, float y, float w, float h, boolean faint) {
        Bitmap b = data == null ? null : data.face(a.who, a.job, a.portrait);
        String name = a.name;
        if (b != null) {
            float k = Math.min(w / b.getWidth(), h / b.getHeight()), fw = b.getWidth() * k;
            dst.set(x + (w - fw) / 2, y + h - b.getHeight() * k, x + (w + fw) / 2, y + h);
            src.set(0, 0, b.getWidth(), b.getHeight());
            v.fill.setColor(Color.argb(faint ? 110 : 255, 0, 0, 0));
            v.fill.setFilterBitmap(true);
            c.drawBitmap(b, src, dst, v.fill);
        } else {
            v.text.setTextAlign(Paint.Align.CENTER);
            v.shadowText(c, name.isEmpty() ? "?" : name.substring(0, 1), x + w / 2, y + h * 0.68f, h * 0.5f, SOFT);
            v.text.setTextAlign(Paint.Align.LEFT);
        }
    }

    private String dress(int job) { return data == null || job == 0 ? "" : data.job(job); }

    /** HP or MP: label, number, the most it can be, and a bar under them. */
    private void meter(Canvas c, String what, int col, float shown, float trail, int now, int max, float x, float y, float w, int numCol) {
        float u = v.u;
        v.smallText(c, what, x, y, 2.6f * u, col);
        v.small.setTextSize(2.7f * u);
        String m = "/ " + max;
        float mw = v.width(v.small, m);
        v.smallText(c, m, x + w - mw, y, 2.7f * u, SOFT);
        v.right(c, Integer.toString(Math.round(shown)), x + w - mw - u, y, 4f * u, numCol);
        v.bar(c, x, y + 1.3f * u, w, 1.1f * u, max > 0 ? shown / max : 0, max > 0 ? trail / max : 0, now * 4 < max && what.equals("HP") ? LOW : col, 0);
    }

    // ---------------------------------------------------------------- the fight

    /* drawn as the game draws its own fight: green bands between gold double lines, the slanted
     * gauges with a white edge, purple strips, the sweep behind whose turn it is */
    private static final int BAND = Color.argb(190, 56, 116, 82), STRIP = Color.argb(224, 90, 36, 144), RIBBON = Color.argb(240, 132, 40, 90),
            RULE = Color.rgb(230, 207, 106), EDGE = Color.rgb(244, 246, 240), READY = Color.rgb(116, 214, 112), FILLING = Color.rgb(84, 176, 92),
            FOE = Color.rgb(226, 104, 158), FOE_HP = Color.rgb(236, 84, 84), HEAD = Color.rgb(246, 190, 60), PINK = Color.rgb(246, 180, 226);
    private final LinearGradient across = new LinearGradient(0, 0, 1, 0, new int[] { 0x00FFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0x40FFFFFF },
            new float[] { 0, 0.12f, 0.7f, 1 }, Shader.TileMode.CLAMP);
    private final java.util.HashMap<Integer, LinearGradient> shades = new java.util.HashMap<>();
    private final java.util.HashMap<Integer, android.graphics.PorterDuffColorFilter> tints = new java.util.HashMap<>();
    final android.graphics.Path shape = new android.graphics.Path();
    final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final android.graphics.PorterDuffColorFilter SWEEP = new android.graphics.PorterDuffColorFilter(Color.rgb(222, 74, 104), android.graphics.PorterDuff.Mode.SRC_IN);
    private Bitmap night;
    private boolean nightDone;

    private android.graphics.PorterDuffColorFilter tint(int col) {
        android.graphics.PorterDuffColorFilter t = tints.get(col);
        if (t == null) tints.put(col, t = new android.graphics.PorterDuffColorFilter(col, android.graphics.PorterDuff.Mode.MULTIPLY));
        return t;
    }

    /** The fight's backdrop: deep blue, the game's emblem faint in it; drawn once. */
    void night(Canvas c, int w, int h) {
        Bitmap mark = data == null ? null : data.emblem;
        if (night == null || night.getWidth() != w || night.getHeight() != h || !nightDone && mark != null) {
            night = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            nightDone = mark != null;
            Canvas b = new Canvas(night);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            p.setShader(new android.graphics.RadialGradient(w * 0.6f, h * 0.3f, Math.max(w, h) * 0.8f, Color.rgb(44, 60, 116), Color.rgb(12, 16, 36), Shader.TileMode.CLAMP));
            b.drawRect(0, 0, w, h, p);
            p.setShader(null);
            if (mark != null) {
                p.setAlpha(24);
                float mh = h * 0.56f, mw = mh * mark.getWidth() / mark.getHeight();
                b.drawBitmap(mark, null, new RectF(w - mw * 0.95f, h - mh, w + mw * 0.05f, h), p);
            }
        }
        c.drawBitmap(night, 0, 0, null);
    }

    /** A colour across the screen, fading at both ends. */
    void across(Canvas c, float x, float y, float w, float h, int col) {
        fit.setScale(w, 1);
        fit.postTranslate(x, 0);
        across.setLocalMatrix(fit);
        v.fill.setColor(Color.argb(Color.alpha(col), 0, 0, 0));   /* the shader is drawn at the paint's alpha */
        v.fill.setShader(across);
        v.fill.setColorFilter(tint(col | 0xFF000000));
        c.drawRect(x, y, x + w, y + h, v.fill);
        v.fill.setColorFilter(null);
        v.fill.setShader(null);
    }

    void rules(Canvas c, float x, float y, float w) {
        float t = 0.24f * v.u;
        across(c, x, y - 1.5f * t, w, t, RULE);
        across(c, x, y + 0.5f * t, w, t, RULE);
    }

    /** The game's gauge: a bar cut on the slant. */
    void slanted(Canvas c, float x, float y, float w, float h, float full, float trail, int col, boolean edged) {
        cut(x, y, w, h);
        v.fill.setColor(Color.argb(160, 6, 8, 16));
        c.drawPath(shape, v.fill);
        if (trail > full) part(c, x, y, w, h, trail, Color.rgb(255, 190, 176));
        if (full > 0) part(c, x, y, w, h, full, col);
        if (!edged) return;
        cut(x, y, w, h);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(0.26f * v.u);
        edge.setColor(EDGE);
        c.drawPath(shape, edge);
    }

    private void part(Canvas c, float x, float y, float w, float h, float full, int col) {
        LinearGradient g = shades.get(col);
        if (g == null) shades.put(col, g = new LinearGradient(0, 0, 0, 1, mix(col, 255, 0.35f), mix(col, 0, 0.2f), Shader.TileMode.CLAMP));
        fit.setScale(1, h);
        fit.postTranslate(0, y);
        g.setLocalMatrix(fit);
        v.fill.setColor(Color.BLACK);
        v.fill.setShader(g);
        float fw = w * Math.min(1, full), least = 2.3f * h;
        cut(x, y, Math.max(fw, least), h);
        int save = -1;
        if (fw < least) { save = c.save(); c.clipRect(x, y, x + fw, y + h); }
        c.drawPath(shape, v.fill);
        if (save >= 0) c.restoreToCount(save);
        v.fill.setShader(null);
    }

    private static int mix(int col, int to, float k) {
        return Color.rgb((int) (Color.red(col) + (to - Color.red(col)) * k), (int) (Color.green(col) + (to - Color.green(col)) * k), (int) (Color.blue(col) + (to - Color.blue(col)) * k));
    }

    private void cut(float x, float y, float w, float h) {
        float s = 1.15f * h;
        shape.rewind();
        shape.moveTo(x, y + h);
        shape.lineTo(x + s, y);
        shape.lineTo(x + w, y);
        shape.lineTo(x + w, y + 0.45f * h);
        shape.lineTo(x + w - s, y + h);
        shape.close();
    }

    /** The dressphere's icon; its width with the gap after it, 0 while it loads. */
    private float icon(Canvas c, int job, float x, float y, float s) {
        Bitmap b = data == null ? null : data.icons;
        int k = job == 0 ? 0 : StartArt.X2Art.picture(job);
        if (b == null || k < 1 || k > 19) return 0;
        src.set(k % 9 * 80, k / 9 * 80, k % 9 * 80 + 80, k / 9 * 80 + 80);
        dst.set(x, y, x + s, y + s);
        v.fill.setColor(Color.BLACK);
        v.fill.setFilterBitmap(true);
        c.drawBitmap(b, src, dst, v.fill);
        return s + 0.7f * v.u;
    }

    private void fight(Canvas c, int w, int h, long now, float dt) {
        float u = v.u, y = 2 * u, row = 16.2f * u, step = 17.1f * u;
        List<BattlePanel.Actor> p = v.party, e = v.enemies;
        for (int i = 0; i < p.size(); i++, y += step) {
            final BattlePanel.Actor a = p.get(i);
            final int me = i;
            v.step(a, dt);
            spot(0, y, w, row, () -> { boolean open = picked == me && toldOf == null; picked = open ? -1 : me; toldOf = null; });
            boolean ko = a.hp == 0, up = !ko && v.turn == a.slot && a.od >= 100;
            across(c, 0, y, w, row, BAND);
            if (up && data != null && data.sweep != null) {
                dst.set(0, y + 0.4f * u, w, y + row - 0.4f * u);
                src.set(0, 0, data.sweep.getWidth(), data.sweep.getHeight());
                v.fill.setColor(Color.BLACK);
                v.fill.setFilterBitmap(true);
                v.fill.setColorFilter(SWEEP);
                c.drawBitmap(data.sweep, src, dst, v.fill);
                v.fill.setColorFilter(null);
            }
            if (picked == i) across(c, 0, y, w, row, Color.argb(70, 255, 244, 190));
            rules(c, 0, y, w);
            rules(c, 0, y + row, w);
            float nx = 20.4f * u, nw = 27.6f * u, hx = 51 * u, right = w - 3 * u, hw = 36 * u, mx = hx + hw + 2.6f * u, base = y + 5 * u;
            face(c, a, 1.6f * u, y - 0.4f * u, 17.6f * u, row + 0.3f * u, ko);
            v.fitText(c, a.name, nx, base, 4.7f * u, nw, ko ? FAINT : up ? TEXT : HEAD);
            float iw = icon(c, a.job, nx, base + 1.4f * u, 4.2f * u);
            atb(a.slot, nx, y + 12 * u, nw, 2.6f * u, true, 8.8f * u, 2.6f * u);
            v.small.setTextSize(3.1f * u);
            v.fitText(c, dress(a.job), nx + iw, base + 4.7f * u, 3.1f * u, nw - iw - (a.plate >= 0 ? 2.4f * u : 0), GOLD);
            boolean low = a.hp * 4 < a.mhp;
            number(c, "HP", HEAD, a.shownHp, a.mhp, hx, base, hw, ko ? FAINT : low ? GOLD : TEXT);
            slanted(c, hx, base + 1.7f * u, hw, 1.7f * u, a.mhp > 0 ? a.shownHp / a.mhp : 0, a.mhp > 0 ? a.trailHp / a.mhp : 0, low ? LOW : HP, false);
            number(c, "MP", MP, a.mp, a.mmp, mx, base, right - mx, TEXT);
            slanted(c, mx, base + 1.7f * u, right - mx, 1.7f * u, a.mmp > 0 ? (float) a.mp / a.mmp : 0, 0, MP, false);
            boolean web = data != null && data.layout(a.plate) != null;   /* her garment grid, a touch away */
            if (web) {
                final int girl = a.who;
                v.small.setTextSize(3.1f * u);
                float dw = Math.min(nw - iw, v.width(v.small, dress(a.job))), ly = base + 6 * u;   /* the dressphere's name leads there too */
                v.fill.setColor(RULE);
                c.drawRect(nx, ly, nx + iw + dw, ly + 0.22f * u, v.fill);
                arrow(c, nx + iw + dw + 0.9f * u, base + 3.7f * u, 0.9f * u);
                spot(nx, base + 0.8f * u, nw, 5.6f * u, () -> openGrid(girl));
                gridButton(c, a, mx, y + 9.1f * u, right - mx, 6.6f * u);
            }
            labels(a);
            v.statuses(c, a, hx, base + 5 * u, (web ? mx - 1.2f * u : right) - hx, 4.2f * u);
            v.label = null;
            final String who = a.key;
            final float px = hx + hw * 0.4f, py = y + 3 * u;
            v.live((lc, t) -> v.pops(lc, who, px, py, t));
        }
        if (e.isEmpty()) return;
        y += 0.6f * u;
        float info = h - 19 * u;
        int n = Math.min(8, e.size()), cols = n > 3 ? 2 : 1, lines = (n + cols - 1) / cols;
        float rh = Math.min(8.1f * u, (info - 0.8f * u - y) / lines), cw = (float) w / cols;
        for (int i = 0; i < n; i++) {
            BattlePanel.Actor a = e.get(i);
            v.step(a, dt);
            enemy(c, a, i, i % cols * cw, y + i / cols * rh, cw, rh - 0.6f * u, cols > 1);
        }
        if (told(c, info, w, h)) return;
        if (picked >= 0 && picked < p.size()) member(c, p.get(picked), info, w, h);
        else about(c, e.get(Math.min(v.selected, n - 1)), info, w);
    }

    // the button to a girl's garment grid

    private final RectF held = new RectF();   /* pressed now: lit until let go */
    private static final int WEB = Color.rgb(27, 78, 56), WEB_ON = Color.rgb(38, 116, 74), WEB_EDGE = Color.rgb(168, 151, 90),
            SPECIAL = Color.rgb(148, 56, 122), SPECIAL_EDGE = Color.rgb(255, 180, 232), WORN = Color.rgb(255, 154, 224);

    /** Green and gold as the bars are. Gold when a change would turn a bonus on; pink, and named
     *  for it, when she can change to her special dressphere, which comes first. A dot for each
     *  dressphere on the grid, lit once worn. */
    private void gridButton(Canvas c, BattlePanel.Actor a, float x, float y, float w, float h) {
        float u = v.u;
        int[] st = grid.state(a, data);
        boolean ready = st[2] != 0, gain = !ready && st[3] != 0;
        v.highlight(c, x, y, w, h, ready ? SPECIAL : gain ? WEB_ON : WEB);
        dst.set(x, y, x + w, y + h);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth((ready || gain ? 0.36f : 0.2f) * u);
        edge.setColor(ready ? SPECIAL_EDGE : gain ? GOLD : WEB_EDGE);
        c.drawRoundRect(dst, 0.6f * u, 0.6f * u, edge);
        String t = ready ? "Ready!" : "Grid";
        float size = 3.3f * u, base = y + (st[1] > 0 ? 3.7f : 4.5f) * u;
        v.small.setTextSize(size);
        float tw = v.width(v.small, t), ix = x + (w - tw - 4.2f * u) / 2, iy = base - 1.2f * u;
        edge.setStrokeWidth(0.24f * u);
        edge.setColor(Color.rgb(233, 223, 174));
        shape.rewind();
        shape.moveTo(ix + 1.6f * u, iy - 1.1f * u); shape.lineTo(ix + 0.4f * u, iy + 1.1f * u); shape.lineTo(ix + 2.8f * u, iy + 1.1f * u); shape.close();
        c.drawPath(shape, edge);
        dot(c, ix + 1.6f * u, iy - 1.1f * u, 0.62f * u, GOLD, true);
        dot(c, ix + 0.4f * u, iy + 1.1f * u, 0.62f * u, GAIN, true);
        dot(c, ix + 2.8f * u, iy + 1.1f * u, 0.62f * u, Color.rgb(111, 160, 255), true);
        v.smallText(c, t, ix + 4.2f * u, base, size, TEXT);
        float gap = Math.min(2.1f * u, (w - 2 * u) / Math.max(1, st[1]));
        for (int k = 0; k < st[1]; k++)
            dot(c, x + w / 2 + (k - (st[1] - 1) / 2f) * gap, y + 5.25f * u, 0.55f * u, k >= st[0] ? Color.rgb(169, 196, 174) : ready ? Color.WHITE : WORN, k < st[0]);
        v.live((lc, now) -> {
            if (ready || gain) {
                glow.setStyle(Paint.Style.STROKE);
                float p = 0.5f + 0.5f * (float) Math.sin(BattlePanel.still(now) % 2400 / 2400f * 2 * Math.PI);
                for (int k = 1; k <= 3; k++) {
                    glow.setStrokeWidth(0.36f * u);
                    glow.setColor((ready ? SPECIAL_EDGE : GOLD) & 0xFFFFFF | (int) (p * (170 - 45 * k)) << 24);
                    float o = 0.16f * k * u;   /* within the gap: nothing beside it is covered */
                    lc.drawRoundRect(x - o, y - o, x + w + o, y + h + o, 0.6f * u + o, 0.6f * u + o, glow);
                }
            }
            if (!held.isEmpty() && held.contains(x + w / 2, y + h / 2)) {
                glow.setStyle(Paint.Style.FILL);
                glow.setColor(Color.argb(96, 255, 246, 200));
                lc.drawRoundRect(x, y, x + w, y + h, 0.6f * u, 0.6f * u, glow);
            }
        });
        final int girl = a.who;
        spot(x, y, w, h, () -> {   /* lit long enough to be seen, then the grid */
            litAt = 0;
            v.postDelayed(() -> { held.setEmpty(); if (v.battle) openGrid(girl); v.dirty = true; }, Math.max(0, 110 - (SystemClock.uptimeMillis() - downAt)));
        });
    }

    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);

    private void dot(Canvas c, float x, float y, float r, int col, boolean full) {
        v.fill.setColor(col);
        if (full) { c.drawCircle(x, y, r, v.fill); return; }
        edge.setStrokeWidth(0.18f * v.u);
        edge.setColor(col);
        c.drawCircle(x, y, r, edge);
    }

    private void arrow(Canvas c, float x, float y, float r) {
        shape.rewind();
        shape.moveTo(x, y - r); shape.lineTo(x + 1.2f * r, y); shape.lineTo(x, y + r); shape.close();
        v.fill.setColor(RULE);
        c.drawPath(shape, v.fill);
    }

    // a status, touched: what it does

    private BattlePanel.Actor toldOf;
    private String told;
    /** Those that can lose a fight, the worst first: shown before the others when there is no room for all. */
    private static final java.util.List<String> GRAVE = java.util.Arrays.asList("Doom", "Petrify", "Stop", "Sleep", "Confuse", "Berserk", "Itchy", "Curse",
            "Silence", "Poison", "Darkness", "Slow", "Pointless");
    static int grave(String status) { int k = GRAVE.indexOf(plain(status)); return k < 0 ? GRAVE.size() : k; }

    /** The status labels drawn next are this one's, and can be touched. */
    private void labels(BattlePanel.Actor a) {
        v.label = (t, x, y, w, h) -> { final String n = plain(t); spot(x, y, w, h, () -> { boolean shut = toldOf == a && n.equals(told); toldOf = shut ? null : a; told = n; if (shut) picked = -1; }); };
    }

    /** A status without its count or level. */
    private static String plain(String t) {
        return t.startsWith("Doom ") ? "Doom" : t.replaceFirst(" [+-]\\d+$", "");
    }

    /** In our own words. */
    private static String does(String n, boolean good) {
        switch (n) {
            case "Petrify": return "Turned to stone. Cannot act until cured.";
            case "Sleep": return "Asleep. Cannot act until it wears off, is cured, or a physical hit ends it.";
            case "Silence": return "Cannot cast spells.";
            case "Darkness": return "Physical attacks miss far more often.";
            case "Poison": return "Loses HP again and again until cured.";
            case "Confuse": return "Acts on their own, and may hit friends.";
            case "Berserk": return "Only attacks, without waiting for orders, but hits harder.";
            case "Curse": return "Cannot change dresspheres until cured.";
            case "Defend": return "Guarding: takes less damage from physical attacks.";
            case "Eject": return "Thrown out of this fight.";
            case "Max HP x2": return "The most HP possible is doubled.";
            case "Max MP x2": return "The most MP possible is doubled.";
            case "MP 0": return "Abilities cost no MP.";
            case "9999": return "Each hit deals 9,999 damage.";
            case "Critical": return "Physical attacks are critical hits.";
            case "Pointless": return "Earns no EXP or AP from this fight.";
            case "Itchy": return "Can only change dresspheres or escape. Changing dresspheres cures it.";
            case "Auto-Life": return "Gets up again by itself once, after being knocked out.";
            case "Shell": return "Takes less damage from magic.";
            case "Protect": return "Takes less damage from physical attacks.";
            case "Reflect": return "Most spells bounce back, healing ones as well.";
            case "Regen": return "Gets HP back little by little.";
            case "Haste": return "The ATB gauge fills faster.";
            case "Slow": return "The ATB gauge fills slower.";
            case "Stop": return "Frozen in time. Cannot act until it wears off.";
            case "Doom": return "Knocked out when the count reaches 0.";
            case "No Physical": return "Physical attacks do no damage.";
            case "No Magic": return "Magic does no damage.";
            case "Invincible": return "Takes no damage at all.";
            case "Strength": case "Magic": case "Defense": case "Magic Def.": case "Accuracy": case "Evasion": case "Luck":
                return n + (good ? " is raised for this fight. The number is how many levels." : " is lowered for this fight. The number is how many levels.");
            default: return "";
        }
    }

    /** At the foot, in place of the enemy's lines: the status touched. False when there is none. */
    private boolean told(Canvas c, float y, float w, float h) {
        if (toldOf == null) return false;
        String now = null;
        boolean good = false;
        if (v.party.contains(toldOf) || v.enemies.contains(toldOf))
            for (java.util.Map.Entry<String, float[]> e : toldOf.chips.entrySet()) if (plain(e.getKey()).equals(told)) { now = e.getKey(); good = e.getValue()[1] > 0; }
        if (now == null) { toldOf = null; return false; }   /* it is over */
        float u = v.u, ix = 3 * u;
        ribbon(c, y, w);
        v.fitText(c, toldOf.name, ix, y + 4.2f * u, 4f * u, 26 * u, PINK);
        v.fitText(c, now, 32 * u, y + 4.2f * u, 3.8f * u, 40 * u, good ? GAIN : GOLD);
        v.right(c, "Touch to close", w - ix, y + 4.1f * u, 3f * u, SOFT);
        dress().wrap(c, does(told, good), ix, y + 11 * u, 3.8f * u, w - 2 * ix, TEXT, 2);
        spot(0, y, w, h - y, () -> { toldOf = null; picked = -1; });
        return true;
    }

    /** HP or MP: the label, the number, the most it can be. */
    private void number(Canvas c, String what, int col, float now, int max, float x, float base, float w, int numCol) {
        float u = v.u;
        v.smallText(c, what, x, base, 3.2f * u, col);
        v.small.setTextSize(2.6f * u);
        String m = "/ " + max;
        float mw = v.width(v.small, m);
        v.smallText(c, m, x + w - mw, base, 2.6f * u, SOFT);
        v.right(c, Integer.toString(Math.round(now)), x + w - mw - 0.8f * u, base, 4.6f * u, numCol);
    }

    /** An ATB gauge, drawn on every frame with what the game has in it at that moment. */
    void atb(int i, float x, float y, float w, float h, boolean ours) { atb(i, x, y, w, h, ours, 0, 0); }
    /** The ATB gauge, with room for a word before it (label wide, in this size): what she is at is
     *  told by the word as well as by the colour. */
    private void atb(int i, float x, float y, float w, float h, boolean ours, float label, float size) {
        v.live((c, t) -> {
            float full = v.gauge(i);
            int doing = v.doing(i);
            float beat = 0.5f + 0.5f * (float) Math.sin(BattlePanel.still(t) % 1400 / 1400f * 2 * Math.PI);
            slanted(c, x + label, y, w - label, h, full, 0, doing == 2 ? CHARGE : !ours ? FOE : doing == 1 ? READY : doing == 3 ? DOING : FILLING, true);
            if (doing == 2 || doing == 1 && ours) {   /* a slow beat on its edge */
                cut(x + label, y, w - label, h);
                edge.setStyle(Paint.Style.STROKE);
                edge.setStrokeWidth(0.42f * v.u);
                edge.setColor((doing == 2 ? CHARGE_EDGE : GOLD) & 0xFFFFFF | (int) (90 + 165 * beat) << 24);
                c.drawPath(shape, edge);
            }
            if (label > 0) {
                v.clearText(true);
                v.smallText(c, doing == 2 ? "Charge" : doing == 1 && ours ? "Ready" : "ATB", x, y + h / 2 + 0.36f * size, size, doing == 2 ? CHARGE_EDGE : doing == 1 && ours ? GAIN : TEXT);
                v.clearText(false);
            }
        });
    }
    private static final int CHARGE = Color.rgb(86, 176, 244), CHARGE_EDGE = Color.rgb(196, 230, 255), DOING = Color.rgb(74, 122, 92);

    private void enemy(Canvas c, BattlePanel.Actor a, int i, float x, float y, float w, float h, boolean narrow) {
        float u = v.u, k = Math.min(1, h / (7.4f * u));
        int same = 0, at = 0;
        for (BattlePanel.Actor o : v.enemies) if (o.name.equals(a.name)) { if (o == a) at = same; same++; }
        String name = same > 1 ? a.name + " " + (char) ('A' + at) : a.name;
        spot(x, y, w, h, () -> { v.selected = i; picked = -1; toldOf = null; });
        boolean gone = a.goneAt != 0 || a.hp == 0, on = i == v.selected && picked < 0;
        across(c, x, y, w, h, on ? Color.argb(240, 122, 56, 186) : STRIP);
        across(c, x, y - 0.12f * u, w, 0.24f * u, RULE);
        across(c, x, y + h - 0.12f * u, w, 0.24f * u, RULE);
        if (on) {   /* the pointer */
            shape.rewind();
            shape.moveTo(x + 1.6f * u, y + h / 2 - 1.8f * u * k);
            shape.lineTo(x + 5.6f * u, y + h / 2);
            shape.lineTo(x + 1.6f * u, y + h / 2 + 1.8f * u * k);
            shape.lineTo(x + 2.8f * u, y + h / 2);
            shape.close();
            v.fill.setColor(Color.rgb(246, 226, 74));
            c.drawPath(shape, v.fill);
        }
        float ix = x + 7 * u, right = x + w - 2.4f * u;
        if (narrow) {   /* two to a line: the name and HP above, the gauges under them */
            float base = y + h * 0.5f, gy = y + h * 0.62f, half = (right - ix - u) / 2, gh = 1.7f * u * k;
            float nw = right - ix;
            if (v.revealAll) nw -= life(c, a, right, base, 3.4f * u * k) + u;
            v.fitText(c, name, ix, base, 3.5f * u * k, nw, gone ? FAINT : TEXT);
            float ts = 2.4f * u * Math.max(0.85f, k), al = 3.4f * ts, hl = 1.7f * ts, lb = gy + gh / 2 + 0.36f * ts;
            if (!gone) atb(3 + a.slot, ix, gy, half, gh, false, al, ts);
            if (v.revealAll) { v.smallText(c, "HP", ix + half + u, lb, ts, TEXT); hp(c, a, ix + half + u + hl, gy, half - hl, gh); }
        } else {
            float base = y + h / 2 + 1.4f * u, gh = 2.4f * u, gy = y + (h - gh) / 2;
            v.fitText(c, name, ix, base, 3.9f * u, 22.5f * u, gone ? FAINT : TEXT);
            if (!gone) atb(3 + a.slot, 30.5f * u, gy, 25.8f * u, gh, false, 8.8f * u, 2.6f * u);
            if (v.revealAll) {
                float lw = Math.max(26 * u, life(c, a, right, base, 4.3f * u));
                v.smallText(c, "HP", 58.4f * u, base - 0.4f * u, 2.6f * u, TEXT);
                hp(c, a, 62.8f * u, gy, right - lw - 1.5f * u - 62.8f * u, gh);
            }
        }
        final String who = a.key;
        final float px = narrow ? x + w * 0.6f : 66 * u, py = y + 2.4f * u;
        v.live((lc, t) -> v.pops(lc, who, px, py, t));
    }

    /** An enemy's HP in numbers, ending at x; its width. */
    private float life(Canvas c, BattlePanel.Actor a, float x, float base, float size) {
        String m = "/ " + a.mhp, s = Integer.toString(Math.round(a.shownHp));
        v.small.setTextSize(size * 0.62f);
        float mw = v.width(v.small, m);
        v.smallText(c, m, x - mw, base, size * 0.62f, SOFT);
        v.right(c, s, x - mw - 0.7f * v.u, base, size, v.hpColor(a));
        v.small.setTextSize(size);
        return mw + 0.7f * v.u + v.width(v.small, s);
    }

    private void hp(Canvas c, BattlePanel.Actor a, float x, float y, float w, float h) {
        slanted(c, x, y, w, h, a.mhp > 0 ? a.shownHp / a.mhp : 0, a.mhp > 0 ? a.trailHp / a.mhp : 0, FOE_HP, true);
    }

    /** The ribbon that heads what is told of the chosen one, as Spherechange has it. */
    void ribbon(Canvas c, float y, float w) { ribbon(c, y, w, 5.8f * v.u); }
    private void ribbon(Canvas c, float y, float w, float h) {
        float u = v.u;
        v.fill.setColor(RIBBON);
        c.drawRect(0, y, w, y + h, v.fill);
        v.fill.setColor(Color.argb(200, 0, 0, 0));
        c.drawRect(0, y - 0.2f * u, w, y, v.fill);
        c.drawRect(0, y + h, w, y + h + 0.2f * u, v.fill);
        across(c, -0.15f * w, y + h - 0.8f * u, w, 0.24f * u, RULE);
    }

    /** The chosen enemy: its weaknesses, what it holds and gives, its statuses. */
    private void about(Canvas c, BattlePanel.Actor a, float y, float w) {
        float u = v.u, ix = 3 * u, right = w - 3 * u;
        labels(a);
        if (!v.revealAll || data == null) {
            ribbon(c, y, w);
            v.fitText(c, a.name, ix, y + 4.2f * u, 4f * u, 23 * u, PINK);
            v.statuses(c, a, 28 * u, y + 0.9f * u, right - 28 * u, 4 * u);
            v.label = null;
            v.fitText(c, "HP, weaknesses and items: Enemy info \"Reveal all\" in Options.", ix, y + 10.4f * u, 3f * u, right - ix, SOFT);
            return;
        }
        ribbon(c, y, w, 7.8f * u);
        v.fitText(c, a.name, ix, y + 5 * u, 4f * u, 23 * u, PINK);
        String[] name = { "Fire", "Ice", "Thunder", "Water", "Holy" };
        boolean known = data.known(a.id);
        float ex = 27.5f * u, cy = y + 3.6f * u, cell = (right - ex) / 5;
        for (int e = 0; e < 5; e++, ex += cell) {   /* which element, and in words how it is taken */
            final int el = e;
            final String how = BattlePanel.PanelView.how(a, e);
            final float cx = ex + 2 * u;
            v.live((lc, t) -> v.element(lc, el, how, cx, cy, 1.8f * v.u, t));
            v.fitText(c, name[e], ex + 4.8f * u, y + 3 * u, 2.6f * u, cell - 5.2f * u, SOFT);
            String says = how == null ? known ? "Neutral" : "?" : how.equals("weak") ? "Weak" : how.equals("resist") ? "Resists" : how.equals("null") ? "Immune" : "Absorbs";
            v.fitText(c, says, ex + 4.8f * u, y + 6.2f * u, 3f * u, cell - 5.2f * u,
                    how == null ? SOFT : how.equals("weak") ? GOLD : how.equals("resist") ? Color.rgb(170, 200, 255) : how.equals("null") ? Color.WHITE : GAIN);
        }
        float ly = y + 11.8f * u, half = (right - ix) / 2;
        held(c, "Steal", data.loot(a.id, true), ix, ly, half - 2 * u);
        held(c, "Drop", data.loot(a.id, false), ix + half, ly, half);
        String gives = String.format(Locale.US, "%,d EXP     %,d gil     %d AP", data.exp(a.id), data.gil(a.id), data.ap(a.id));
        v.fitText(c, gives, ix, ly + 5 * u, 2.9f * u, half - 2 * u, SOFT);
        v.statuses(c, a, ix + half, ly + 1.9f * u, half, 4 * u);
        v.label = null;
    }

    /** One of the party, chosen: every status on her. */
    private void member(Canvas c, BattlePanel.Actor a, float y, float w, float h) {
        float u = v.u, ix = 3 * u, right = w - 3 * u, base = y + 4.2f * u;
        ribbon(c, y, w);
        v.fitText(c, a.name, ix, base, 4f * u, 26 * u, PINK);
        v.fitText(c, dress(a.job), 32 * u, base, 3.4f * u, 34 * u, TEXT);
        final int slot = a.slot;
        v.live((lc, t) -> {
            int g = (int) (v.gauge(slot) * 100), at = v.doing(slot);
            v.right(lc, at == 2 ? "Charging " + g + "%" : at == 3 ? "Acting" : g >= 100 ? "Ready" : "ATB " + g + "%", w - 3 * v.u, base, 3.4f * u, g >= 100 ? GAIN : SOFT);
        });
        if (a.chips.isEmpty()) { v.smallText(c, "No status effects", ix, y + 11 * u, 3.4f * u, SOFT); return; }
        float cx = ix, cy = y + 7.2f * u, ch = 4.6f * u;
        for (java.util.Map.Entry<String, float[]> s : v.ordered(a)) {
            boolean good = s.getValue()[1] > 0;
            v.small.setTextSize(3.2f * u);
            float tw = v.width(v.small, s.getKey()) + 2.4f * u;
            if (cx + tw > right) { cx = ix; cy += ch + 0.8f * u; }
            if (cy + ch > h) return;
            v.highlight(c, cx, cy, tw, ch, good ? Color.argb(210, 28, 92, 78) : Color.argb(200, 140, 36, 72));
            v.smallText(c, s.getKey(), cx + 1.2f * u, cy + 3.4f * u, 3.2f * u, TEXT);
            labels(a);
            v.label.at(s.getKey(), cx, cy, tw, ch);
            v.label = null;
            cx += tw + 0.9f * u;
        }
    }

    private void held(Canvas c, String what, int[] l, float x, float y, float w) {
        String a = named(l[0], l[1]), b = named(l[2], l[3]);
        String s = a == null && b == null ? "nothing" : a == null ? b : b == null || b.equals(a) ? a : a + ", " + b;
        v.smallText(c, what, x, y, 2.9f * v.u, HP);
        v.fitText(c, s, x + 8 * v.u, y, 3f * v.u, w - 8 * v.u, TEXT);
    }

    private String named(int id, int count) {
        String s = data.thing(id);
        return s == null || count == 0 ? null : count > 1 ? s + " \u00D7" + count : s;
    }

    // ---------------------------------------------------------------- out of a fight

    private void out(Canvas c, int w, int h, long now, float dt) {
        float u = v.u, pad = v.pad, iw = w - 2 * pad, bh = 9 * u, by = h - pad - bh, ph = by - 2 * pad;
        JSONArray p = field == null ? null : field.optJSONArray("p");
        boolean cheats = v.getContext().getSharedPreferences(StartActivity.PREFS, 0).getBoolean(StartActivity.PAGES_X[5], true);
        if (page == 4 && !cheats) page = 0;
        int shown = data == null ? 0 : page;
        if (shown == 3) {
            if (story == null) story = new X2Story(this, v);
            story.draw(c, w, by - 0.4f * u);
        } else if (shown == 4) cheats(c, iw, ph);
        else if (shown == 0 && data != null && person >= 0 && person < v.party.size() && p != null && person < p.length()) person(c, iw, ph, p.optJSONObject(person), v.party.get(person), dt);
        else if (shown == 1) dress.draw(c, iw, ph);
        else if (shown == 2) { if (grid.list) grids(c, iw, ph, p); else grid.draw(c, data, field, iw, ph); }
        else party(c, iw, ph, p, dt);
        v.window(c, pad, by, iw, bh, null);
        float base = by + bh / 2 + 1.3f * u;
        v.smallText(c, "GIL", 2 * pad, base, 2.6f * u, DIM);
        v.fitText(c, String.format(Locale.US, "%,d", v.gil), 2 * pad + 6 * u, base, 3.4f * u, 21 * u, TEXT);
        long mm = v.playSecs / 60 % 60;
        v.right(c, v.playSecs / 3600 + ":" + (mm < 10 ? "0" : "") + mm, w - 2 * pad, base, 3.4f * u, TEXT);
        int tabs = cheats ? 5 : 4;
        float tw = (cheats ? 13.5f : 16.4f) * u, tx = w / 2f + 6 * u - tabs * tw / 2;
        v.small.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < tabs; i++, tx += tw) {
            final int to = i;
            spot(tx, by - pad / 2, tw, h - by + pad / 2, () -> open(to));
            if (i == shown) v.highlight(c, tx + 0.4f * u, by + 1.4f * u, tw - 0.8f * u, bh - 2.8f * u, LIT);
            v.smallText(c, TABS[i], tx + tw / 2, by + bh / 2 + 1.1f * u, 3.2f * u, i == shown ? TEXT : SOFT);
        }
        v.small.setTextAlign(Paint.Align.LEFT);
    }

    /** The cheats FFX-2 has, each touched to its next choice: in the game at once, and kept for the next start. */
    private void cheats(Canvas c, float iw, float ph) {
        float u = v.u, pad = v.pad, ix = 2 * pad, right = pad + iw - pad, gap = 1.3f * u, top = pad + 8 * u, rh = (pad + ph - 6.5f * u - top + gap) / 4, half = (right - ix - gap) / 2;
        v.window(c, pad, pad, iw, ph, null);
        v.smallText(c, "Cheats", ix, pad + 5.4f * u, 4f * u, GOLD);
        v.right(c, "Touch to change", right, pad + 5.2f * u, 3f * u, DIM);
        int n = 0;
        for (Cheats k : Cheats.ALL) {
            if (!k.both()) continue;
            int have = BattlePanel.nativeCheat(k.id), i = 0;
            for (int j = 0; j < k.values.length; j++) if (k.values[j] == have) i = j;
            final int next = (i + 1) % k.values.length;
            float x = n == 0 || n % 2 == 1 ? ix : ix + half + gap, y = top + (n + 1) / 2 * rh, w = n == 0 ? right - ix : half, h = rh - gap;
            plate(c, x, y, w, h);
            if (i > 0) v.highlight(c, x, y, w, h, LIT);
            v.smallText(c, k.id == 5 ? "AP and EXP" : k.name, x + 2.4f * u, y + h / 2 + 1.5f * u, 4.2f * u, TEXT);
            v.right(c, k.choices[i], x + w - 2.4f * u, y + h / 2 + 1.5f * u, 4.2f * u, i > 0 ? GOLD : FAINT);
            spot(x, y, w, h, () -> {
                BattlePanel.nativeSetCheat(k.id, k.values[next]);
                k.set(v.getContext().getSharedPreferences(StartActivity.PREFS, 0), next);
            });
            n++;
        }
        v.smallText(c, "Difficulty, AP, EXP and gil count from the next battle.", ix, pad + ph - 2.2f * u, 3f * u, SOFT);
    }

    private void party(Canvas c, float iw, float ph, JSONArray p, float dt) {
        float u = v.u, pad = v.pad, gap = 1.4f * u, ch = (ph - 2 * gap) / 3, y = pad;
        for (int i = 0; p != null && i < p.length() && i < v.party.size(); i++, y += ch + gap) {
            JSONObject o = p.optJSONObject(i);
            BattlePanel.Actor a = v.party.get(i);
            v.step(a, dt);
            v.window(c, pad, y, iw, ch, null);
            final int me = i;
            spot(pad, y, iw, ch, () -> { person = me; sheet = 0; });
            int id = o.optInt("i"), job = o.optInt("job");
            float s = 31 * u, x = pad + 0.6f * u, tx = x + s + 1.8f * u, right = pad + iw - 2 * u, base = y + 5.2f * u, tw = right - tx;
            face(c, a, x, y - 1.8f * u, s, ch + 1.5f * u, a.hp == 0);
            v.fitText(c, a.name, tx, base, 4.6f * u, tw * 0.4f, TEXT);
            v.fitText(c, dress(job), tx + tw * 0.43f, base, 3.6f * u, tw * 0.33f, GOLD);
            if (data != null) {
                long[] lv = data.level(id, o.optLong("xp"));
                v.right(c, "Lv " + lv[0], right, base, 4.2f * u, TEXT);
                meter(c, "HP", HP, a.shownHp, a.trailHp, a.hp, a.mhp, tx, base + 5.4f * u, tw * 0.55f, v.hpColor(a));
                meter(c, "MP", MP, a.mp, 0, a.mp, a.mmp, tx + tw * 0.6f, base + 5.4f * u, tw * 0.4f, TEXT);
                float ly = base + 11.6f * u;
                int g = o.optInt("gr", -1);
                line(c, "Grid", g < 0 ? "none" : data.grid(g), tx, ly, tw * 0.55f);
                line(c, "Next", lv[0] >= 99 ? "Max level" : String.format(Locale.US, "%,d EXP", lv[1]), tx + tw * 0.6f, ly, tw * 0.4f);
                JSONArray ac = o.optJSONArray("ac");
                String one = ac == null ? null : data.thing(ac.optInt(0)), two = ac == null ? null : data.thing(ac.optInt(1));
                line(c, "Gear", one == null && two == null ? "no accessories" : one == null ? two : two == null ? one : one + ", " + two, tx, ly + 4.4f * u, tw);
            }
        }
    }

    private void line(Canvas c, String what, String value, float x, float y, float w) {
        v.smallText(c, what, x, y, 2.8f * v.u, DIM);
        v.fitText(c, value, x + 8 * v.u, y, 3.1f * v.u, w - 8.5f * v.u, TEXT);
    }

    private static final String[] STATS = { "Strength", "Defense", "Magic", "Magic Def.", "Agility", "Accuracy", "Evasion", "Luck" };

    /** One of the party: all her numbers, and the way to her dressphere's abilities. */
    private void person(Canvas c, float iw, float ph, JSONObject o, BattlePanel.Actor a, float dt) {
        float u = v.u, pad = v.pad, right = pad + iw - pad, tx = pad + 45 * u, tw = right - tx, y = pad + 6.4f * u;
        v.window(c, pad, pad, iw, ph, null);
        v.step(a, dt);
        final int id = o.optInt("i"), job = o.optInt("job");
        face(c, a, pad + u, pad + 7 * u, 42 * u, 39 * u, a.hp == 0);
        long[] lv = data.level(id, o.optLong("xp"));
        v.fitText(c, a.name, tx, y, 5.4f * u, tw * 0.6f, TEXT);
        v.right(c, "Lv " + lv[0], right, y, 4.8f * u, TEXT);
        v.fitText(c, dress(job), tx, y + 5.4f * u, 4f * u, tw, GOLD);
        meter(c, "HP", HP, a.shownHp, a.trailHp, a.hp, a.mhp, tx, y + 12 * u, tw, v.hpColor(a));
        meter(c, "MP", MP, a.mp, 0, a.mp, a.mmp, tx, y + 19 * u, tw, TEXT);
        line(c, "Next", lv[0] >= 99 ? "Max level" : String.format(Locale.US, "%,d EXP", lv[1]), tx, y + 26 * u, tw);
        v.bar(c, tx + 8 * u, y + 27.3f * u, tw - 8 * u, 0.9f * u, data.along(id, o.optLong("xp")), 0, ATB, 0);
        int g = o.optInt("gr", -1);
        line(c, "Grid", g < 0 ? "none" : data.grid(g), tx, y + 32.4f * u, tw);
        JSONArray ac = o.optJSONArray("ac"), st = o.optJSONArray("st"), ms = field.optJSONArray("ms");
        for (int k = 0; ac != null && k < 2; k++) {
            String s = data.thing(ac.optInt(k));
            line(c, k == 0 ? "Gear" : "", s == null ? "\u2014" : s, tx, y + (37 + 4.4f * k) * u, tw);
        }
        float col = (iw - 2 * pad) / 2, sy = pad + 54 * u;
        for (int k = 0; st != null && k < 8; k++) {
            float x = 2 * pad + k / 4 * col, by = sy + k % 4 * 5.6f * u;
            v.smallText(c, STATS[k], x, by, 3.4f * u, DIM);
            v.right(c, Integer.toString(st.optInt(k)), x + col - 3 * u, by, 4f * u, TEXT);
            v.bar(c, x, by + 1.1f * u, col - 3 * u, 0.7f * u, st.optInt(k) / 255f, 0, GAIN, 0);
        }
        button(c, "< Party", pad + 1.2f * u, pad + 1.2f * u, 17 * u, 6 * u, false, () -> person = -1);
        for (int i = 0; id < 3 && i < ROWS; i++) {
            if (job(i, id) != job) continue;
            final int row = i;
            int have = ms == null || ms.optJSONArray(id) == null ? 0 : ms.optJSONArray(id).optInt(i);
            button(c, dress(job) + " abilities   " + have + " / 16   >", 2 * pad, pad + ph - 9 * u, iw - 2 * pad, 7 * u, true, () -> openSphere(row, id));
        }
    }

    /** The garment grids owned, what each does, and who has it on. */
    private void grids(Canvas c, float iw, float ph, JSONArray p) {
        float u = v.u, pad = v.pad, ix = 2 * pad, right = pad + iw - pad;
        v.window(c, pad, pad, iw, ph, null);
        JSONArray gg = field.optJSONArray("gg");
        int[] have = new int[X2Data.GRIDS];
        int n = 0;
        for (int i = 0; gg != null && i < have.length; i++) if ((gg.optLong(i / 32) >> (i % 32) & 1) != 0) have[n++] = i;
        int per = 7, pages = Math.max(1, (n + per - 1) / per), at = Math.floorMod(sheet, pages);
        float top = pad + 5.2f * u, rh = (ph - 11.2f * u) / per;
        button(c, "< Worn", pad + 1.2f * u, pad + 0.8f * u, 16 * u, 5.4f * u, false, () -> grid.home());
        v.smallText(c, "Touch one to see it", ix + 18 * u, top, 3f * u, DIM);
        v.right(c, n + " of " + X2Data.GRIDS + " found", right, top, 3.2f * u, n == X2Data.GRIDS ? GOLD : TEXT);
        for (int k = at * per; k < n && k < (at + 1) * per; k++) {
            float y = top + 1.6f * u + (k - at * per) * rh, base = y + 4f * u;
            StringBuilder on = new StringBuilder();
            for (int i = 0; p != null && i < p.length(); i++)
                if (p.optJSONObject(i).optInt("gr", -1) == have[k]) on.append(on.length() > 0 ? ", " : "").append(p.optJSONObject(i).optString("n"));
            v.fitText(c, data.grid(have[k]), ix, base, 3.7f * u, 58 * u, on.length() > 0 ? GOLD : TEXT);
            if (on.length() > 0) v.right(c, on.toString(), right, base, 3f * u, GAIN);
            v.fitText(c, data.gridDoes(have[k]), ix, base + 3.7f * u, 2.8f * u, right - ix, SOFT);
            final int g = have[k];
            if (data.layout(g) != null) spot(ix, y, right - ix, rh, () -> grid.open(g));
        }
        foot(c, at, pages, ix, right, pad + ph - 1.8f * u);
    }

    private void foot(Canvas c, int at, int pages, float ix, float right, float y) {
        if (pages < 2) return;
        spot(right - 44 * v.u, y - 3 * v.u, 44 * v.u, 4.2f * v.u, () -> sheet++);
        v.small.setTextAlign(Paint.Align.RIGHT);
        v.smallText(c, "Page " + (at + 1) + " of " + pages + ", swipe or touch", right, y, 2.8f * v.u, SOFT);
        v.small.setTextAlign(Paint.Align.LEFT);
    }
}
