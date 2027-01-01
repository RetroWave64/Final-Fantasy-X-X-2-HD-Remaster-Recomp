package com.ffxthor.game;

import android.app.Presentation;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.graphics.RectF;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The battle panel on the Thor's bottom screen, in the manner of FFX's menus: thin silver-blue
 * outlines on dark, see-through windows over navy and indigo.
 *
 * Always in view: the party (HP, MP, Overdrive, statuses) and each enemy (HP, statuses). Under
 * the enemy list, what the selected enemy's species shares, once however many there are: its
 * elements, and with Reveal all its steal, drops and rewards. A tap on an enemy selects it.
 * Enemy HP and elements follow the game's rules unless the start screen's Enemy info is Reveal
 * all: seen with Sensor in the party, or once Scanned.
 *
 * Read from the running game's memory (ffx_hud.c) a few times a second. A Presentation owned by
 * the game's activity, never focusable, so the controller stays with the game. Out of battle:
 * pyreflies drifting in the dark.
 */
public final class BattlePanel extends Presentation {

    /** The bottom screen (a presentation display other than the one the game is on), or null. */
    public static Display findDisplay(Context ctx, Display gameDisplay) {
        DisplayManager dm = ctx.getSystemService(DisplayManager.class);
        Display fallback = null;
        for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (gameDisplay != null && d.getDisplayId() == gameDisplay.getDisplayId()) continue;
            if ((d.getFlags() & Display.FLAG_PRIVATE) != 0) continue;
            if (d.getState() == Display.STATE_ON) return d;
            if (fallback == null) fallback = d;
        }
        return fallback;
    }

    /** ffx_jni.c: the battle as one JSON line (ffx_hud.c), or null. */
    static native String nativeSnapshot();
    /** ffx_jni.c: a number that changes when the fight does, and FFX-2's ATB gauges in 1/10000: the
     *  girls by slot (3), then the enemies (8); -1 for nobody. Cheap: read on every frame drawn. */
    static native int nativePulse(int[] gauges);
    /** ffx_jni.c: an item's name (command 0x2000 | index), or null. */
    static native String nativeItemName(int id);
    /** FFX's mini-map: what moves on it, and the area's name; and its paths, 6 numbers a triangle (ffx_map.c). */
    static native String nativeMap(float[] live, byte[] fog);
    static native float[] nativeMapMesh();
    /** The area's treasures, 10 numbers each: x, z, 1 chest or 2 person, 1 there, got, of, and up to 4 of their numbers. */
    static native int nativeMapChests(float[] out);
    /** FFX-2: whose abilities the snapshots tell of ("ap"); -1 for nobody's. */
    static native void nativeX2Look(int who, int job);
    /** The ability this girl's AP goes into in that dressphere; 1 when the game took it. */
    static native int nativeX2Learn(int who, int job, int id);
    /** FFX-2's garment grids: the dressphere on each point, 16 to a grid, then where each of the three
     *  girls stands in each grid (1024 + 192 bytes); 1 when read. */
    static native int nativeX2Grids(byte[] out);
    /** FFX-2 (ffx_change.c): change her dressphere through the game's own menu, from one place on her grid
     *  to the next, the way X2Data.Grid.press gives (kind 0), to her special one (1) or back from it (2); 1 when it begins. */
    static native int nativeX2Change(int who, int grid, int from, int to, int job, int dir, int kind);
    /** -1 when that is off; else 1..8 at work, 9 done, 10 stopped | why << 4 | why she cannot, 4 bits a girl, << 8. */
    static native int nativeX2Changing();
    /** A cheat as the game has it, and a new choice for it (ffx_jni.c; Cheats). */
    static native int nativeCheat(int k);
    static native void nativeSetCheat(int k, int v);
    /** FFX-2's story: got[i] is 1 when that point is earned; chapter | all << 4 | left << 16, 0 with no game loaded. */
    static native int nativeStory(int[] ids, byte[] got);

    private PanelView v;

    /** Keys stay with the top screen: a window here takes no focus, but for a moment as it opens. A swipe or waking
     *  the device shows its Back and Home buttons on this screen, and under our window they would stay for good,
     *  over the page buttons; a change of focus sends them away. */
    static void unfocused(android.view.Window w) {
        w.getDecorView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View d) {
                android.view.WindowInsetsController c = w.getInsetsController();
                if (c != null) {
                    c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    c.hide(android.view.WindowInsets.Type.systemBars());
                }
                d.postDelayed(() -> { if (d.isAttachedToWindow()) w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE); }, 400);
            }
            @Override public void onViewDetachedFromWindow(View d) { }
        });
    }

    /** An achievement just earned: shown over the panel for a few seconds, one after the other. */
    void earned(String title, String what) { if (v != null) v.earned.add(new String[] { title, what }); }

    public BattlePanel(Context outer, Display display) { super(outer, display); }

    BottomLight light;   /* the screen's brightness */

    /** Reduced animations: what moves only for show stands still. Bars, numbers and gauges that tell
     *  something move as ever. */
    static boolean calm;
    static boolean ease;   /* the game has no time to spare (GameActivity.behind): fewer redraws */
    static long still(long now) { return calm ? 0 : now; }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        unfocused(getWindow());
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
        calm = StartActivity.calm(getContext());
        light = new BottomLight(getWindow(), getContext(), SystemClock.uptimeMillis());
        v = new PanelView(getContext());
        v.light = light;
        v.setBackgroundColor(Color.BLACK);
        /* The device's own Back and Home buttons, when it shows them on this screen: everything moves up, clear of them.
         * They would cover the page buttons and take their touches, and this window can't send them away: it has no focus. */
        android.widget.FrameLayout room = new android.widget.FrameLayout(getContext());
        room.addView(v, new android.widget.FrameLayout.LayoutParams(-1, -1));
        getWindow().setDecorFitsSystemWindows(false);
        room.setOnApplyWindowInsetsListener((r, in) -> {
            android.graphics.Insets i = in.getInsets(android.view.WindowInsets.Type.navigationBars());
            r.setPadding(i.left, 0, i.right, i.bottom);
            return in;
        });
        setContentView(room);
    }

    // ------------------------------------------------------------------------------------------

    static final class Actor {
        String name;
        int slot = -1, hp, mhp, mp, mmp, od, odm, s, x, doom;   /* slot: the game's party / enemy slot */
        int ctb, cb;   /* the turn counter (its turn at 0) and its step after an ordinary action */
        String t = "";
        final int[] el = new int[4];
        int gil, ap, apo;
        final int[] st = new int[4], dr = new int[4];
        final int[] rs = new int[25], br = new int[2];   /* FFX: what it resists; a bribe's item and about how many */
        int rx, paid;                                    /* resistances as bits (14: Doom); gil offered so far */
        boolean noBribe;
        int job, id, who, portrait;                          /* FFX-2: the dressphere worn, a monster's id */
        int plate = -1, at, passed;            /* FFX-2: her garment grid, the point she is on, a bit per point passed */
        final int[] levels = new int[18];     /* FFX-2: x2_fighters' "v" */
        float shownHp = -1, trailHp = -1, shownOd = -1;
        long hitAt;
        String key;
        /** When it left the battle (a defeated enemy stays a moment, its last hit shown); 0 while in it. */
        long goneAt;
        /** Statuses as drawn: name -> { alpha 0..1, good 0/1, wanted 0/1 }, fading in and out. */
        final LinkedHashMap<String, float[]> chips = new LinkedHashMap<>();
    }

    static final class Pop {   /* a damage or healing number rising off a row */
        String who, text; int color; long born;
    }

    // ---------------------------------------------------------------- look
    static final int TEXT = Color.rgb(238, 242, 252), DIM = Color.rgb(164, 174, 204),
            SILVER = Color.argb(200, 176, 192, 228), LABEL_HP = Color.rgb(132, 224, 160),
            LABEL_MP = Color.rgb(170, 176, 255), LOW = Color.rgb(255, 224, 96), KO = Color.rgb(255, 96, 96),
            GOLD = Color.rgb(246, 200, 80);

    private static final String[] S1 = { "KO", "Zombie", "Petrify", "Poison", "Power Break", "Magic Break",
            "Armor Break", "Mental Break", "Confuse", "Berserk", "Provoke", "Threaten" };
    private static final String[] ST = { "Sleep", "Silence", "Darkness", "Shell", "Protect", "Reflect",
            "NulTide", "NulBlaze", "NulShock", "NulFrost", "Regen", "Haste", "Slow" };
    private static final boolean[] ST_GOOD = { false, false, false, true, true, true, true, true, true, true, true, true, false };
    private static final String[] S2 = { "Scan", "Distill Power", "Distill Mana", "Distill Speed", null, "Distill Ability",
            "Shield", "Boost", "Eject", "Auto-Life", "Curse", "Defend", "Guard", "Sentinel", "Doom" };
    private static final boolean[] S2_GOOD = { true, true, true, true, true, true, true, true, false, true, false, true, true, true, false };

    private static final int FIRE = 0, ICE = 1, THUNDER = 2, WATER = 3, HOLY = 4;
    private static final int[] ELEMENT_COLOR = { Color.rgb(255, 120, 72), Color.rgb(150, 222, 255),
            Color.rgb(255, 222, 96), Color.rgb(96, 150, 255), Color.rgb(255, 244, 214) };
    private static final String[] ELEMENT_NAME = { "Fire", "Ice", "Thunder", "Water", "Holy" };

    static final class PanelView extends View {
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
                text = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path path = new Path();
        /* gradients made once and placed by a matrix: a new shader a frame for the backdrop, every
           pyrefly and every window was garbage the panel's thread made 20-30 times a second */
        private final Matrix place = new Matrix();
        private LinearGradient sky;
        private RadialGradient skyGlow;
        private int skyW, skyH;
        private final RadialGradient flyGlow = new RadialGradient(0, 0, 1, Color.argb(255, 120, 190, 255), Color.argb(0, 120, 190, 255), Shader.TileMode.CLAMP);
        private final LinearGradient windowFill = new LinearGradient(0, 0, 0, 1, Color.argb(200, 18, 26, 66), Color.argb(200, 24, 18, 64), Shader.TileMode.CLAMP);
        private final LinearGradient gleam = new LinearGradient(-1, 0, 1, 0,
                new int[] { Color.argb(0, 255, 255, 255), Color.argb(190, 255, 250, 220), Color.argb(0, 255, 255, 255) }, null, Shader.TileMode.CLAMP);
        /* The windows are recorded into a RenderNode kept as a GPU layer, and recorded again only
           when the game's data changes (a new snapshot, a tap), while something in them eases or
           fades, and once a second: between, a frame draws them as one texture. Replaying every
           window's text and shapes 30 times a second was most of the panel's cost (Android's
           render thread, 1.8 ms a frame, 9% of the app's CPU in a battle). What moves all the
           time (overdrive pulses, the enemy pointer, a weakness glowing, damage numbers) is kept
           as small live draws, taken down with their places while recording and drawn over the
           layer each frame, in the order they were drawn before. */
        interface Live { void draw(Canvas c, long now); }
        private final List<Live> lives = new ArrayList<>();
        private final RenderNode windows = new RenderNode("panel windows");
        boolean dirty = true;
        private boolean animating;
        private String lastSnap;
        private long recordedAt;
        private int nodeW, nodeH;
        void live(Live l) { lives.add(l); }
        private final HashMap<String, Actor> known = new HashMap<>();
        final List<Actor> party = new ArrayList<>(), enemies = new ArrayList<>();
        private final List<Pop> pops = new ArrayList<>();
        private final HashMap<Integer, String> itemNames = new HashMap<>();
        boolean battle;
        private boolean sensor;
        final boolean revealAll;
        /** FFX's battle page: the enemies alone, the tapped one's weakness largest. */
        private final boolean spotlight;
        int selected;
        /** FFX: the tapped enemy, so it stays the chosen one when others leave; null for the first. */
        private String selectedKey;
        /** FFX: the enemy the game's target cursor is on shows here by itself; -1 none. */
        private final boolean followAim, showChests;
        /** FFX: the pages outside battle the player wants; the party's is always one. */
        private final boolean[] pageOn = new boolean[6];
        private int aim = -1;
        /** FFX-2 is the game being played: its own screens. */
        private X2Screens two;
        private long selectedAt, lastPoll, battleSince, lastFrame;
        final RectF[] rows = new RectF[8];
        private final Random rnd = new Random(7);
        private final float[][] flies = new float[36][5];   /* x, y, speed, phase, size */
        float u, pad, gap;                          /* 1% of the short side; padding; gap */

        /** Made-up play for the Options menu's picture of this panel; null for the real game. */
        private final LayoutDemo.Play demo;
        void demoPage(int p) { if (page != p) { page = p; dirty = true; } }
        void demoAtOnce() { poll(SystemClock.uptimeMillis()); battleSince = 0; }

        PanelView(Context c) { this(c, null); }

        PanelView(Context c, LayoutDemo.Play demo) {
            super(c);
            this.demo = demo;
            for (int i = 1; demo != null && i < LayoutDemo.Play.ITEMS.length; i++) itemNames.put(i, LayoutDemo.Play.ITEMS[i]);
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            text.setLetterSpacing(0.02f);
            small.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            small.setLetterSpacing(0.04f);
            line.setStyle(Paint.Style.STROKE);
            for (float[] f : flies) seedFly(f, true);
            windows.setUseCompositingLayer(true, null);
            for (int i = 0; i < rows.length; i++) rows[i] = new RectF();
            android.content.SharedPreferences prefs = c.getSharedPreferences(StartActivity.PREFS, Context.MODE_PRIVATE);
            revealAll = demo != null || prefs.getBoolean(StartActivity.REVEAL_ENEMIES, true);
            spotlight = demo != null ? demo.spot : prefs.getInt(StartActivity.BATTLE_LAYOUT, 0) == 1;
            followAim = prefs.getBoolean(StartActivity.FOLLOW_AIM, true);
            showChests = demo == null && prefs.getBoolean(StartActivity.CHESTS, true);
            for (int i = 0; i < 6; i++) pageOn[i] = i == 0 || prefs.getBoolean(StartActivity.PAGES_X[i], true);
            page = Math.max(0, Math.min(4, prefs.getInt(StartActivity.FIRST_PAGE, 4)));
            if (!pageOn[page]) page = 0;
        }

        private void seedFly(float[] f, boolean anywhere) {
            f[0] = rnd.nextFloat();
            f[1] = anywhere ? rnd.nextFloat() : 1.05f;
            f[2] = 0.01f + rnd.nextFloat() * 0.025f;
            f[3] = rnd.nextFloat() * 6.28f;
            f[4] = 0.4f + rnd.nextFloat();
        }

        // ------------------------------------------------------------------ data

        /** Outside a battle: the reserve (the party list holds the 3 in front), gil, play time. */
        private final List<Actor> reserve = new ArrayList<>();
        long gil, playSecs;
        private long tickSecs = -1, tickAt;
        private boolean field;

        /** The Sphere Grid, while it is on the top screen: whose it is, the node under the
         *  cursor and who has activated it, that character's stats, the spheres in the bag. */
        private boolean grid;
        private int gWho, gNode, gContent, gAct, gHere, gSlv, gHp, gMp;
        private String gName = "";
        private final int[] gStats = new int[8];
        private final List<String> spNames = new ArrayList<>();
        private final List<Integer> spCounts = new ArrayList<>();
        private long gNodeAt;
        /* the Items screen: the item under the cursor, and what it restores */
        private boolean items, preview, fxFullHp, fxFullMp, fxRevive;
        private int itId = -2, itCount, itIcon, fxHp, fxMp;
        private String itName = "", itDesc = "";
        private long itAt;
        private GridData gridData;
        private MenuData menuData;
        /** The menu screen the top screen shows, or null: its data as the game gave it. */
        private JSONObject equip, custom, drive, aeon, extra;
        private final int[] bag = new int[0x100];           /* how many of each item, by id */
        private int page, area = -1;                        /* the field's page: 0 party, 1 arena, 2 celestial, 3 primers, 4 map, 5 cheats */
        private final RectF[] tabs = { new RectF(), new RectF(), new RectF(), new RectF(), new RectF(), new RectF() }, tiles = new RectF[MonsterArena.AREAS.length];
        { for (int i = 0; i < tiles.length; i++) tiles[i] = new RectF(); }

        final int[] gauges = new int[11];
        int turn = -1;   /* FFX-2: the slot of the one whose commands are up */
        private int pulse;
        private boolean changed;

        /** How full a fighter's ATB gauge is at this moment, 0..1. */
        float gauge(int i) { return i >= 0 && i < 11 && gauges[i] >= 0 ? gauges[i] % 100000 / 10000f : 0; }
        /** What a fighter is at (FFX-2): 0 waiting, 1 choosing, 2 charging a command, 3 doing it. */
        int doing(int i) { return i >= 0 && i < 11 && gauges[i] >= 0 ? gauges[i] / 100000 : 0; }

        private void poll(long now) {
            if (battle && demo == null) {
                /* a hit, a heal, a turn: read the fight on the next frame, not when 120 ms are over
                 * (the next, not this one: the game may still be writing the rest of it) */
                boolean read = changed;
                try {
                    int p = nativePulse(gauges);
                    changed = p != pulse;
                    pulse = p;
                } catch (UnsatisfiedLinkError e) { changed = false; }
                if (read) lastPoll = 0;
            }
            if (now - lastPoll < 120) return;
            lastPoll = now;
            String s;
            try { s = demo != null ? demo.snap(now) : nativeSnapshot(); } catch (UnsatisfiedLinkError e) { return; }
            if (s == null) return;
            if (!s.equals(lastSnap)) { lastSnap = s; dirty = true; }
            try {
                JSONObject o = new JSONObject(s);
                boolean b = o.optInt("b") == 1;
                if (two == null && o.optString("g").equals("ffx2")) two = new X2Screens(this);
                if (b && !battle) { battleSince = now; known.clear(); pops.clear(); lastEnemies.clear(); selected = 0; selectedKey = null; aim = -1; places.clear(); }
                battle = b;
                sensor = o.optInt("sen") == 1;
                turn = o.optInt("u", -1);
                party.clear();
                enemies.clear();
                reserve.clear();
                JSONObject f = o.optJSONObject("f");
                /* shown only while a game is being played: the title screen keeps the last save's party
                 * in memory, but its play clock stands still; it ticks once a game is loaded or begun */
                if (f != null) {
                    long t = f.optLong("t");
                    if (t != tickSecs) {
                        if (tickSecs >= 0 && t > tickSecs && t - tickSecs <= 3) tickAt = now;
                        tickSecs = t;
                    }
                }
                if (b) tickAt = now;
                if (two != null && f != null) two.field(f);
                if (stay == null) stay = getContext().getSharedPreferences(StartActivity.PREFS, 0).getBoolean(StartActivity.STAY_X, false);
                boolean own = b || stay;   /* the panel keeps its page: no menu screen is shown */
                JSONObject it = own ? null : o.optJSONObject("it");
                items = it != null;
                if (items) {
                    int id = it.optInt("id", -1);
                    if (id != itId) itAt = now;
                    itId = id; itName = it.optString("n"); itCount = it.optInt("c"); itDesc = it.optString("d");
                    itIcon = it.optInt("ic", -1);
                    effect(itDesc);
                }
                JSONObject sg = own ? null : o.optJSONObject("sg");
                grid = sg != null;
                if (grid) {
                    int node = sg.optInt("node");
                    if (node != gNode || sg.optInt("c") != gWho) gNodeAt = now;
                    gWho = sg.optInt("c"); gNode = node; gContent = sg.optInt("ct"); gAct = sg.optInt("act");
                    gHere = sg.optInt("here"); gSlv = sg.optInt("slv"); gHp = sg.optInt("mhp"); gMp = sg.optInt("mmp");
                    gName = sg.optString("cn");
                    ints(sg.optJSONArray("st"), gStats);
                    spNames.clear(); spCounts.clear();
                    JSONArray sp = sg.optJSONArray("sp");
                    for (int i = 0; sp != null && i < sp.length(); i++) {
                        spNames.add(sp.getJSONObject(i).optString("n"));
                        spCounts.add(sp.getJSONObject(i).optInt("c"));
                    }
                }
                equip = own ? null : o.optJSONObject("eq");
                custom = own ? null : o.optJSONObject("cu");
                drive = own ? null : o.optJSONObject("od");
                aeon = own ? null : o.optJSONObject("ae");
                extra = b ? null : o.optJSONObject("x");
                JSONObject has = custom != null ? custom : aeon;
                if (has != null) {
                    java.util.Arrays.fill(bag, 0);
                    JSONArray g = has.optJSONArray("bag");
                    for (int i = 0; g != null && i + 1 < g.length(); i += 2)
                        if (g.optInt(i) < bag.length) bag[g.optInt(i)] = g.optInt(i + 1);
                }
                /* once the play clock has run there is a game to show; it stands still while paused and in scenes */
                field = !b && f != null && tickAt > 0 && f.optJSONArray("p") != null && f.optJSONArray("p").length() > 0;
                if (field) {
                    gil = f.optLong("gil"); playSecs = f.optLong("t");
                    List<Actor> all = new ArrayList<>();
                    read(f.optJSONArray("p"), all, false, now);
                    JSONArray pa = f.optJSONArray("p");
                    for (int i = 0; i < all.size(); i++) (pa.getJSONObject(i).optInt("k") < 3 ? party : reserve).add(all.get(i));
                }
                if (!b) return;
                read(o.optJSONArray("p"), party, false, now);
                read(o.optJSONArray("e"), enemies, true, now);
                departed(now);
                if (two == null && followAim) aimAt(o.optInt("am", -1), o.optInt("amk"), now);
                if (two == null && selectedKey != null) {
                    selected = enemies.size();
                    for (int i = 0; i < enemies.size(); i++) if (enemies.get(i).key.equals(selectedKey)) selected = i;
                    if (selected == enemies.size()) selectedKey = null;
                }
                if (selected >= enemies.size()) selected = 0;
                JSONArray q = o.optJSONArray("q");
                qn = 0;
                for (int i = 0; q != null && i < q.length() && i < qWho.length; i++) {
                    JSONArray e = q.optJSONArray(i);
                    if (e == null) break;
                    qWho[qn] = e.optInt(0); qTicks[qn] = e.optInt(1); qn++;
                }
                qPreview = o.optInt("qp") == 1;
            } catch (Exception e) { /* half a frame of the game's: next time */ }
        }

        /** The game's target cursor moved: its enemy becomes the chosen one. A tap stays until the
         *  cursor moves again; a move that marks several leaves one of those as it is. */
        private void aimAt(int at, int marked, long now) {
            if (at == aim) return;
            aim = at;
            if (at < 0) return;
            Actor on = selected < enemies.size() ? enemies.get(selected) : null;
            if (on != null && on.goneAt == 0 && Integer.bitCount(marked) > 1 && (marked >> on.slot & 1) != 0) return;
            for (Actor a : enemies)
                if (a.slot == at && a.goneAt == 0) {
                    selectedKey = a.key;
                    if (a != on) selectedAt = now;
                }
        }

        private void read(JSONArray a, List<Actor> out, boolean enemy, long now) throws Exception {
            if (a == null) return;
            HashMap<String, Integer> seen = new HashMap<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject j = a.getJSONObject(i);
                String name = j.optString("n");
                int k = seen.containsKey(name) ? seen.get(name) + 1 : 0;
                seen.put(name, k);
                /* matched by the game's slot (and name: a new monster in a freed slot starts afresh),
                 * so one enemy's HP is never compared with another's when the list shifts */
                int slot = j.optInt("i", -1);
                String key = (enemy ? "e:" : "p:") + (slot >= 0 ? slot + ":" + name : name + "#" + k);
                Actor x = known.get(key);
                if (x == null) { x = new Actor(); known.put(key, x); }
                x.key = key;
                x.goneAt = 0;
                int oldHp = x.hp;
                boolean fresh = x.shownHp < 0;
                x.name = name;
                x.slot = j.optInt("i", -1);
                x.hp = j.optInt("hp"); x.mhp = j.optInt("mhp"); x.mp = j.optInt("mp"); x.mmp = j.optInt("mmp");
                x.od = j.optInt("od"); x.odm = j.optInt("odm"); x.s = j.optInt("s"); x.x = j.optInt("x");
                x.doom = j.optInt("doom"); x.t = j.optString("t");
                x.ctb = j.optInt("ctb"); x.cb = j.optInt("cb");
                ints(j.optJSONArray("el"), x.el);
                x.job = j.optInt("job"); x.id = j.optInt("id"); x.who = j.optInt("w"); x.portrait = j.optInt("fc");
                x.plate = j.optInt("gr", -1); x.at = j.optInt("at"); x.passed = (int) j.optLong("vs");
                ints(j.optJSONArray("v"), x.levels);
                if (two != null && enemy) two.elements(x);
                if (enemy) {
                    x.gil = j.optInt("gil"); x.ap = j.optInt("ap"); x.apo = j.optInt("apo");
                    ints(j.optJSONArray("st"), x.st); ints(j.optJSONArray("dr"), x.dr);
                    ints(j.optJSONArray("rs"), x.rs); ints(j.optJSONArray("br"), x.br);
                    x.rx = j.optInt("rx"); x.paid = j.optInt("paid"); x.noBribe = j.optInt("nb") != 0;
                }
                wantStatuses(x);
                /* an enemy read on the battle's first frame, before the game has filled it in, has no
                 * HP yet: its HP arriving is no healing */
                if (enemy && oldHp == 0 && x.hp > 0 && x.hitAt == 0) fresh = true;
                if (fresh) { x.shownHp = x.hp; x.trailHp = x.hp; x.shownOd = x.od; }
                else if (x.hp != oldHp) {
                    if (x.hp < oldHp) x.trailHp = Math.max(x.trailHp, oldHp);
                    x.hitAt = now;
                    Pop p = new Pop();
                    p.who = key;
                    int shown = Math.abs(oldHp - x.hp);
                    /* a killing blow takes only the HP left: the game's own number is the whole hit */
                    int dm = j.optInt("dm");
                    if (x.hp == 0 && x.hp < oldHp && dm > shown && dm <= 99999) shown = dm;
                    p.text = Integer.toString(shown);
                    p.color = x.hp > oldHp ? Color.rgb(150, 255, 170) : Color.WHITE;
                    p.born = now;
                    pops.add(p);
                }
                out.add(x);
            }
        }

        private final List<Actor> lastEnemies = new ArrayList<>();

        /** The game takes a defeated enemy out of the battle the frame its HP reaches 0, so the
         *  killing blow would never be seen: it stays in the list for a moment, its HP draining
         *  and the damage rising off it, then fades. Enemies are kept in slot order. */
        private void departed(long now) {
            for (Actor a : lastEnemies) {
                if (enemies.contains(a)) continue;
                if (a.goneAt == 0) {
                    a.goneAt = now;
                    if (a.hp > 0) {
                        Pop p = new Pop();
                        p.who = a.key;
                        p.text = Integer.toString(a.hp);
                        p.color = Color.WHITE;
                        p.born = now;
                        pops.add(p);
                        a.trailHp = Math.max(a.trailHp, a.hp);
                        a.hitAt = now;
                        a.hp = 0;
                        wantStatuses(a);
                    }
                }
                if (now - a.goneAt < GONE_MS) enemies.add(a);
            }
            java.util.Collections.sort(enemies, (p, q) -> Integer.compare(p.slot, q.slot));
            lastEnemies.clear();
            lastEnemies.addAll(enemies);
        }

        private static final long GONE_MS = 1600;

        private static void ints(JSONArray a, int[] out) {
            if (a == null) return;
            for (int i = 0; i < out.length && i < a.length(); i++) out[i] = a.optInt(i);
        }

        /** Marks which statuses the actor has now; the ones it lost fade out as they are drawn. */
        private void wantStatuses(Actor a) {
            for (float[] v : a.chips.values()) v[2] = 0;
            if (two != null) { X2Screens.statuses(a); return; }
            for (int b = 1; b < S1.length; b++) if ((a.s & (1 << b)) != 0) want(a, S1[b], false);
            for (int k = 0; k < ST.length && k < a.t.length(); k++) {
                int turns = a.t.charAt(k) - '0';
                if (turns > 0) want(a, turns < 9 ? ST[k] + " " + turns : ST[k], ST_GOOD[k]);
            }
            for (int b = 0; b < S2.length; b++)
                if (S2[b] != null && (a.x & (1 << b)) != 0) want(a, b == 14 && a.doom > 0 ? "Doom " + a.doom : S2[b], S2_GOOD[b]);
        }

        static void want(Actor a, String name, boolean good) {
            float[] v = a.chips.get(name);
            if (v == null) { v = new float[] { 0, good ? 1 : 0, 1 }; a.chips.put(name, v); }
            v[2] = 1;
        }

        private String item(int id) {
            if (id == 0) return null;
            String n = itemNames.get(id);
            if (n == null) {
                try { n = nativeItemName(id); } catch (UnsatisfiedLinkError e) { n = null; }
                if (n == null || n.isEmpty()) return null;
                itemNames.put(id, n);
            }
            return n;
        }

        private boolean hpSeen(Actor a) { return revealAll || sensor || (a.x & 1) != 0; }

        private boolean speciesSeen(String name) {
            if (revealAll || sensor) return true;
            for (Actor e : enemies) if (e.name.equals(name) && (e.x & 1) != 0) return true;
            return false;
        }

        // ------------------------------------------------------------------ touch

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) woke = light != null && light.use(SystemClock.uptimeMillis());
            if (woke) return true;   /* the touch that lights a dimmed screen does nothing else */
            if (two != null) { if (two.touch(e)) dirty = true; return true; }
            if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
            dirty = true;
            if (!battle) {
                if (!onField()) {
                    if (custom != null || aeon != null) listPage++;
                    return true;
                }
                float x = e.getX(), y = e.getY();
                for (int i = 0; i < tabs.length; i++)
                    if (tabs[i].contains(x, y)) { page = i; area = -1; return true; }
                if (page == 3)
                    for (int i = 0; i < 26; i++) if (books[i].contains(x, y)) { book = book == i ? -1 : i; return true; }
                if (page == 5) {
                    for (int i = 0; i < cheatBox.length; i++) if (cheatBox[i].contains(x, y)) { cheat(i); return true; }
                    return true;
                }
                if (page == 4 && glass.contains(x, y)) { mapTouch(x, y); return true; }
                if (page != 1) return true;
                if (area >= 0) { area = -1; return true; }
                for (int i = 0; i < tiles.length; i++) if (tiles[i].contains(x, y)) area = i;
                return true;
            }
            for (int i = 0; i < 2; i++)
                if (cardTabs[i].contains(e.getX(), e.getY())) { statusPage = i == 1; return true; }
            for (int i = 0; i < enemies.size() && i < rows.length; i++)
                if (rows[i].contains(e.getX(), e.getY())) {
                    selectedKey = enemies.get(i).key;
                    if (selected != i) { selected = i; selectedAt = SystemClock.uptimeMillis(); }
                    break;
                }
            return true;
        }

        // ------------------------------------------------------------------ frame

        @Override
        protected void onDraw(Canvas c) {
            long now = SystemClock.uptimeMillis();
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
            lastFrame = now;
            if (font == null) font = GameFont.get(getContext());
            if (art == null) art = GameArt.get(getContext());
            poll(now);
            if (light != null) light.tick(now, battle || !earned.isEmpty());
            int w = getWidth(), h = getHeight();
            u = Math.min(w, h) / 100f;
            pad = 2.2f * u;
            gap = 1f * u;
            backdrop(c, w, h, now, dt, battle ? 0.3f : 1f);
            if (gridData == null) gridData = GridData.get(getContext());
            if (menuData == null) menuData = MenuData.get(getContext());
            if (c.isHardwareAccelerated()) {
                if (dirty || animating || w != nodeW || h != nodeH || now - recordedAt > 1000) {
                    dirty = animating = false;
                    recordedAt = now;
                    nodeW = w;
                    nodeH = h;
                    lives.clear();
                    windows.setPosition(0, 0, w, h);
                    RecordingCanvas rc = windows.beginRecording(w, h);
                    try { content(rc, w, h, now, dt); } finally { windows.endRecording(); }
                }
                c.drawRenderNode(windows);
            } else {
                lives.clear();
                content(c, w, h, now, dt);
            }
            long fadeIn = now - battleSince;   /* the live draws fade in with the battle's windows */
            int liveSave = battle && fadeIn < 300 ? c.saveLayerAlpha(0, 0, w, h, (int) (255 * Math.max(0f, fadeIn / 300f))) : -1;
            for (Live l : lives) l.draw(c, now);
            if (liveSave >= 0) c.restoreToCount(liveSave);
            if (!earned.isEmpty()) earnedBanner(c, w, h, now);
            /* 30 redraws a second in battle, 20 outside: enough for its animations, and the panel no
               longer redraws at the display's 60-120 Hz beside the game (CPU, GPU, heat) */
            long frame = ease ? 125 : battle || page == 4 && two == null && !grid && !items ? 33 : 50, spent = SystemClock.uptimeMillis() - now;
            postInvalidateDelayed(Math.max(1, frame - spent));
        }

        BottomLight light;
        private Boolean stay;   /* FFX's panel does not follow the game's menus */
        private boolean woke;
        final java.util.ArrayDeque<String[]> earned = new java.util.ArrayDeque<>();
        private long earnedAt;
        final boolean brief = Achievements.messages(getContext()) == 1;
        private final Path cup = new Path();

        /** The first waiting achievement, sliding in; a shorter stay while others wait. */
        private void earnedBanner(Canvas c, int w, int h0, long now) {
            if (earnedAt == 0) earnedAt = now;
            long t = now - earnedAt, stay = brief || earned.size() > 1 ? 3000 : 6000;
            if (t > stay) { earned.poll(); earnedAt = 0; return; }
            float in = Math.min(1f, Math.min(t, stay - t) / 260f);
            in = 1 - (1 - in) * (1 - in);
            String[] a = earned.peek();
            float h = 25 * u, x = 2 * u, off = (h + 4 * u) * (1 - in), bw = w - 4 * u;
            float y = battle ? h0 - h - 2 * u + off : 2 * u - off;   /* in a fight at the bottom: the party's gauges stay in sight */
            fill.setShader(null);
            fill.setColor(Color.rgb(30, 22, 66));
            c.drawRoundRect(x, y, x + bw, y + h, 1.4f * u, 1.4f * u, fill);
            line.setShader(null);
            line.setStrokeWidth(0.5f * u);
            line.setColor(GOLD);
            c.drawRoundRect(x, y, x + bw, y + h, 1.4f * u, 1.4f * u, line);
            /* a cup: the bowl, two handles, the stem and foot */
            float cx = x + 11.5f * u, cy = y + 4.6f * u, s = u;
            fill.setColor(GOLD);
            cup.rewind();
            cup.moveTo(cx - 4.6f * s, cy);
            cup.lineTo(cx + 4.6f * s, cy);
            cup.cubicTo(cx + 4.6f * s, cy + 6 * s, cx + 2.6f * s, cy + 9 * s, cx + 0.9f * s, cy + 9.8f * s);
            cup.lineTo(cx + 0.9f * s, cy + 12.6f * s);
            cup.lineTo(cx + 3.4f * s, cy + 14 * s);
            cup.lineTo(cx + 3.4f * s, cy + 15.6f * s);
            cup.lineTo(cx - 3.4f * s, cy + 15.6f * s);
            cup.lineTo(cx - 3.4f * s, cy + 14 * s);
            cup.lineTo(cx - 0.9f * s, cy + 12.6f * s);
            cup.lineTo(cx - 0.9f * s, cy + 9.8f * s);
            cup.cubicTo(cx - 2.6f * s, cy + 9 * s, cx - 4.6f * s, cy + 6 * s, cx - 4.6f * s, cy);
            cup.close();
            c.drawPath(cup, fill);
            line.setStrokeWidth(0.9f * u);
            c.drawArc(cx - 7 * s, cy + 1.2f * s, cx - 2.6f * s, cy + 6.4f * s, 90, 180, false, line);
            c.drawArc(cx + 2.6f * s, cy + 1.2f * s, cx + 7 * s, cy + 6.4f * s, 270, 180, false, line);
            float tx = x + 23 * u, tw = bw - 26 * u;
            smallText(c, a.length > 2 ? a[2] : "Achievement earned", tx, y + 6.6f * u, 3.8f * u, GOLD);
            fitText(c, a[0], tx, y + 14 * u, 6 * u, tw, TEXT);
            fitText(c, a[1], tx, y + 20.8f * u, 4 * u, tw, TEXT);
        }

        /** The windows: everything but the backdrop and the live draws. */
        private void content(Canvas c, int w, int h, long now, float dt) {
            clearText(!battle && !grid && !items && field && !onField());   /* the field's page sets its own */
            if (two != null && (battle || field)) {
                two.draw(c, w, h, now, dt);
            } else if (!battle && grid) {
                gridScreen(c, w, h, now);
            } else if (!battle && items && field) {
                itemScreen(c, w, h, now, dt);
            } else if (!battle && field && menuData != null && equip != null) {
                equipScreen(c, w, h);
            } else if (!battle && field && menuData != null && custom != null) {
                customScreen(c, w, h);
            } else if (!battle && field && drive != null && menuData != null) {
                driveScreen(c, w, h);
            } else if (!battle && field && aeon != null && menuData != null) {
                aeonScreen(c, w, h);
            } else if (!battle && field) {
                fieldScreen(c, w, h, now, dt);
            } else if (!battle) {
                text.setTextAlign(Paint.Align.CENTER);
                float a = 0.5f + 0.25f * (float) Math.sin(still(now) / 900.0);
                animating = true;
                shadowText(c, "Awaiting battle", w / 2f, h / 2f, 3.8f * u, withAlpha(DIM, a));
                text.setTextAlign(Paint.Align.LEFT);
            } else {
                long fade = now - battleSince;   /* the fade-in's layer only while it lasts: a full-screen layer a frame costs */
                if (fade < 300) animating = true;
                int save = fade < 300 ? c.saveLayerAlpha(0, 0, w, h, (int) (255 * Math.max(0f, fade / 300f))) : c.save();
                if (spotlight) spotlight(c, w, h, now, dt);
                else {
                    float tw = 15f * u, mw = w - 2 * pad - tw - gap;
                    float y = partyWindow(c, pad, pad, mw, now, dt) + pad;
                    enemyWindow(c, pad, y, mw, h - y - pad, now, dt);
                    turnWindow(c, w - pad - tw, pad, tw, h - 2 * pad, now);
                }
                c.restoreToCount(save);
            }
        }

        /** Dark navy into indigo, and pyreflies drifting up through it. */
        private void backdrop(Canvas c, int w, int h, long now, float dt, float flyAlpha) {
            if (two != null) { if (battle || two.dark()) two.night(c, w, h); else two.backdrop(c, w, h); return; }
            if (sky == null || skyW != w || skyH != h) {
                skyW = w;
                skyH = h;
                sky = new LinearGradient(0, 0, w * 0.3f, h, Color.rgb(8, 14, 38), Color.rgb(22, 14, 50), Shader.TileMode.CLAMP);
                skyGlow = new RadialGradient(w * 0.5f, h * 0.2f, Math.max(w, h) * 0.6f,
                        Color.argb(60, 60, 70, 160), Color.argb(0, 60, 70, 160), Shader.TileMode.CLAMP);
            }
            fill.setColor(Color.BLACK);   /* a shader is drawn at the paint's alpha: opaque */
            fill.setShader(sky);
            c.drawRect(0, 0, w, h, fill);
            fill.setShader(skyGlow);
            c.drawRect(0, 0, w, h, fill);
            fill.setShader(null);
            float t = still(now) / 1000f;
            for (float[] f : flies) {
                if (!calm) f[1] -= f[2] * dt;
                if (f[1] < -0.05f) seedFly(f, false);
                float x = (f[0] + 0.03f * (float) Math.sin(t * 0.7f + f[3])) * w, y = f[1] * h;
                float pulse = 0.55f + 0.45f * (float) Math.sin(t * 2.1f + f[3] * 3);
                float rad = (0.5f + 0.4f * f[4]) * u;
                int a = (int) (170 * pulse * flyAlpha);
                /* the glow: one gradient of radius 1, scaled and moved; its alpha is the paint's */
                place.setScale(rad * 4, rad * 4);
                place.postTranslate(x, y);
                flyGlow.setLocalMatrix(place);
                fill.setColor(Color.argb(a / 3, 0, 0, 0));
                fill.setShader(flyGlow);
                c.drawCircle(x, y, rad * 4, fill);
                fill.setShader(null);
                fill.setColor(Color.argb(a, 214, 238, 255));
                c.drawCircle(x, y, rad * 0.5f, fill);
            }
        }

        // ------------------------------------------------------------------ pieces

        private static int withAlpha(int col, float a) {
            return Color.argb((int) (Color.alpha(col) * Math.max(0, Math.min(1, a))), Color.red(col), Color.green(col), Color.blue(col));
        }

        /** A window as FFX's menus draw it: dark and see-through, a thin silver-blue outline. */
        void window(Canvas c, float x, float y, float w, float h, String caption) {
            if (two != null) { two.plate(c, x, y, w, h); return; }
            r.set(x, y, x + w, y + h);
            fill.setColor(Color.BLACK);   /* a shader is drawn at the paint's alpha: opaque */
            place.setScale(1, h);
            place.postTranslate(0, y);
            windowFill.setLocalMatrix(place);
            fill.setShader(windowFill);
            c.drawRoundRect(r, 1.2f * u, 1.2f * u, fill);
            fill.setShader(null);
            line.setStrokeWidth(Math.max(1f, 0.2f * u));
            line.setColor(SILVER);
            c.drawRoundRect(r, 1.2f * u, 1.2f * u, line);
            if (caption != null) {
                small.setTextSize(font != null && font.clear ? 2.5f * u : 2f * u);
                small.setLetterSpacing(0.18f);
                small.setColor(DIM);
                drawSmall(c, caption, x + pad, y + pad + 1.2f * u);
                small.setLetterSpacing(0.04f);
            }
        }

        /** FFX's menu font from the game files, once loaded; Roboto until then or without it. */
        private GameFont font;
        /** The game's portraits, letters, pointer and orbs, once loaded; drawn shapes until then. */
        private GameArt art;

        float width(Paint p, String s) {
            return font != null ? font.measure(s, p.getTextSize(), p) : p.measureText(s);
        }

        /** Text in the small paint's size, colour and alignment. */
        private void drawSmall(Canvas c, String s, float x, float y) {
            if (font != null) font.draw(c, s, x, y, small.getTextSize(), small.getColor(), small.getTextAlign(), false, small);
            else c.drawText(s, x, y, small);
        }

        void shadowText(Canvas c, String s, float x, float y, float size, int color) {
            if (font != null) { font.draw(c, s, x, y, size, color, text.getTextAlign(), true, text); return; }
            text.setTextSize(size);
            text.setColor(color);
            text.setShadowLayer(size * 0.1f, 0, size * 0.06f, Color.argb(200, 0, 0, 12));
            c.drawText(s, x, y, text);
            text.clearShadowLayer();
        }

        void smallText(Canvas c, String s, float x, float y, float size, int color) {
            small.setTextSize(size);
            small.setColor(color);
            drawSmall(c, s, x, y);
        }

        /** A meter: a dark trough and a flat fill; a pale trail where HP was just lost; a glow
         *  that pulses (Overdrive). */
        void bar(Canvas c, float x, float y, float w, float h, float frac, float trail, int col, float glow) {
            float rad = h / 2;
            r.set(x, y, x + w, y + h);
            fill.setColor(Color.argb(170, 4, 6, 22));
            c.drawRoundRect(r, rad, rad, fill);
            if (trail > frac) {
                r.set(x, y, x + w * Math.min(1, trail), y + h);
                fill.setColor(Color.argb(150, 255, 150, 130));
                c.drawRoundRect(r, rad, rad, fill);
            }
            if (frac <= 0) return;
            r.set(x, y, x + Math.max(h, w * Math.min(1, frac)), y + h);
            if (glow > 0) {
                fill.setColor(withAlpha(col, 0.35f * glow));
                RectF g = new RectF(r);
                g.inset(-0.5f * u, -0.5f * u);
                c.drawRoundRect(g, rad + 0.5f * u, rad + 0.5f * u, fill);
            }
            fill.setColor(Color.BLACK);   /* a shader is drawn at the paint's alpha: opaque */
            fill.setShader(new LinearGradient(0, y, 0, y + h, col, blend(col, Color.BLACK, 0.25f), Shader.TileMode.CLAMP));
            c.drawRoundRect(r, rad, rad, fill);
            fill.setShader(null);
        }

        private static int blend(int a, int b, float t) {
            return Color.rgb((int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                    (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                    (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
        }

        /** HP easing toward the game's value; the trail catching up after a moment. */
        void step(Actor a, float dt) {
            float hp0 = a.shownHp, od0 = a.shownOd, tr0 = a.trailHp;
            stepValues(a, dt);
            /* (the easing nears its target without reaching it: what moves less than this is still) */
            if (Math.abs(a.shownHp - hp0) > 0.01f || Math.abs(a.shownOd - od0) > 0.01f || Math.abs(a.trailHp - tr0) > 0.01f || chipsMoving(a))
                animating = true;
        }

        private boolean chipsMoving(Actor a) {
            for (float[] v : a.chips.values()) if (Math.abs(v[0] - v[2]) > 0.002f) return true;
            return false;
        }

        private void stepValues(Actor a, float dt) {
            float k = 1 - (float) Math.pow(0.00002, dt);
            a.shownHp += (a.hp - a.shownHp) * k;
            if (Math.abs(a.hp - a.shownHp) < 0.5f) a.shownHp = a.hp;
            a.shownOd += (a.od - a.shownOd) * k;
            if (SystemClock.uptimeMillis() - a.hitAt > 450) {
                a.trailHp += (a.shownHp - a.trailHp) * k * 0.5f;
                if (Math.abs(a.trailHp - a.shownHp) < 0.5f) a.trailHp = a.shownHp;
            }
            if (a.trailHp < a.shownHp) a.trailHp = a.shownHp;
            for (Iterator<Map.Entry<String, float[]>> it = a.chips.entrySet().iterator(); it.hasNext(); ) {
                float[] v = it.next().getValue();
                v[0] += (v[2] - v[0]) * Math.min(1, dt * 8);
                if (v[2] == 0 && v[0] < 0.03f) it.remove();
            }
        }

        int hpColor(Actor a) { return a.hp == 0 ? KO : a.hp * 4 < a.mhp ? LOW : TEXT; }

        /** Status chips, fading in and out, on one line from x; as many as fit, then "+n". */
        /** Told of each status label drawn, when set. */
        interface Label { void at(String status, float x, float y, float w, float h); }
        Label label;

        /** Its statuses; in FFX-2 the ones that matter most come first. */
        java.util.Collection<Map.Entry<String, float[]>> ordered(Actor a) {
            if (two == null || a.chips.size() < 2) return a.chips.entrySet();
            List<Map.Entry<String, float[]>> l = new ArrayList<>(a.chips.entrySet());
            l.sort((p, q) -> X2Screens.grave(p.getKey()) - X2Screens.grave(q.getKey()));
            return l;
        }

        /** One status label, as wide as given. */
        private void chip(Canvas c, String s, float[] v, float cx, float y, float tw, float ch) {
            boolean good = v[1] > 0;
            r.set(cx, y, cx + tw, y + ch);
            fill.setColor(withAlpha(good ? two != null ? Color.argb(210, 28, 92, 78) : Color.argb(200, 44, 82, 170) : Color.argb(200, 140, 36, 72), v[0]));
            c.drawRoundRect(r, ch / 2, ch / 2, fill);
            line.setStrokeWidth(Math.max(1f, 0.15f * u));
            line.setColor(withAlpha(good ? two != null ? Color.argb(200, 122, 212, 172) : Color.argb(200, 150, 186, 255) : Color.argb(200, 255, 150, 180), v[0]));
            c.drawRoundRect(r, ch / 2, ch / 2, line);
            small.setColor(withAlpha(TEXT, v[0]));
            drawSmall(c, s, cx + 0.8f * u, y + ch * 0.74f);
            if (label != null) label.at(s, cx, y, tw, ch);
        }

        void statuses(Canvas c, Actor a, float x, float y, float w, float ch) {
            float cx = x;
            small.setTextSize(ch * 0.68f);
            int i = 0, n = a.chips.size();
            for (Map.Entry<String, float[]> e : ordered(a)) {
                String s = e.getKey();
                float[] v = e.getValue();
                float tw = width(small, s) + 1.6f * u;
                String more = "+" + (n - i);
                if (cx + tw > x + w - (i < n - 1 ? width(small, more) + gap : 0)) {
                    small.setColor(DIM);
                    drawSmall(c, more, cx, y + ch * 0.76f);
                    return;
                }
                chip(c, s, v, cx, y, tw, ch);
                cx += (tw + 0.6f * u) * Math.min(1, v[0] * 1.5f);
                i++;
            }
        }

        // ------------------------------------------------------------------ party

        private float partyWindow(Canvas c, float x, float y, float w, long now, float dt) {
            return partyWindow(c, x, y, w, now, dt, party, "PARTY", 11f * u);
        }

        /** Outside a battle: the party in front, the reserve under it, and gil and play time. */
        /** What an item does, read from its description ("Restores 200 HP of one character.",
         *  "Fully restores HP and MP", "Revives ... from KO"): the preview's numbers. */
        private void effect(String d) {
            fxHp = fxMp = 0; fxFullHp = fxFullMp = fxRevive = false;
            if (d == null) return;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+) (HP|MP)").matcher(d);
            while (m.find()) { if (m.group(2).equals("HP")) fxHp = Integer.parseInt(m.group(1)); else fxMp = Integer.parseInt(m.group(1)); }
            String l = d.toLowerCase(java.util.Locale.US);
            if (l.contains("fully restores") || l.contains("restores all")) {
                int at = Math.max(l.indexOf("fully restores"), l.indexOf("restores all"));
                String rest = l.substring(at);
                fxFullHp = rest.contains("hp"); fxFullMp = rest.contains("mp");
            }
            fxRevive = l.contains("revive") || l.contains(" ko");
        }

        /** The Items screen on the top screen: the item under the cursor, and the party with
         *  what it would restore marked on each one's bars. */
        private void itemScreen(Canvas c, int w, int h, long now, float dt) {
            float fade = Math.min(1f, (now - itAt) / 160f);
            if (fade < 1 || preview) animating = true;   /* the fade, and the heal preview's glow */
            float iw = w - 2 * pad, ch = 21f * u, y = pad;
            window(c, pad, y, iw, ch, "ITEM");
            float cx = pad + pad + 7.5f * u, cy = y + ch / 2 + 1.2f * u;
            boolean any = itId >= 0;
            if (any && art != null) art.item(c, itIcon, cx, cy, 12.5f * u);
            float tx = cx + 9 * u;
            shadowText(c, any ? itName : "Empty", tx, y + 9.2f * u, 4.8f * u, withAlpha(any ? TEXT : DIM, fade));
            if (any) {
                if (art != null && art.hasGrid()) art.band(c, tx - 1.5f * u, y + 11.2f * u, iw * 0.62f, 4.6f * u, (int) (150 * fade));
                smallText(c, itDesc, tx, y + 13.8f * u, 2.8f * u, withAlpha(DIM, fade));
                text.setTextAlign(Paint.Align.RIGHT);
                shadowText(c, "\u00D7" + itCount, pad + iw - pad, y + 9.4f * u, 4.4f * u, withAlpha(TEXT, fade));
                shadowText(c, "in the bag", pad + iw - pad, y + 14f * u, 2.8f * u, withAlpha(DIM, fade));
                text.setTextAlign(Paint.Align.LEFT);
            }
            preview = any;
            y += ch + pad;
            y = partyWindow(c, pad, y, iw, now, dt, party, "PARTY", 11f * u) + pad;
            if (!reserve.isEmpty()) partyWindow(c, pad, y, iw, now, dt, reserve, "RESERVE", 8.6f * u);
            preview = false;
        }

        /** The field's own page is up: no menu screen has the panel, so its tabs take touches. */
        private boolean onField() {
            return !battle && field && !grid && !items && !(menuData != null && (equip != null || custom != null || drive != null || aeon != null));
        }

        /** Outside a battle: the party, the Monster Arena or the celestial weapons, by the tabs in
         *  the bar at the bottom, between gil and play time. */
        private void fieldScreen(Canvas c, int w, int h, long now, float dt) {
            float iw = w - 2 * pad, y = pad, bh = 9f * u, by = h - pad - bh;
            boolean pages = menuData != null && extra != null;
            int p = pages ? page : 0;
            clearText(p != 0);
            if (p == 0) {
                y = partyWindow(c, pad, pad, iw, now, dt, party, "PARTY", 11f * u) + pad;
                if (!reserve.isEmpty()) y = partyWindow(c, pad, y, iw, now, dt, reserve, "RESERVE", 8.6f * u) + pad;
                if (by < y) by = y;
            } else if (p == 1) arenaPage(c, iw, by - 2 * pad);
            else if (p == 2) celestialPage(c, iw, by - 2 * pad);
            else if (p == 3) primerPage(c, iw, by - 2 * pad);
            else if (p == 5) cheatPage(c, iw, by - 2 * pad);
            else mapPage(c, iw, by - 2 * pad);
            clearText(true);
            window(c, pad, by, iw, bh, null);
            float base = by + bh / 2 + 1.3f * u;
            smallText(c, "GIL", pad + pad, base, 2.3f * u, SOFT);
            shadowText(c, String.format(java.util.Locale.US, "%,d", gil), pad + pad + 5 * u, base, 3.4f * u, TEXT);
            long hh = playSecs / 3600, mm = playSecs / 60 % 60;
            right(c, hh + ":" + (mm < 10 ? "0" : "") + mm, w - 2 * pad, base, 3.4f * u, TEXT);
            for (RectF t : tabs) t.setEmpty();
            if (!pages) return;
            String[] name = { "Party", "Arena", "Celestial", "Primers", "Map", "Cheats" };
            int count = 0;
            for (boolean on : pageOn) if (on) count++;
            if (count < 2) return;   /* only the party: nothing to choose */
            float tw = (count > 5 ? 12.3f : 13.2f) * u, tx = w / 2f + (count > 5 ? 5f : 4.5f) * u - count / 2f * tw;
            small.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < 6; i++) {
                if (!pageOn[i]) continue;
                tabs[i].set(tx, by - pad / 2, tx + tw, h);
                if (i == p) {
                    r.set(tx + 0.5f * u, by + 1.6f * u, tx + tw - 0.5f * u, by + bh - 1.6f * u);
                    fill.setColor(Color.argb(150, 70, 92, 170));
                    c.drawRoundRect(r, 1f * u, 1f * u, fill);
                }
                smallText(c, name[i], tx + tw / 2, by + bh / 2 + 1f * u, (count > 5 ? 2.7f : 2.9f) * u, i == p ? TEXT : SOFT);
                tx += tw;
            }
            small.setTextAlign(Paint.Align.LEFT);
        }

        /** Shadowed text ending at x. */
        void right(Canvas c, String s, float x, float y, float size, int col) {
            text.setTextAlign(Paint.Align.RIGHT);
            shadowText(c, s, x, y, size, col);
            text.setTextAlign(Paint.Align.LEFT);
        }

        /** Small text no wider than this: made smaller to fit. */
        void fitText(Canvas c, String s, float x, float y, float size, float max, int col) {
            small.setTextSize(size);
            float tw = width(small, s);
            smallText(c, s, x, y, tw > max ? size * max / tw : size, col);
        }

        void highlight(Canvas c, float x, float y, float w, float h, int col) {
            r.set(x, y, x + w, y + h);
            fill.setColor(col);
            c.drawRoundRect(r, 0.6f * u, 0.6f * u, fill);
        }

        /** A framed portrait this high at the place; its width with the gap after it. */
        private float face(Canvas c, int slot, float x, float y, float h) {
            float pw = art != null ? art.portrait(c, slot, x, y, h, 255) : 0;
            if (pw <= 0) return 0;
            r.set(x, y, x + pw, y + h);
            line.setStrokeWidth(Math.max(1f, 0.12f * u));
            line.setColor(SILVER);
            c.drawRect(r, line);
            return pw + 2 * gap;
        }

        /** Brighter than DIM and still behind TEXT: what these screens write their lines in. */
        static final int GAIN = Color.rgb(140, 230, 160), SOFT = Color.rgb(206, 214, 236), MUTED = Color.rgb(134, 144, 180);
        private static final float LIST_ROW = 4.7f;   /* a list's row, in u: text this size reads at arm's length */
        private int listPage, listAt = -2;

        /** Letters apart and flat (GameFont.clear) for the screens with much text. */
        void clearText(boolean on) { if (font != null) font.clear = on; }

        /** "Page 1 of 3, touch to turn" at the window's top right, when a list has more than a page. */
        void pageNote(Canvas c, int at, int pages, float x, float y) {
            if (pages < 2) return;
            small.setTextAlign(Paint.Align.RIGHT);
            smallText(c, "Page " + (at + 1) + " of " + pages + ", touch to turn", x, y, 2.7f * u, SOFT);
            small.setTextAlign(Paint.Align.LEFT);
        }

        // ------------------------------------------------------------------ equip

        private static int[] abilities(JSONObject g) {
            int[] a = new int[4];
            JSONArray j = g == null ? null : g.optJSONArray("ab");
            for (int i = 0; i < 4; i++) { int v = j == null ? 0 : j.optInt(i); a[i] = (v & 0xF000) == 0x8000 ? v : 0; }
            return a;
        }

        private static boolean has(int[] a, int id) {
            for (int x : a) if (x == id) return true;
            return false;
        }

        /** The Equip screen: the weapon or armor under the cursor, what each of its abilities
         *  does, and against what is worn now what it would add and lose. */
        private void equipScreen(Canvas c, int w, int h) {
            JSONObject worn = equip.optJSONObject("w"), sel = equip.optJSONObject("g");
            int who = equip.optInt("c");
            boolean list = equip.optInt("l") == 1, weapon = equip.optInt("k") == 0;
            boolean same = sel != null && worn != null && sel.optInt("i") == worn.optInt("i");
            float iw = w - 2 * pad, wh = (h - 3 * pad) / 2;
            String on = equip.optString("cn").toUpperCase(java.util.Locale.US) + " - " + (weapon ? "WEAPON" : "ARMOR");
            if (!list || same) {
                gearWindow(c, worn, null, who, pad, pad, iw, wh, on + ", EQUIPPED", 0);
                return;
            }
            gearWindow(c, sel, worn, who, pad, pad, iw, wh, "UNDER THE CURSOR", 1);
            gearWindow(c, worn, sel, who, pad, 2 * pad + wh, iw, wh, on + ", EQUIPPED", -1);
        }

        /** One weapon or armor, its abilities and what they do; those the other has not are green
         *  with a plus (sign 1: gained) or red with a minus (sign -1: lost). */
        private void gearWindow(Canvas c, JSONObject g, JSONObject other, int who, float x, float y, float w, float h, String caption, int sign) {
            window(c, x, y, w, h, caption);
            float ix = x + pad, iw = w - 2 * pad, top = y + pad + 3.4f * u;
            float fx = ix + face(c, who, ix, top, 6.4f * u);
            if (g == null) { shadowText(c, "None", fx, top + 4.6f * u, 4.4f * u, SOFT); }
            else shadowText(c, menuData.gear(g.optInt("nm"), g.optInt("o")), fx, top + 4.6f * u, 4.4f * u, TEXT);
            int[] a = abilities(g), b = abilities(other);
            int slots = g == null ? 0 : g.optInt("sl"), used = 0;
            for (int v : a) if (v != 0) used++;
            if (g != null) right(c, used + " of " + slots + " slots used", x + w - pad, top + 4.2f * u, 3f * u, SOFT);
            float ry = top + 8f * u, row = (y + h - pad * 0.6f - ry) / 4;
            for (int i = 0; i < 4 && i < Math.max(slots, used); i++, ry += row) {
                if (a[i] == 0) { smallText(c, "Empty slot", ix + 3.6f * u, ry + 3.4f * u, 2.8f * u, SOFT); continue; }
                boolean diff = sign != 0 && !has(b, a[i]);
                int col = !diff ? TEXT : sign > 0 ? GAIN : KO;
                if (diff) {
                    highlight(c, ix - 0.6f * u, ry, iw + 1.2f * u, row - 0.6f * u, withAlpha(col, 0.13f));
                    shadowText(c, sign > 0 ? "+" : "-", ix + 0.4f * u, ry + 3.5f * u, 3.4f * u, col);
                }
                shadowText(c, menuData.ability(a[i]), ix + 3.6f * u, ry + 3.5f * u, 3.6f * u, col);
                fitText(c, menuData.abilityDoes(a[i]), ix + 3.6f * u, ry + 6.8f * u, 2.9f * u, iw - 4 * u, SOFT);
            }
        }

        // ------------------------------------------------------------------ customize

        /** The Customize screen: the weapon or armor, the ability under the cursor with the items
         *  it takes and has, and every ability this one could be given: gold, enough items. */
        private void customScreen(Canvas c, int w, int h) {
            JSONObject g = custom.optJSONObject("g");
            float iw = w - 2 * pad, y = pad, ch = 15f * u;
            window(c, pad, y, iw, ch, "CUSTOMIZE");
            if (g == null) return;
            int[] a = abilities(g);
            int slots = g.optInt("sl"), used = 0, kind = g.optInt("t") == 1 ? 2 : 1, cur = custom.optInt("r", -1);
            for (int v : a) if (v != 0) used++;
            boolean open = used < slots;
            float top = y + pad + 3.4f * u, fx = 2 * pad + face(c, g.optInt("o"), 2 * pad, top, 7f * u);
            shadowText(c, menuData.gear(g.optInt("nm"), g.optInt("o")), fx, top + 3.2f * u, 3.8f * u, TEXT);
            StringBuilder s = new StringBuilder();
            for (int v : a) if (v != 0) s.append(s.length() > 0 ? ", " : "").append(menuData.ability(v));
            fitText(c, s.length() == 0 ? "No abilities" : s.toString(), fx, top + 6.9f * u, 3f * u, pad + iw - pad - fx, SOFT);
            int free = slots - used;
            right(c, free <= 0 ? "No free slot" : free + (free == 1 ? " free slot" : " free slots"), pad + iw - pad, top + 3f * u, 3f * u, open ? GOLD : KO);
            y += ch + gap;
            if (cur >= 0 && cur < menuData.custom.length) {
                MenuData.Recipe k = menuData.custom[cur];
                int own = k.item & 0xFFF;
                own = own < bag.length ? bag[own] : 0;
                ch = 15f * u;
                window(c, pad, y, iw, ch, "ABILITY");
                shadowText(c, menuData.ability(k.what), 2 * pad, y + 8.6f * u, 4f * u, TEXT);
                fitText(c, menuData.abilityDoes(k.what), 2 * pad, y + 12.8f * u, 3f * u, iw * 0.54f, SOFT);
                right(c, menuData.item(k.item) + " \u00D7" + k.count, pad + iw - pad, y + 8.4f * u, 3.3f * u, own >= k.count ? GOLD : KO);
                right(c, own >= k.count ? own + " in the bag, " + (own - k.count) + " left after" : own + " in the bag, " + (k.count - own) + " short",
                        pad + iw - pad, y + 12.8f * u, 3f * u, TEXT);
                y += ch + gap;
            }
            float lh = h - pad - y;
            window(c, pad, y, iw, lh, kind == 1 ? "WEAPON ABILITIES: HAVE / NEED" : "ARMOR ABILITIES: HAVE / NEED");
            int n = 0, curAt = -1;
            for (int q = 0; q < menuData.custom.length; q++)
                if (menuData.custom[q].kind == kind) { if (q == cur) curAt = n; n++; }
            float ly = y + pad + 3.6f * u, row = LIST_ROW * u, cw = (iw - 2 * pad) / 2;
            int rows = Math.max(1, (int) ((y + lh - pad * 0.5f - ly) / row)), per = rows * 2, pages = (n + per - 1) / per;
            if (curAt != listAt) { listAt = curAt; listPage = Math.max(0, curAt) / per; }   /* the page follows the cursor */
            int at = listPage % pages, i = 0;
            pageNote(c, at, pages, pad + iw - pad, y + pad + 1.5f * u);
            for (int q = 0; q < menuData.custom.length; q++) {
                MenuData.Recipe k = menuData.custom[q];
                if (k.kind != kind) continue;
                int e = i++ - at * per;
                if (e < 0 || e >= per) continue;
                float lx = 2 * pad + (e / rows) * cw, cy = ly + (e % rows) * row, tw = cw - 2.4f * u;
                int id = k.item & 0xFFF, own = id < bag.length ? bag[id] : 0;
                boolean got = has(a, k.what), can = own >= k.count;
                if (q == cur) highlight(c, lx - 0.8f * u, cy, tw + 1.6f * u, row - 0.2f * u, Color.argb(170, 70, 92, 170));
                int col = got ? GAIN : can && open ? GOLD : can ? TEXT : MUTED;
                fitText(c, menuData.ability(k.what), lx, cy + row * 0.74f, 3.2f * u, tw - 15 * u, col);
                small.setTextAlign(Paint.Align.RIGHT);
                smallText(c, got ? "on it" : own + " / " + k.count, lx + tw, cy + row * 0.74f, 3f * u, col);
                small.setTextAlign(Paint.Align.LEFT);
            }
        }

        // ------------------------------------------------------------------ overdrive

        /** The Overdrive screen: every mode, what charges it, and how many more times it takes to learn. */
        private void driveScreen(Canvas c, int w, int h) {
            int who = drive.optInt("c"), cur = drive.optInt("m"), known = drive.optInt("k"), got = 0;
            JSONArray ct = drive.optJSONArray("ct");
            for (int i = 0; i < MenuData.MODES; i++) if ((known >> i & 1) != 0) got++;
            float iw = w - 2 * pad, y = pad, ch = 14f * u;
            window(c, pad, y, iw, ch, "OVERDRIVE");
            float top = y + pad + 2.8f * u, fx = 2 * pad + face(c, who, 2 * pad, top, 6.8f * u);
            shadowText(c, drive.optString("cn"), fx, top + 3.4f * u, 3.9f * u, TEXT);
            int o = drive.optInt("o"), om = Math.max(1, drive.optInt("om"));
            bar(c, fx, top + 5f * u, iw * 0.34f, 1.2f * u, o / (float) om, 0, o >= om ? GOLD : Color.rgb(236, 150, 50), 0);
            right(c, menuData.mode(cur), pad + iw - pad, top + 3.4f * u, 3.6f * u, GOLD);
            right(c, got + " of " + MenuData.MODES + " modes learned", pad + iw - pad, top + 6.9f * u, 3f * u, SOFT);
            y += ch + gap;
            float lh = h - pad - y, ly = y + pad + 2.4f * u, row = (y + lh - pad * 0.6f - ly) / MenuData.MODES;
            window(c, pad, y, iw, lh, "MODES");
            for (int i = 0; i < MenuData.MODES; i++, ly += row) {
                boolean learned = (known >> i & 1) != 0;
                int left = ct == null ? 0 : ct.optInt(i);
                if (i == cur) highlight(c, pad + pad * 0.6f, ly, iw - pad * 1.2f, row - 0.2f * u, Color.argb(120, 70, 92, 170));
                float base = ly + row * 0.72f;
                smallText(c, menuData.mode(i), 2 * pad, base, 3.2f * u, learned ? GAIN : TEXT);
                fitText(c, menuData.modeDoes(i), 2 * pad + 18.5f * u, base, 2.75f * u, iw - 2 * pad - 35f * u, SOFT);
                right(c, learned ? "Learned" : left == 0xFFFF ? "-" : left + " to go", pad + iw - pad, base, 3.1f * u,
                        learned ? GAIN : left <= 20 ? GOLD : TEXT);
            }
        }

        // ------------------------------------------------------------------ aeons

        /** The Aeons screen: the one shown, its attributes, and every ability it can be taught:
         *  green, known; gold, the bag has the items; grey, it has not. */
        private void aeonScreen(Canvas c, int w, int h) {
            int id = aeon.optInt("c");
            JSONArray st = aeon.optJSONArray("st");
            float iw = w - 2 * pad, y = pad, ch = 27f * u;
            window(c, pad, y, iw, ch, "AEON");
            float top = y + pad + 2.8f * u, fx = 2 * pad + face(c, id, 2 * pad, top, 9f * u);
            shadowText(c, aeon.optString("cn"), fx, top + 3.8f * u, 4.2f * u, TEXT);
            int o = aeon.optInt("o"), om = Math.max(1, aeon.optInt("om"));
            bar(c, fx, top + 6.4f * u, 26f * u, 1.2f * u, o / (float) om, 0, o >= om ? GOLD : Color.rgb(236, 150, 50), 0);
            smallText(c, "HP", pad + iw * 0.6f, top + 3.6f * u, 2.4f * u, LABEL_HP);
            right(c, aeon.optInt("hp") + " / " + aeon.optInt("mhp"), pad + iw - pad, top + 3.6f * u, 3.3f * u, TEXT);
            smallText(c, "MP", pad + iw * 0.6f, top + 8f * u, 2.4f * u, LABEL_MP);
            right(c, aeon.optInt("mp") + " / " + aeon.optInt("mmp"), pad + iw - pad, top + 8f * u, 3.3f * u, TEXT);
            float cw = (iw - 2 * pad) / 4;
            for (int i = 0; i < 8; i++) {
                float sx = 2 * pad + (i % 4) * cw, sy = top + (i < 4 ? 14.4f : 19.2f) * u;
                smallText(c, STAT[i], sx, sy, 2.8f * u, SOFT);
                right(c, Integer.toString(st == null ? 0 : st.optInt(i)), sx + cw - 2.4f * u, sy, 3.3f * u, TEXT);
            }
            y += ch + gap;

            String cm = aeon.optString("cm");
            int n = 0, got = 0, can = 0;
            for (MenuData.Recipe k : menuData.teach) {
                if ((k.what & 0xF000) != 0x3000) continue;
                n++;
                if (bit(cm, k.what & 0xFFF)) got++;
                else if (afford(k)) can++;
            }
            float lh = h - pad - y, ly = y + pad + 7.6f * u, row = LIST_ROW * u, lw = (iw - 2 * pad) / 3;
            window(c, pad, y, iw, lh, "ABILITIES");
            float ky = y + pad + 5.4f * u;   /* the colours' key, with the counts */
            smallText(c, got + " known", 2 * pad, ky, 3f * u, GAIN);
            smallText(c, can + " can be taught now", 2 * pad + lw, ky, 3f * u, GOLD);
            smallText(c, (n - got - can) + " need items", 2 * pad + 2 * lw, ky, 3f * u, MUTED);
            int rows = Math.max(1, (int) ((y + lh - pad * 0.5f - ly) / row)), per = rows * 3, pages = (n + per - 1) / per, i = 0;
            if (listAt != -100 - id) { listAt = -100 - id; listPage = 0; }
            int at = listPage % Math.max(1, pages);
            pageNote(c, at, pages, pad + iw - pad, y + pad + 1.5f * u);
            for (MenuData.Recipe k : menuData.teach) {
                if ((k.what & 0xF000) != 0x3000) continue;
                int e = i++ - at * per;
                if (e < 0 || e >= per) continue;
                fitText(c, menuData.command(k.what), 2 * pad + (e / rows) * lw, ly + (e % rows) * row + row * 0.74f, 3.2f * u, lw - 2 * u,
                        bit(cm, k.what & 0xFFF) ? GAIN : afford(k) ? GOLD : MUTED);
            }
        }

        private boolean afford(MenuData.Recipe k) {
            int id = k.item & 0xFFF;
            return id < bag.length && bag[id] >= k.count;
        }

        /** Bit n of bytes written as hex. */
        private static boolean bit(String hex, int n) {
            int at = n / 8 * 2;
            return at + 2 <= hex.length() && (Integer.parseInt(hex.substring(at, at + 2), 16) >> (n & 7) & 1) != 0;
        }

        // ------------------------------------------------------------------ the arena and the celestial weapons

        private int caught(int index) {
            String s = extra.optString("cap");
            return index < s.length() ? Character.digit(s.charAt(index), 16) : 0;
        }

        /** The Monster Arena: each area's monsters caught; touched, that area's monsters. */
        private void arenaPage(Canvas c, float iw, float ph) {
            for (RectF t : tiles) t.setEmpty();
            if (area >= 0) { arenaArea(c, iw, ph); return; }
            int total = 0, all = 0;
            for (int[] a : MonsterArena.MONSTERS) for (int m : a) { all++; if (caught(m) > 0) total++; }
            window(c, pad, pad, iw, ph, "MONSTER ARENA");
            right(c, total + " of " + all + " kinds caught", pad + iw - pad, pad + pad + 1.6f * u, 2.8f * u, total == all ? GAIN : GOLD);
            int rows = (tiles.length + 1) / 2;
            float ty = pad + pad + 3.6f * u, row = (ph - 2 * pad - 3.6f * u) / rows, cw = (iw - 2 * pad) / 2;
            for (int i = 0; i < tiles.length; i++) {
                int[] a = MonsterArena.MONSTERS[i];
                int got = 0;
                for (int m : a) if (caught(m) > 0) got++;
                float x = 2 * pad + (i / rows) * cw, y = ty + (i % rows) * row, tw = cw - 1.2f * u;
                tiles[i].set(x, y, x + tw, y + row - 1f * u);
                highlight(c, x, y, tw, row - 1f * u, Color.argb(90, 60, 76, 140));
                fitText(c, MonsterArena.AREAS[i], x + 1.4f * u, y + row * 0.45f, 3.3f * u, tw - 12 * u, TEXT);
                right(c, got + "/" + a.length, x + tw - 1.4f * u, y + row * 0.45f, 3.3f * u, got == a.length ? GAIN : TEXT);
                bar(c, x + 1.4f * u, y + row * 0.64f, tw - 2.8f * u, 1f * u, got / (float) a.length, 0, got == a.length ? GAIN : GOLD, 0);
            }
        }

        private void arenaArea(Canvas c, float iw, float ph) {
            int[] a = MonsterArena.MONSTERS[area];
            window(c, pad, pad, iw, ph, "MONSTER ARENA");
            float y = pad + pad + 6.4f * u;
            shadowText(c, MonsterArena.AREAS[area], 2 * pad, y, 4f * u, TEXT);
            right(c, "Touch to go back", pad + iw - pad, y, 3f * u, SOFT);
            y += 2f * u;
            float row = Math.min(7f * u, (pad + ph - pad * 0.6f - y) / a.length), pipW = 2.6f * u;
            for (int m : a) {
                int got = Math.min(10, caught(m));
                float base = y + row * 0.68f;
                shadowText(c, menuData.monster(MonsterArena.ID[m]), 2 * pad, base, 3.2f * u, got == 0 ? KO : TEXT);
                float px = pad + iw - pad - 12f * u - 10 * pipW;
                for (int i = 0; i < 10; i++) {
                    fill.setColor(i < got ? GOLD : Color.argb(120, 40, 46, 84));
                    c.drawCircle(px + i * pipW, y + row * 0.5f, 0.85f * u, fill);
                }
                right(c, got == 0 ? "None" : got + " / 10", pad + iw - pad, base, 2.9f * u, got == 0 ? KO : got == 10 ? GAIN : TEXT);
                y += row;
            }
        }

        /** The key items' places in the game's list: each one's crest, the sigil after it. */
        private static final int[] CREST = { 35, 37, 39, 42, 44, 46, 48 };
        /** The rows: Tidus, Yuna, Auron, Kimahri, Wakka, Lulu, Rikku; weapon, crest, sigil. */
        private static final String[][] WHERE = {
            { "Calm Lands: beat the chocobo trainer, then the northwest path", "Zanarkand Dome, after the boss there", "Calm Lands: Catcher Chocobo in 0:00.0 or less" },
            { "Calm Lands: catch one of each monster there", "Besaid beach", "Remiem Temple: beat all of Belgemine's aeons" },
            { "Mushroom Rock Road: the statue, with the Rusty Sword", "Mi'ihen Highroad, south end of the Oldroad", "Monster Arena: ten area or species conquests" },
            { "Thunder Plains: pray at the glowing cactuar stones", "Mt. Gagazet, by the mountain cave", "Macalania Woods: the butterfly hunt" },
            { "Luca: the cafe, after playing blitzball", "Luca stadium, a locker in the locker room", "Blitzball: a league prize" },
            { "Baaj Temple, underwater", "Guadosalam: the Farplane", "Thunder Plains: dodge 200 bolts in a row" },
            { "Airship password GODHAND: Mushroom Rock valley", "Bikanel, in the west of the desert", "Bikanel: the Cactuar Village game" },
        };

        /** The celestial weapons: weapon, crest and sigil of each one, and where the next is. */
        private void celestialPage(Canvas c, float iw, float ph) {
            window(c, pad, pad, iw, ph, "CELESTIAL WEAPONS");
            String key = extra.optString("key");
            JSONArray cw = extra.optJSONArray("cw");
            boolean mirror = bit(key, 3);
            right(c, mirror ? "Celestial Mirror" : bit(key, 2) ? "Cloudy Mirror" : "No mirror yet", pad + iw - pad, pad + pad + 1.6f * u, 2.8f * u, mirror ? GAIN : GOLD);
            float y = pad + pad + 3.4f * u, row = (ph - 1.6f * pad - 3.4f * u) / 7;
            for (int i = 0; i < 7; i++, y += row) {
                float fx = 2 * pad + face(c, i, 2 * pad, y + 0.5f * u, row - 1.8f * u);
                int st = cw == null ? 0 : cw.optInt(i);
                boolean[] have = { st > 0, bit(key, CREST[i]), bit(key, CREST[i] + 1) };
                int next = 0;
                while (next < 3 && have[next]) next++;
                shadowText(c, menuData.gear(0, i), fx, y + row * 0.42f, 3.5f * u, st == 3 ? GOLD : st > 0 ? TEXT : SOFT);
                String hint = next < 3 ? WHERE[i][next] : st == 3 ? "At full power" : mirror ? "Ready: Macalania Woods, with the mirror" : "The Celestial Mirror is still needed";
                fitText(c, hint, fx, y + row * 0.82f, 2.9f * u, pad + iw - pad - fx, st == 3 ? GAIN : SOFT);
                float cx = pad + iw - pad - 3 * 13.4f * u;
                String[] chip = { "Weapon", "Crest", "Sigil" };
                small.setTextAlign(Paint.Align.CENTER);
                for (int k = 0; k < 3; k++, cx += 13.4f * u) {
                    r.set(cx + 0.5f * u, y + 0.7f * u, cx + 13f * u, y + row * 0.5f);
                    fill.setColor(have[k] ? Color.argb(190, 44, 110, 92) : Color.argb(120, 30, 34, 66));
                    c.drawRoundRect(r, 1f * u, 1f * u, fill);
                    smallText(c, chip[k], cx + 6.75f * u, (r.top + r.bottom) / 2 + 1f * u, 2.9f * u, have[k] ? TEXT : MUTED);
                }
                small.setTextAlign(Paint.Align.LEFT);
            }
        }

        // ------------------------------------------------------------------ the Al Bhed Primers

        private final RectF[] books = new RectF[26];
        { for (int i = 0; i < 26; i++) books[i] = new RectF(); }
        private int book = -1;   /* the primer touched */
        private static final String[] ROMAN = { "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X", "XI", "XII", "XIII", "XIV", "XV", "XVI", "XVII",
                "XVIII", "XIX", "XX", "XXI", "XXII", "XXIII", "XXIV", "XXV", "XXVI" };
        /** What the Al Bhed letters A to Z mean; primer I teaches A, II teaches B ... */
        private static final String MEANS = "EPSTIWKNUVGCLRYBXHMDOFZQAJ";
        private static final String[] BOOK_AT = {
            "Salvage ship, at the back of the deck",
            "Besaid Village, in the Crusaders' tent",
            "S.S. Liki, the engine room",
            "Kilika, in the tavern",
            "S.S. Winno, on the bridge",
            "Luca stadium, the locker room across from the Aurochs'",
            "Luca, the sphere theater's entrance hall",
            "Mi'ihen Highroad: a gift from Rin at his agency",
            "Mi'ihen Highroad, the Newroad north of the agency",
            "Mushroom Rock Road, a side path in the ravine",
            "Djose Highroad, behind a stone pillar",
            "Moonflow, the north wharf",
            "Guadosalam, in one of the houses",
            "Thunder Plains agency: tell Rin your Al Bhed is going okay",
            "Macalania Woods, the lake road, across from O'aka",
            "Lake Macalania, in front of the agency",
            "Bikanel, the central desert",
            "Bikanel, the central desert",
            "Al Bhed Home, by the entrance",
            "Al Bhed Home, a room in the living quarters",
            "Al Bhed Home, main corridor: the end of the right fork",
            "Bevelle Temple, Priests' Passage: the foot of the stairs",
            "Calm Lands, the northwest corner",
            "Remiem Temple",
            "Cavern of the Stolen Fayth",
            "Omega Ruins",
        };

        private final RectF glass = new RectF();
        private boolean mapWhole;                 /* the whole area, not the close-up around the player */
        private final float[] live = new float[10 + 8 * 48];
        private final byte[] fog = new byte[512];
        private android.graphics.Bitmap paths;    /* the area's paths, drawn once: pathsPer pixels a unit, from (pathsX, pathsZ) */
        private float pathsPer, pathsX, pathsZ, areaX0, areaX1, areaZ0, areaZ1;
        private int pathsOf = -1;
        private final Path shape = new Path();
        private final Paint blit = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final float[] dot = new float[2];
        private static final int GLASS = Color.rgb(14, 50, 46), GRID = Color.rgb(60, 102, 85), PATHS = Color.rgb(74, 104, 156);
        /** The colors a marker names by its low four bits, as the game has them. */
        private static final int[] MARKS = { Color.rgb(64, 64, 64), Color.rgb(194, 95, 82), Color.rgb(64, 192, 64), Color.rgb(214, 207, 85),
                Color.rgb(84, 84, 212), Color.rgb(192, 64, 192), Color.rgb(64, 192, 192), Color.rgb(200, 200, 200) };

        /** The field's map in the style of the game's own, larger: close up around the player, or by a
         *  touch the whole area. */
        private void mapPage(Canvas c, float iw, float ph) {
            glass.set(pad + 1.4f * u, pad + 6.2f * u, pad + iw - 1.4f * u, pad + ph - 1.4f * u);
            window(c, pad, pad, iw, ph, null);
            live((lc, now) -> mapDraw(lc, now));
        }

        private void mapDraw(Canvas c, long now) {
            String name;
            try { name = demo != null ? demo.map(live, now) : nativeMap(live, fog); } catch (UnsatisfiedLinkError e) { return; }
            float gx = glass.centerX(), gy = glass.centerY(), top = pad + pad + 2.6f * u;
            smallText(c, name.isEmpty() ? "Map" : name, glass.left, top, 3.6f * u, TEXT);
            fill.setColor(GLASS);
            c.drawRect(glass, fill);
            if (live[0] == 0) {
                small.setTextAlign(Paint.Align.CENTER);
                smallText(c, "No map here", gx, gy, 4f * u, SOFT);
                small.setTextAlign(Paint.Align.LEFT);
                return;
            }
            if ((int) live[3] != pathsOf) mapPaths((int) live[3]);
            if (paths == null) return;
            text.setTextAlign(Paint.Align.LEFT);
            small.setTextAlign(Paint.Align.RIGHT);
            smallText(c, demo != null ? "" : mapWhole ? "Touch for close up" : "Touch for the whole area", glass.right, top, 2.9f * u, SOFT);
            small.setTextAlign(Paint.Align.LEFT);

            int n = (int) live[4], me = -1;
            for (int i = 0; i < n; i++) if (((int) live[10 + 8 * i] & 0x800) != 0) me = 10 + 8 * i;
            /* the game's view: right and up on the screen are the field's x and z, turned by the script's angle */
            float cos = (float) Math.cos(live[1]), sin = (float) Math.sin(live[1]);
            boolean whole = mapWhole || me < 0;
            float l = 1e9f, r0 = -1e9f, b = 1e9f, t = -1e9f;
            for (int i = 0; i < 4; i++) {
                float x = (i & 1) == 0 ? areaX0 : areaX1, z = (i & 2) == 0 ? areaZ0 : areaZ1, sx = x * cos - z * sin, sz = x * sin + z * cos;
                l = Math.min(l, sx); r0 = Math.max(r0, sx); b = Math.min(b, sz); t = Math.max(t, sz);
            }
            float per = Math.min((glass.width() - 8 * u) / Math.max(1, r0 - l), (glass.height() - 8 * u) / Math.max(1, t - b));
            float mx = (l + r0) / 2, mz = (b + t) / 2;
            if (!whole) {   /* twice the game's own view; a small area no smaller than all of it would be */
                per = Math.max(per, 25.3f * u / Math.max(20, live[2]));
                mx = live[me + 1] * cos - live[me + 2] * sin;
                mz = live[me + 1] * sin + live[me + 2] * cos;
            }
            int save = c.save();
            c.clipRect(glass);
            line.setStrokeWidth(Math.max(1f, 0.18f * u));
            line.setColor(GRID);
            float cell = 82 * per;
            while (cell < 9 * u) cell *= 2;
            while (cell > 22 * u) cell /= 2;
            float ox = gx - mx * per, oy = gy + mz * per;   /* the lines stay with the field */
            for (float x = ox + (float) Math.ceil((glass.left - ox) / cell) * cell; x < glass.right; x += cell) c.drawLine(x, glass.top, x, glass.bottom, line);
            for (float y = oy + (float) Math.ceil((glass.top - oy) / cell) * cell; y < glass.bottom; y += cell) c.drawLine(glass.left, y, glass.right, y, line);
            /* the field's x and z to the screen */
            c.save();
            c.translate(gx, gy);
            c.scale(per, -per);
            c.translate(-mx, -mz);
            c.rotate((float) Math.toDegrees(live[1]));
            c.save();
            c.translate(pathsX, pathsZ);
            c.scale(1 / pathsPer, -1 / pathsPer);
            blit.setColor(PATHS);
            c.drawBitmap(paths, 0, 0, blit);
            c.restore();
            if (live[6] != 0) {   /* an area the game fills in as one walks: what was not seen stays covered */
                fill.setColor(GLASS);
                for (int i = 0; i < 4096; i++)
                    if ((fog[i >> 3] >> (i & 7) & 1) == 0) {
                        float x = live[7] + (i & 63) * 40, z = live[8] - (i >> 6) * 40;
                        c.drawRect(x - 0.5f, z - 40.5f, x + 40.5f, z + 0.5f, fill);
                    }
            }
            c.restore();
            float k = whole ? 1f : 1.35f, px = 0, py = 0;
            if (me >= 0) { spot(live[me + 1], live[me + 2], cos, sin, mx, mz, per); px = dot[0]; py = dot[1]; }
            for (int i = 0; i < n; i++) {
                int at = 10 + 8 * i, f = (int) live[at];
                if (at == me || (f & 0x2000) != 0) continue;
                mark(c, f, at, cos, sin, mx, mz, per, k, now);
            }
            for (int i = 0; i < n; i++) {
                int at = 10 + 8 * i;
                if (((int) live[at] & 0x2000) == 0 || at == me) continue;
                spot(live[at + 1], live[at + 2], cos, sin, mx, mz, per);
                float x = dot[0], y = dot[1], dx = x - px, dy = y - py, e = 3.2f * u * k, s = 1;
                if (me < 0 || Math.hypot(dx, dy) < 1) { dx = 0; dy = -1; }
                if (me >= 0) {   /* beyond the glass: at its edge, on the way there */
                    if (x < glass.left + e) s = Math.min(s, (px - glass.left - e) / (px - x));
                    if (x > glass.right - e) s = Math.min(s, (glass.right - e - px) / (x - px));
                    if (y < glass.top + e) s = Math.min(s, (py - glass.top - e) / (py - y));
                    if (y > glass.bottom - e) s = Math.min(s, (glass.bottom - e - py) / (y - py));
                    s = Math.max(0, s);
                    x = px + (x - px) * s; y = py + (y - py) * s;
                }
                /* the game's pulse: 16 steps at 30 a second, the ring growing from nothing, orange turning red */
                float p = now * 30 / 1000 % 16 / 15f;
                arrow(c, x, y, (float) Math.toDegrees(Math.atan2(dx, -dy)), Color.rgb((int) (204 - 10 * p), 96, (int) (32 + 50 * p)), 2.2f * u * k, 2.9f * u * k * p);
            }
            if (showChests) mapChests(c, cos, sin, mx, mz, per, k);
            /* a character's angle turns from the field's x towards its z */
            if (me >= 0) arrow(c, px, py, 90 - (float) Math.toDegrees(live[me + 3] + live[1]), MARKS[3], 2.3f * u * k, 2.9f * u * k);
            c.restoreToCount(save);
            if (showChests) chestInfo(c, whole);
        }

        /** Where a place of the field is on the screen, into dot. */
        private void spot(float x, float z, float cos, float sin, float mx, float mz, float per) {
            dot[0] = glass.centerX() + (x * cos - z * sin - mx) * per;
            dot[1] = glass.centerY() - (x * sin + z * cos - mz) * per;
        }

        /** The game's arrow in its ring; at 0 degrees it points up. */
        private void arrow(Canvas c, float x, float y, float deg, int col, float size, float ring) {
            c.save();
            c.translate(x, y);
            c.rotate(deg);
            shape.rewind();
            shape.moveTo(0, -size * 0.75f);
            shape.lineTo(size * 0.52f, size * 0.7f);
            shape.lineTo(-size * 0.52f, size * 0.7f);
            shape.close();
            fill.setColor(col);
            c.drawPath(shape, fill);
            c.restore();
            line.setStrokeWidth(0.34f * u);
            line.setColor(Color.rgb(238, 130, 238));
            c.drawCircle(x, y, ring, line);
        }

        private final float[] chest = new float[320], spots = new float[64];   /* the area's treasures, and where they are drawn */
        private int chests, chestAt = -1, chestOf = -1;                        /* the touched one, and the area it is in */
        private boolean chestOpen;                                              /* touched twice: what it holds shows */
        private static final int HAVE = Color.rgb(138, 144, 168), HAVE_DARK = Color.rgb(84, 90, 118), GIFT = Color.rgb(127, 214, 196);

        private boolean chestShown(int i) {
            float[] q = chest;
            int at = 10 * i;
            if (q[at + 2] == 2 && q[at + 3] == 0) return false;   /* a person who is not there now */
            if (live[6] == 0) return true;
            int col = (int) ((q[at] - live[7]) / 40), row = (int) ((live[8] - q[at + 1]) / 40), n = row * 64 + col;
            return col >= 0 && col < 64 && row >= 0 && row < 64 && (fog[n >> 3] >> (n & 7) & 1) != 0;   /* nor what was not seen yet */
        }

        private void mapChests(Canvas c, float cos, float sin, float mx, float mz, float per, float k) {
            chests = nativeMapChests(chest);
            if (chestOf != pathsOf) { chestOf = pathsOf; chestAt = -1; }
            if (chestAt >= chests) chestAt = -1;
            for (int i = 0; i < chests; i++) {
                spots[2 * i] = -1e6f;
                if (!chestShown(i)) continue;
                spot(chest[10 * i], chest[10 * i + 1], cos, sin, mx, mz, per);
                float x = spots[2 * i] = dot[0], y = spots[2 * i + 1] = dot[1];
                boolean all = chest[10 * i + 4] >= chest[10 * i + 5];
                if (i == chestAt) {
                    line.setStrokeWidth(0.34f * u);
                    line.setColor(Color.WHITE);
                    c.drawCircle(x, y, 3.3f * u * k, line);
                }
                if (chest[10 * i + 2] == 1) chestIcon(c, x, y, 0.12f * u * k, all); else personIcon(c, x, y, 0.12f * u * k, all);
            }
        }

        private void chestIcon(Canvas c, float x, float y, float s, boolean open) {
            int a = open ? HAVE : GOLD, d = open ? HAVE_DARK : Color.rgb(138, 90, 28);
            c.save();
            c.translate(x, y);
            c.scale(s, s);
            line.setStrokeWidth(2);
            line.setColor(Color.rgb(16, 20, 44));
            shape.rewind();
            if (open) { shape.moveTo(-15, -3); shape.lineTo(-13, -17); shape.lineTo(13, -17); shape.lineTo(15, -3); shape.close(); }
            else { r.set(-15, -15, 15, 1); shape.addRoundRect(r, 8, 8, Path.Direction.CW); }
            fill.setColor(open ? d : a);
            c.drawPath(shape, fill);
            c.drawPath(shape, line);
            fill.setColor(a);
            c.drawRect(-15, -2, 15, 13, fill);
            c.drawRect(-15, -2, 15, 13, line);
            fill.setColor(d);
            c.drawRect(-3.5f, -5, 3.5f, 4, fill);
            c.drawRect(-3.5f, -5, 3.5f, 4, line);
            c.restore();
        }

        private void personIcon(Canvas c, float x, float y, float s, boolean done) {
            c.save();
            c.translate(x, y);
            c.scale(s, s);
            line.setStrokeWidth(2);
            line.setColor(Color.rgb(16, 20, 44));
            fill.setColor(done ? HAVE : GIFT);
            shape.rewind();
            shape.moveTo(-12, 14);
            shape.quadTo(-12, 0, 0, 0);
            shape.quadTo(12, 0, 12, 14);
            shape.close();
            c.drawPath(shape, fill);
            c.drawPath(shape, line);
            c.drawCircle(0, -6, 7.5f, fill);
            c.drawCircle(0, -6, 7.5f, line);
            c.restore();
        }

        /** How many of the area's chests are open, in a corner; and the touched one, away from where it is. */
        private void chestInfo(Canvas c, boolean whole) {
            int all = 0, got = 0, people = 0;
            for (int i = 0; i < chests; i++) {
                if (spots[2 * i] < -1e5f) continue;
                if (chest[10 * i + 2] != 1) { if (chest[10 * i + 4] < chest[10 * i + 5]) people++; continue; }
                all++;
                if (chest[10 * i + 4] >= chest[10 * i + 5]) got++;
            }
            if (all + people == 0) return;
            boolean low = chestAt >= 0 && spots[2 * chestAt + 1] > glass.centerY();
            float row = 6 * u, w = all > 0 ? 30 * u : 27 * u, h = 1.6f * u + row * ((all > 0 ? 1 : 0) + (people > 0 ? 1 : 0));
            float x = glass.right - w - 1.6f * u, y = glass.top + 1.6f * u;
            if (chestAt < 0 || !low) y = whole ? y : glass.bottom - h - 1.6f * u;
            if (chestAt < 0) {
                plate(c, x, y, w, h, SILVER);
                float base = y + 0.8f * u + row * 0.68f;
                if (all > 0) {
                    chestIcon(c, x + 3.6f * u, base - 1.1f * u, 0.12f * u, got == all);
                    smallText(c, "Chests", x + 7 * u, base, 3.3f * u, TEXT);
                    right(c, got + " of " + all, x + w - 1.6f * u, base, 3.3f * u, got == all ? GAIN : GOLD);
                    base += row;
                }
                if (people > 0) {
                    personIcon(c, x + 3.6f * u, base - 1.1f * u, 0.12f * u, false);
                    smallText(c, "Has a gift", x + 7 * u, base, 3.3f * u, TEXT);
                }
                return;
            }
            int at = 10 * chestAt, had = (int) chest[at + 4], of = (int) chest[at + 5];
            boolean box = chest[at + 2] == 1, done = had >= of;
            w = glass.width() - 3.2f * u;
            h = 14.5f * u;
            x = glass.left + 1.6f * u;
            y = low ? glass.top + 1.6f * u : glass.bottom - h - 1.6f * u;
            plate(c, x, y, w, h, Color.WHITE);
            String s = box ? done ? "Chest, opened" : "Chest, not opened yet"
                    : done ? "You have the gift" : had > 0 ? "Someone with more gifts: " + had + " of up to " + of : "Someone with a gift for you";
            fitText(c, s, x + 2 * u, y + 5.8f * u, 3.8f * u, w - 4 * u, TEXT);
            if (!chestOpen && !done) { fitText(c, "Touch it again to see what it is", x + 2 * u, y + 11.2f * u, 3.3f * u, w - 4 * u, GOLD); return; }
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 4 && chest[at + 6 + i] >= 0; i++) {
                String one = menuData == null ? "" : menuData.treasure((int) chest[at + 6 + i]);
                if (!one.isEmpty()) b.append(b.length() > 0 ? " or " : "").append(one);
            }
            fitText(c, b.length() == 0 ? "Its contents are not known" : b.toString(), x + 2 * u, y + 11.2f * u, 3.5f * u, w - 4 * u, done ? SOFT : GOLD);
        }

        private void plate(Canvas c, float x, float y, float w, float h, int edge) {
            r.set(x, y, x + w, y + h);
            fill.setColor(Color.argb(236, 23, 20, 63));
            c.drawRoundRect(r, 1.1f * u, 1.1f * u, fill);
            line.setStrokeWidth(Math.max(1f, 0.2f * u));
            line.setColor(edge);
            c.drawRoundRect(r, 1.1f * u, 1.1f * u, line);
        }

        /** A touch on the map: a chest or person is chosen, then opened up; else the choice ends, or the view changes. */
        private void mapTouch(float x, float y) {
            int hit = -1;
            float best = 5.5f * u;
            for (int i = 0; showChests && i < chests; i++) {
                float d = (float) Math.hypot(spots[2 * i] - x, spots[2 * i + 1] - y);
                if (d < best) { best = d; hit = i; }
            }
            if (hit >= 0) { chestOpen = hit == chestAt && !chestOpen; chestAt = hit; }
            else if (chestAt >= 0) chestAt = -1;
            else mapWhole = !mapWhole;
        }

        /** One of the script's other markers: a square, triangle, diamond or a way out's line, maybe ringed or blinking. */
        private void mark(Canvas c, int f, int at, float cos, float sin, float mx, float mz, float per, float k, long now) {
            spot(live[at + 1], live[at + 2], cos, sin, mx, mz, per);
            float x = dot[0], y = dot[1], s = 1.5f * u * k;
            int col = MARKS[Math.min(MARKS.length - 1, f & 15)];
            if ((f & 0x1000) != 0) {
                float t = now % 1000 / 500f;
                col = Color.argb((int) (255 * (t < 1 ? t : 2 - t)), Color.red(col), Color.green(col), Color.blue(col));
            }
            fill.setColor(col);
            int kind = f & 0xF0300;
            if (kind == 0x100) c.drawRect(x - s * 0.8f, y - s * 0.8f, x + s * 0.8f, y + s * 0.8f, fill);
            else if (kind == 0x200 || kind == 0x20000) {
                c.save();
                c.translate(x, y);
                if (kind == 0x200) c.rotate(90 - (float) Math.toDegrees(live[at + 3] + live[1]));
                shape.rewind();
                shape.moveTo(0, -s);
                shape.lineTo(s * 0.8f, kind == 0x200 ? s : 0);
                if (kind == 0x20000) shape.lineTo(0, s);
                shape.lineTo(-s * 0.8f, kind == 0x200 ? s : 0);
                shape.close();
                c.drawPath(shape, fill);
                c.restore();
            } else if (kind == 0x10000) {
                spot(live[at + 4], live[at + 5], cos, sin, mx, mz, per);
                float x0 = dot[0], y0 = dot[1];
                spot(live[at + 6], live[at + 7], cos, sin, mx, mz, per);
                line.setStrokeWidth(0.5f * u * k);
                line.setColor(col);
                c.drawLine(x0, y0, dot[0], dot[1], line);
            }
            if ((f & 0x400) != 0) {
                line.setStrokeWidth(0.3f * u);
                line.setColor(MARKS[Math.min(MARKS.length - 1, f >> 4 & 15)]);
                c.drawCircle(x, y, 2.4f * u * k, line);
            }
        }

        /** The area's paths as one picture, made once an area: up to 2048 pixels, z upwards. */
        private void mapPaths(int serial) {
            pathsOf = serial;
            paths = null;
            float[] t = demo != null ? LayoutDemo.Play.mesh() : nativeMapMesh();
            if (t.length < 6) return;
            areaX0 = areaZ0 = 1e9f;
            areaX1 = areaZ1 = -1e9f;
            for (int i = 0; i < t.length; i += 2) {
                areaX0 = Math.min(areaX0, t[i]); areaX1 = Math.max(areaX1, t[i]);
                areaZ0 = Math.min(areaZ0, t[i + 1]); areaZ1 = Math.max(areaZ1, t[i + 1]);
            }
            float wide = Math.max(1, areaX1 - areaX0), high = Math.max(1, areaZ1 - areaZ0);
            pathsPer = Math.min(Math.max(25.3f * u / Math.max(20, live[2]), glass.width() / Math.max(wide, high)) * 1.2f, 2040 / Math.max(wide, high));
            pathsX = areaX0 - 3 / pathsPer;
            pathsZ = areaZ1 + 3 / pathsPer;
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap((int) (wide * pathsPer) + 7, (int) (high * pathsPer) + 7, android.graphics.Bitmap.Config.ALPHA_8);
            Canvas c = new Canvas(b);
            Path p = new Path();
            for (int i = 0; i + 5 < t.length; i += 6) {
                /* all wound one way: overlapping ones would cancel out */
                boolean flip = (t[i + 2] - t[i]) * (t[i + 5] - t[i + 1]) < (t[i + 4] - t[i]) * (t[i + 3] - t[i + 1]);
                for (int v = 0; v < 3; v++) {
                    int j = flip ? 4 - 2 * v : 2 * v;
                    float x = (t[i + j] - pathsX) * pathsPer, y = (pathsZ - t[i + j + 1]) * pathsPer;
                    if (v == 0) p.moveTo(x, y); else p.lineTo(x, y);
                }
                p.close();
                if (i % 1200 == 1194) { stamp(c, p); p.rewind(); }
            }
            stamp(c, p);
            paths = b;
        }

        /** Filled with a thin edge, so neighboring triangles leave no seams. */
        private void stamp(Canvas c, Path p) {
            Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
            q.setStyle(Paint.Style.FILL_AND_STROKE);
            q.setStrokeWidth(1.4f);
            p.setFillType(Path.FillType.WINDING);
            c.drawPath(p, q);
        }

        /** The 26 primers: a found one with its letter and what it means, a missing one by its number;
         *  where one is shows when it is touched, as some places give the story away. */
        private final RectF[] cheatBox = new RectF[2 + Cheats.ALL.length];
        { for (int i = 0; i < cheatBox.length; i++) cheatBox[i] = new RectF(); }

        /** Box 0 is Turbo, 1 its speed, then Cheats.ALL: what it stands at, as the game has it now. */
        private int cheatAt(int i) {
            if (i == 0) return nativeCheat(8) != 0 ? 1 : 0;
            if (i == 1) return nativeCheat(9) <= 2 ? 0 : 1;
            Cheats k = Cheats.ALL[i - 2];
            int v = nativeCheat(k.id);
            for (int j = 0; j < k.values.length; j++) if (k.values[j] == v) return j;
            return 0;
        }

        /** A touch: the next choice, in the game at once and kept for the next start (Turbo itself is not kept). */
        private void cheat(int i) {
            android.content.SharedPreferences prefs = getContext().getSharedPreferences(StartActivity.PREFS, Context.MODE_PRIVATE);
            int at = cheatAt(i);
            if (i == 0) nativeSetCheat(8, 1 - at);
            else if (i == 1) { nativeSetCheat(9, at == 0 ? 4 : 2); prefs.edit().putInt(StartActivity.TURBO_SPEED, at == 0 ? 4 : 2).apply(); }
            else {
                Cheats k = Cheats.ALL[i - 2];
                at = (at + 1) % k.values.length;
                nativeSetCheat(k.id, k.values[at]);
                k.set(prefs, at);
            }
        }

        private void cheatPage(Canvas c, float iw, float ph) {
            window(c, pad, pad, iw, ph, "CHEATS");
            right(c, "Touch to change", pad + iw - pad, pad + pad + 1.4f * u, 2.9f * u, SOFT);
            float x0 = 2 * pad, y0 = pad + pad + 3.8f * u, tw = (iw - 2 * pad + u) / 2, row = (pad + ph - 5.2f * u - y0) / 6;
            for (int i = 0; i < cheatBox.length; i++) {
                float x = x0 + i % 2 * tw, y = y0 + i / 2 * row;
                RectF b = cheatBox[i];
                b.set(x, y, x + tw - u, y + row - u);
                int at = cheatAt(i);
                boolean on = at != 0 && i != 1;
                fill.setColor(on ? Color.argb(210, 70, 78, 160) : Color.argb(130, 30, 34, 66));
                c.drawRoundRect(b, 1f * u, 1f * u, fill);
                line.setStrokeWidth(Math.max(1f, 0.2f * u));
                line.setColor(on ? GOLD : Color.argb(90, 176, 192, 228));
                c.drawRoundRect(b, 1f * u, 1f * u, line);
                float mid = b.centerY() + 1.4f * u;
                String value = i == 0 ? at == 1 ? "On" : "Off" : i == 1 ? at == 0 ? "2x" : "4x" : Cheats.ALL[i - 2].choices[at];
                smallText(c, i == 0 ? "Turbo" : i == 1 ? "Turbo speed" : Cheats.ALL[i - 2].name, x + 2 * u, mid, 4f * u, TEXT);
                right(c, value, b.right - 2 * u, mid, 4.2f * u, on ? GOLD : SOFT);
            }
            smallText(c, "Difficulty, AP and gil count from the next battle.", x0, pad + ph - 2f * u, 3f * u, SOFT);
        }

        private void primerPage(Canvas c, float iw, float ph) {
            int have = extra.optInt("pr"), n = Integer.bitCount(have & 0x3FFFFFF);
            window(c, pad, pad, iw, ph, "AL BHED PRIMERS");
            right(c, n + " of 26", pad + iw - pad, pad + pad + 1.6f * u, 3.2f * u, n == 26 ? GAIN : GOLD);
            float info = 19 * u, x0 = 2 * pad, y0 = pad + pad + 3.8f * u, tw = (iw - 2 * pad) / 7, row = (pad + ph - info - y0) / 4;
            small.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < 26; i++) {
                boolean got = (have >> i & 1) != 0;
                float x = x0 + i % 7 * tw, y = y0 + i / 7 * row, mid = y + (row - u) / 2;
                RectF b = books[i];
                b.set(x, y, x + tw - u, y + row - u);
                fill.setColor(got ? Color.argb(200, 58, 66, 142) : Color.argb(120, 30, 34, 66));
                c.drawRoundRect(b, 1f * u, 1f * u, fill);
                if (got || i == book) {
                    line.setStrokeWidth(Math.max(1f, (i == book ? 0.5f : 0.2f) * u));
                    line.setColor(i == book ? Color.WHITE : GOLD);
                    c.drawRoundRect(b, 1f * u, 1f * u, line);
                }
                float cx = b.centerX();
                if (got) {
                    smallText(c, String.valueOf((char) ('A' + i)), cx - 2.6f * u, mid + 2f * u, 5.6f * u, TEXT);
                    smallText(c, "= " + MEANS.charAt(i), cx + 2.6f * u, mid + 1.8f * u, 3.6f * u, GOLD);
                } else smallText(c, ROMAN[i], cx, mid + 1.4f * u, 3.8f * u, SOFT);
            }
            small.setTextAlign(Paint.Align.LEFT);
            float y = pad + ph - info, w = iw - 2 * pad;
            line.setStrokeWidth(Math.max(1f, 0.12f * u));
            line.setColor(Color.argb(90, 176, 192, 228));
            c.drawLine(x0, y, x0 + w, y, line);
            if (book < 0) {
                fitText(c, n == 26 ? "You have them all. Talk to Rin on the airship for a gift." : "Touch a primer to see where it is.", x0, y + 6.4f * u, 3.8f * u, w, n == 26 ? GAIN : SOFT);
                return;
            }
            boolean got = (have >> book & 1) != 0;
            smallText(c, "Primer " + ROMAN[book], x0, y + 5.4f * u, 4.2f * u, TEXT);
            right(c, got ? "Found" : "Not found yet", x0 + w, y + 5.4f * u, 3.4f * u, got ? GAIN : GOLD);
            fitText(c, BOOK_AT[book], x0, y + 10.6f * u, 3.6f * u, w, TEXT);
            String note = got ? null : book >= 18 && book <= 21 ? "Only the first time you are there: it can be lost for good."
                    : book == 0 || book == 2 || book == 4 || book == 13 ? "If you missed it, look in the Bikanel desert." : null;
            if (note != null) fitText(c, note, x0, y + 15.4f * u, 3.3f * u, w, book >= 18 ? Color.rgb(250, 160, 140) : SOFT);
        }

        private static final String[] STAT = { "Strength", "Defense", "Magic", "Magic Def.", "Agility", "Luck", "Evasion", "Accuracy" };
        private static final int[] STAT_BIT = { GridData.STR, GridData.DEF, GridData.MAG, GridData.MDEF, GridData.AGI, GridData.LUCK, GridData.EVA, GridData.ACC };

        private static int sphereColor(String sphere) {
            if (sphere == null) return Color.rgb(150, 156, 180);
            if (sphere.startsWith("Power")) return Color.rgb(226, 98, 92);
            if (sphere.startsWith("Mana")) return Color.rgb(150, 124, 240);
            if (sphere.startsWith("Speed")) return Color.rgb(96, 204, 150);
            if (sphere.startsWith("Fortune")) return Color.rgb(240, 212, 96);
            if (sphere.startsWith("Ability")) return Color.rgb(236, 176, 74);
            return Color.rgb(190, 190, 204);   /* the keys */
        }

        private int owned(String sphere) {
            for (int i = 0; i < spNames.size(); i++) if (spNames.get(i).equalsIgnoreCase(sphere)) return spCounts.get(i);
            return 0;
        }

        /** The Sphere Grid on the top screen: the node under the cursor (what it gives, whether
         *  it is activated, the sphere it takes and how many are in the bag), the character's
         *  stats with what the node would make of them, and the spheres in the bag. */
        private void gridScreen(Canvas c, int w, int h, long now) {
            GridData.Node n = gridData != null ? gridData.node(gContent) : null;
            String sphere = GridData.sphere(n);
            boolean activated = (gAct & (1 << gWho)) != 0;
            int col = sphereColor(sphere);
            float fade = Math.min(1f, (now - gNodeAt) / 160f);
            if (fade < 1) animating = true;

            // the node
            float iw = w - 2 * pad, ch = 21f * u, y = pad;
            window(c, pad, y, iw, ch, "NODE");
            float cx = pad + pad + 7.5f * u, cy = y + ch / 2 + 1.2f * u, rad = 6f * u;
            boolean hasArt = art != null && art.hasGrid();
            if (hasArt) art.band(c, cx + rad + 1.5f * u, y + 11.2f * u, iw * 0.62f, 4.6f * u, (int) (150 * fade));
            if (activated) {   /* a soft glow behind a lit node, as on the grid */
                fill.setColor(withAlpha(col, 0.22f * fade));
                c.drawCircle(cx, cy, rad * 1.3f, fill);
            }
            if (!(hasArt && n != null && art.node(c, n.icon, activated, cx, cy, rad * 2.3f, (int) (255 * fade)))) {
                fill.setColor(withAlpha(activated ? col : Color.rgb(60, 64, 90), fade));
                c.drawCircle(cx, cy, rad, fill);
                line.setStrokeWidth(Math.max(1f, 0.25f * u));
                line.setColor(withAlpha(activated ? Color.WHITE : col, fade));
                c.drawCircle(cx, cy, rad, line);
            }
            float tx = cx + rad + 3 * u;
            String title = n == null ? (gContent == 0xFF ? "No node" : "Node") : n.name;
            shadowText(c, title, tx, y + 9.2f * u, 4.8f * u, withAlpha(TEXT, fade));
            String what;
            if (n == null) what = "";
            else if ((n.mask & GridData.ABILITY) != 0) what = "Teaches the ability " + n.name + ".";
            else if ((n.mask & GridData.LOCK) != 0) what = "Opened with a Lv. " + n.lock + " Key Sphere.";
            else if (n.mask == 0) what = "Empty: an attribute sphere can fill it.";
            else what = "Raises " + statWord(n.mask) + " by " + n.amount + ".";
            smallText(c, what, tx, y + 13.8f * u, 2.8f * u, withAlpha(DIM, fade));
            String state = activated ? "Activated by " + gName : gHere == 1 ? gName + " is here"
                    : n != null && (n.mask & GridData.LOCK) != 0 ? "Blocking the way" : "Not activated";
            smallText(c, state, tx, y + 18f * u, 2.6f * u, withAlpha(activated ? GOLD : TEXT, fade));
            if (sphere != null && !activated) {
                int have = owned(sphere);
                text.setTextAlign(Paint.Align.RIGHT);
                shadowText(c, sphere, pad + iw - pad, y + 9.2f * u, 3.4f * u, withAlpha(col, fade));
                text.setTextSize(3.4f * u);
                if (art != null) art.sphere(c, sphere, pad + iw - pad - width(text, sphere) - 3f * u, y + 8f * u, 2.3f * u);
                shadowText(c, have == 0 ? "None in the bag" : have + " in the bag", pad + iw - pad, y + 14f * u, 2.8f * u,
                        withAlpha(have == 0 ? KO : TEXT, fade));
                text.setTextAlign(Paint.Align.LEFT);
            }

            // the character and the preview
            y += ch + pad;
            float lw = iw * 0.58f, lh = h - pad - y;
            window(c, pad, y, lw, lh, null);
            float px = pad + pad, py = y + pad;
            float pw = art != null ? art.portrait(c, gWho, px, py, 8f * u, 255) : 0;
            if (pw > 0) {
                r.set(px, py, px + pw, py + 8f * u);
                line.setStrokeWidth(Math.max(1f, 0.12f * u));
                line.setColor(SILVER);
                c.drawRect(r, line);
            }
            float nx = px + pw + 2 * gap;
            if (art != null && art.plate(c, nx, py - 0.4f * u, 27f * u, 5.6f * u)) {   /* the grid's gold name plate */
                text.setTextAlign(Paint.Align.CENTER);
                shadowText(c, gName, nx + 14.5f * u, py + 3.9f * u, 3.4f * u, TEXT);
                text.setTextAlign(Paint.Align.LEFT);
            } else shadowText(c, gName, nx, py + 4.2f * u, 4f * u, TEXT);
            float lw2 = art != null ? art.slv(c, nx + 1f * u, py + 5.4f * u, 2.9f * u) : 0;
            if (lw2 == 0) { smallText(c, "S.LV", nx, py + 7.6f * u, 2.3f * u, GOLD); lw2 = 4.5f * u; }
            shadowText(c, Integer.toString(gSlv), nx + 1f * u + lw2 + 1.5f * u, py + 7.9f * u, 3.2f * u, TEXT);
            float ry = py + 8f * u + 2 * pad, rowH = (y + lh - pad - ry) / 10f;
            int gain = n != null && !activated ? n.amount : 0;
            for (int i = 0; i < 10; i++) {
                String label = i == 0 ? "HP" : i == 1 ? "MP" : STAT[i - 2];
                int bit = i == 0 ? GridData.HP : i == 1 ? GridData.MP : STAT_BIT[i - 2];
                int v = i == 0 ? gHp : i == 1 ? gMp : gStats[i - 2];
                boolean hit = n != null && (n.mask & bit) != 0 && gain > 0;
                float base = ry + i * rowH + rowH * 0.7f;
                if (hit) {
                    r.set(pad + pad * 0.6f, ry + i * rowH, pad + lw - pad * 0.6f, ry + (i + 1) * rowH - 0.3f * u);
                    fill.setColor(withAlpha(col, 0.18f * fade));
                    c.drawRoundRect(r, 0.6f * u, 0.6f * u, fill);
                }
                smallText(c, label, px, base, 2.6f * u, hit ? col : i < 2 ? (i == 0 ? LABEL_HP : LABEL_MP) : DIM);
                float vx = pad + lw * 0.62f;
                text.setTextAlign(Paint.Align.RIGHT);
                shadowText(c, Integer.toString(v), vx, base, 3.2f * u, TEXT);
                if (hit) {
                    shadowText(c, Integer.toString(v + gain), pad + lw - pad, base, 3.2f * u, withAlpha(GOLD, fade));
                    text.setTextAlign(Paint.Align.LEFT);
                    smallText(c, "+" + gain, vx + 2 * gap, base, 2.4f * u, withAlpha(Color.rgb(140, 230, 160), fade));
                }
                text.setTextAlign(Paint.Align.LEFT);
            }

            // the spheres
            float sx = pad + lw + gap, sw = iw - lw - gap;
            window(c, sx, y, sw, lh, "SPHERES");
            float sy = y + pad + 2.4f * u;
            if (spNames.isEmpty()) smallText(c, "None", sx + pad, sy + 4 * u, 2.8f * u, DIM);
            int needAt = -1;   /* the sphere this node takes goes first, so a long list cannot hide it */
            for (int i = 0; sphere != null && !activated && i < spNames.size(); i++)
                if (spNames.get(i).equalsIgnoreCase(sphere)) needAt = i;
            for (int k = 0; k < spNames.size(); k++) {
                int i = needAt < 0 ? k : k == 0 ? needAt : k <= needAt ? k - 1 : k;
                String nm = spNames.get(i);
                boolean need = i == needAt;
                float rb = sy + k * 6f * u;
                if (rb + 6f * u > y + lh - pad) break;
                if (need) {
                    r.set(sx + pad * 0.6f, rb, sx + sw - pad * 0.6f, rb + 5.4f * u);
                    fill.setColor(withAlpha(sphereColor(nm), 0.22f));
                    c.drawRoundRect(r, 0.6f * u, 0.6f * u, fill);
                }
                if (art == null || !art.sphere(c, nm, sx + pad + 1.4f * u, rb + 2.7f * u, 2.1f * u)) {
                    fill.setColor(sphereColor(nm));
                    c.drawCircle(sx + pad + 1.4f * u, rb + 2.7f * u, 1.3f * u, fill);
                }
                smallText(c, nm.replace(" Sphere", ""), sx + pad + 5f * u, rb + 3.7f * u, 2.8f * u, need ? TEXT : DIM);
                text.setTextAlign(Paint.Align.RIGHT);
                shadowText(c, "\u00D7" + spCounts.get(i), sx + sw - pad, rb + 3.9f * u, 3.2f * u, TEXT);
                text.setTextAlign(Paint.Align.LEFT);
            }
        }

        private static String statWord(int mask) {
            if ((mask & GridData.HP) != 0) return "max HP";
            if ((mask & GridData.MP) != 0) return "max MP";
            for (int i = 0; i < STAT_BIT.length; i++) if ((mask & STAT_BIT[i]) != 0) return STAT[i];
            return "a stat";
        }

        private float partyWindow(Canvas c, float x, float y, float w, long now, float dt, List<Actor> party, String caption, float row) {
            float h = pad + 2.4f * u + Math.max(1, party.size()) * row + pad - 2 * gap;
            window(c, x, y, w, h, caption);
            float ix = x + pad, iw = w - 2 * pad, ry = y + pad + 2.4f * u;
            float nameW = iw * 0.30f, hpX = ix + nameW + 2 * gap, hpW = iw * 0.40f, mpX = hpX + hpW + 2 * gap, mpW = ix + iw - mpX;
            for (int i = 0; i < party.size(); i++) {
                Actor a = party.get(i);
                step(a, dt);
                float base = ry + 3.6f * u;
                float pw = art != null ? art.portrait(c, a.slot, ix, ry, row - 2 * gap, a.hp == 0 ? 110 : 255) : 0;
                if (pw > 0) {   /* the portrait framed like the game's: a thin silver line */
                    r.set(ix, ry, ix + pw, ry + row - 2 * gap);
                    line.setStrokeWidth(Math.max(1f, 0.12f * u));
                    line.setColor(SILVER);
                    c.drawRect(r, line);
                    pw += 1.5f * gap;
                }
                float nx = ix + pw, nw = nameW - pw;
                shadowText(c, a.name, nx, base, 3.7f * u, a.hp == 0 ? DIM : TEXT);
                // HP: label, number, max
                smallText(c, "HP", hpX, base, 2.3f * u, LABEL_HP);
                text.setTextAlign(Paint.Align.RIGHT);
                shadowText(c, Integer.toString(Math.round(a.shownHp)), hpX + hpW * 0.62f, base, 3.7f * u, hpColor(a));
                text.setTextAlign(Paint.Align.LEFT);
                smallText(c, "/ " + a.mhp, hpX + hpW * 0.62f + gap, base, 2.3f * u, DIM);
                smallText(c, "MP", mpX, base, 2.3f * u, LABEL_MP);
                text.setTextAlign(Paint.Align.RIGHT);
                shadowText(c, Integer.toString(a.mp), mpX + mpW, base, 3.7f * u, TEXT);
                text.setTextAlign(Paint.Align.LEFT);
                float by = base + gap * 1.2f;
                float hf = a.mhp > 0 ? a.shownHp / a.mhp : 0, tf = a.mhp > 0 ? a.trailHp / a.mhp : 0;
                bar(c, hpX, by, hpW, 1f * u, hf, tf, a.hp * 4 < a.mhp ? LOW : Color.rgb(118, 214, 150), 0);
                bar(c, mpX, by, mpW, 1f * u, a.mmp > 0 ? (float) a.mp / a.mmp : 0, 0, Color.rgb(132, 150, 240), 0);
                if (preview) {   /* the Items screen: what the item under the cursor would give, over the bars */
                    int hg = a.hp == 0 ? (fxRevive ? 1 : 0) : fxFullHp ? a.mhp - a.hp : Math.min(fxHp, a.mhp - a.hp);
                    int mg = a.hp == 0 ? 0 : fxFullMp ? a.mmp - a.mp : Math.min(fxMp, a.mmp - a.mp);
                    float glow = 0.55f + 0.45f * (float) Math.sin(still(now) / 260.0);
                    if (hg > 0 && a.mhp > 0) {
                        r.set(hpX + hpW * Math.min(1f, a.hp / (float) a.mhp), by, hpX + hpW * Math.min(1f, (a.hp + hg) / (float) a.mhp), by + 1f * u);
                        fill.setColor(withAlpha(Color.rgb(190, 255, 205), glow));
                        c.drawRoundRect(r, 0.5f * u, 0.5f * u, fill);
                    }
                    if (mg > 0 && a.mmp > 0) {
                        r.set(mpX + mpW * Math.min(1f, a.mp / (float) a.mmp), by, mpX + mpW * Math.min(1f, (a.mp + mg) / (float) a.mmp), by + 1f * u);
                        fill.setColor(withAlpha(Color.rgb(200, 210, 255), glow));
                        c.drawRoundRect(r, 0.5f * u, 0.5f * u, fill);
                    }
                    String note = a.hp == 0 ? (fxRevive ? "Revive" : null)
                            : hg > 0 ? "+" + hg + " HP" : mg > 0 ? "+" + mg + " MP"
                            : (fxHp > 0 || fxFullHp || fxMp > 0 || fxFullMp) ? "Full" : null;
                    if (note != null) {
                        text.setTextAlign(Paint.Align.RIGHT);
                        shadowText(c, note, hpX + hpW, by + 4.4f * u, 2.8f * u, note.equals("Full") ? DIM : GOLD);   /* under the HP bar */
                        text.setTextAlign(Paint.Align.LEFT);
                    }
                }
                // Overdrive under the name: pulsing as it charges, faster as it fills; full, a gleam
                float of = a.odm > 0 ? Math.min(1, a.shownOd / a.odm) : 0;
                boolean full = a.odm > 0 && a.od >= a.odm;
                if (a.odm > 0) {   /* live: it pulses all the time */
                    final float ox = nx, oy = by, ow = nw, ofr = of;
                    final boolean ofull = full;
                    live((lc, t) -> overdrive(lc, ox, oy, ow, ofr, ofull, t));
                }
                statuses(c, a, hpX, by + 1f * u + gap, ix + iw - hpX, 2.6f * u);
                final String pk = a.key;
                final float px = hpX + hpW * 0.4f, py = ry + u;
                live((lc, t) -> pops(lc, pk, px, py, t));
                ry += row;
            }
            if (party.isEmpty()) smallText(c, "-", ix, ry + 3 * u, 3 * u, DIM);
            return y + h;
        }

        /** The overdrive bar under a name: pulsing as it charges, faster as it fills; full, a gleam. */
        private void overdrive(Canvas c, float nx, float by, float nw, float of, boolean full, long now) {
            float pulse = full ? 0.6f + 0.4f * (float) Math.sin(still(now) / 150.0) : of * (0.5f + 0.5f * (float) Math.sin(still(now) / (500.0 - 300 * of)));
            bar(c, nx, by, nw, 1f * u, of, 0, full ? GOLD : Color.rgb(236, 150, 50), pulse);
            if (full && !calm) {
                float p = (now % 1300) / 1300f, gx = nx + (p * 1.4f - 0.2f) * nw;
                place.setScale(nw * 0.12f, 1);
                place.postTranslate(gx, 0);
                gleam.setLocalMatrix(place);
                fill.setColor(Color.BLACK);   /* a shader is drawn at the paint's alpha: opaque */
                fill.setShader(gleam);
                r.set(nx, by, nx + nw, by + 1f * u);
                c.drawRoundRect(r, 0.5f * u, 0.5f * u, fill);
                fill.setShader(null);
            }
        }

        /** A live draw of an enemy's row fades with the row once the enemy is gone (enemyWindow). */
        private void fadedRow(Canvas c, Actor a, float l, float t, float rt, float b, long now, Live body) {
            int fade = a.goneAt == 0 ? 255 : (int) (255 * Math.max(0, Math.min(1, 1 - (now - a.goneAt - 800) / 800f)));
            if (fade <= 0) return;
            int save = fade < 255 ? c.saveLayerAlpha(l, t, rt, b, fade) : -1;
            body.draw(c, now);
            if (save >= 0) c.restoreToCount(save);
        }

        // ------------------------------------------------------------------ enemies

        private void enemyWindow(Canvas c, float x, float y, float w, float h, long now, float dt) {
            window(c, x, y, w, h, "ENEMIES");
            int n = Math.min(enemies.size(), rows.length);
            for (RectF k : rows) k.setEmpty();
            for (RectF k : cardTabs) k.setEmpty();
            if (n == 0) return;
            Actor sel = enemies.get(Math.min(selected, n - 1));
            int cols = n > 4 ? 2 : 1, lines = (n + cols - 1) / cols;
            float top = y + pad + 2.4f * u, cw = (w - 2 * pad - (cols - 1) * gap) / cols;
            /* the species info takes what the rows leave; the rows shrink only when it would
               fall below its smallest */
            float info = Math.max(19 * u, h - (top - y) - pad - gap - lines * 8.6f * u);
            float rh = Math.min(8.6f * u, (h - (top - y) - info - pad - gap) / lines);
            for (int i = 0; i < n; i++) {
                float rx = x + pad + (i % cols) * (cw + gap), ry = top + (i / cols) * rh;
                rows[i].set(rx, ry, rx + cw, ry + rh - gap);
                Actor a = enemies.get(i);
                step(a, dt);
                int fade = a.goneAt == 0 ? 255 : (int) (255 * Math.max(0, Math.min(1, 1 - (now - a.goneAt - 800) / 800f)));
                if (a.goneAt != 0) animating = true;
                int save = fade < 255 ? c.saveLayerAlpha(rows[i].left - 3 * u, rows[i].top - 6 * u, rows[i].right, rows[i].bottom, fade) : -1;
                enemyRow(c, a, i, rows[i], now, i == selected, a.name.equals(sel.name));
                if (save >= 0) c.restoreToCount(save);
            }
            species(c, sel, x + pad, top + lines * rh, w - 2 * pad, info, now);
        }

        /** The coming turns, top first, as the game's own counters give them: everyone's counter
         *  falls together and whoever reaches 0 acts, then starts again from its step. So the
         *  next turns are each one's counter, then counter + step, + 2 steps ... in order (ties
         *  to the party, then by slot, as the game took them). Party by portrait, enemies by
         *  their letter; the tapped enemy's turns lit like its row. */
        /** The game's own turn list, as its CTB window has it (the highlighted command's
         *  preview included): who (party slot, or 20 + the enemy's slot), ticks from now. */
        private final int[] qWho = new int[32], qTicks = new int[32];
        private int qn;
        private boolean qPreview;

        private Actor queued(int who) {
            List<Actor> from = who >= 20 ? enemies : party;
            int slot = who >= 20 ? who - 20 : who;
            for (Actor a : from) if (a.slot == slot && a.goneAt == 0) return a;
            return null;
        }

        private void turnWindow(Canvas c, float x, float y, float w, float h, long now) {
            window(c, x, y, w, h, "TURN");
            if (qn > 0) { gameTurns(c, x, y, w, h, now); return; }
            List<Actor> who = new ArrayList<>();
            for (Actor a : party) if (a.hp > 0 && a.cb > 0) who.add(a);
            for (Actor a : enemies) if (a.goneAt == 0 && a.hp > 0 && a.cb > 0) who.add(a);
            if (who.isEmpty()) return;
            Actor sel = enemies.isEmpty() ? null : enemies.get(Math.min(selected, enemies.size() - 1));
            float top = y + pad + 2.4f * u, ch = 7.4f * u, bx = x + 1.6f * u, bw = w - 3.2f * u;
            int n = Math.max(0, (int) ((y + h - pad - top) / ch));
            int[] k = new int[who.size()];
            for (int i = 0; i < n; i++) {
                int best = 0;
                long bt = Long.MAX_VALUE;
                for (int j = 0; j < who.size(); j++) {
                    Actor a = who.get(j);
                    long t = a.ctb + (long) k[j] * a.cb;
                    if (t < bt) { bt = t; best = j; }
                }
                k[best]++;
                Actor a = who.get(best);
                boolean enemy = enemies.contains(a);
                float cy = top + i * ch, bh = ch - gap;
                r.set(bx, cy, bx + bw, cy + bh);
                fill.setColor(i == 0 ? Color.argb(70, 255, 214, 120) : enemy && a == sel ? Color.argb(90, 120, 130, 220) : Color.argb(26, 120, 130, 220));
                c.drawRoundRect(r, 0.8f * u, 0.8f * u, fill);
                if (i == 0) {
                    line.setStrokeWidth(Math.max(1f, 0.15f * u));
                    line.setColor(Color.argb(200, 255, 214, 120));
                    c.drawRoundRect(r, 0.8f * u, 0.8f * u, line);
                }
                float ih = bh - 1.6f * u, mid = cy + bh / 2;
                if (!enemy) {
                    float pw = art != null ? ih * 120f / 78f : 0;
                    if (pw > 0) {
                        float px = bx + (bw - pw) / 2;
                        art.portrait(c, a.slot, px, mid - ih / 2, ih, 255);
                        r.set(px, mid - ih / 2, px + pw, mid + ih / 2);
                        line.setStrokeWidth(Math.max(1f, 0.12f * u));
                        line.setColor(SILVER);
                        c.drawRect(r, line);
                    } else {
                        text.setTextAlign(Paint.Align.CENTER);
                        shadowText(c, a.name.length() > 5 ? a.name.substring(0, 5) : a.name, bx + bw / 2, mid + 1.2f * u, 3f * u, TEXT);
                        text.setTextAlign(Paint.Align.LEFT);
                    }
                } else if (art == null || !art.letter(c, a.slot, bx + bw / 2, mid, ih * 0.95f)) {
                    marker(c, a.slot, bx + (bw - ih * 0.8f) / 2, mid - ih * 0.4f, ih * 0.8f);
                }
                if (i == 0 && art != null) art.pointer(c, bx - 0.2f * u, mid, Math.min(3f * u, bh * 0.6f));
            }
        }

        /** The turn list as the game gives it: the same boxes as turnWindow's own reckoning. */
        private void gameTurns(Canvas c, float x, float y, float w, float h, long now) {
            Actor sel = enemies.isEmpty() ? null : enemies.get(Math.min(selected, enemies.size() - 1));
            float top = y + pad + 2.4f * u, ch = 7.4f * u, bx = x + 1.6f * u, bw = w - 3.2f * u;
            int n = Math.max(0, (int) ((y + h - pad - top) / ch)), shown = 0;
            for (int i = 0; i < qn && shown < n; i++) {
                Actor a = queued(qWho[i]);
                if (a == null) continue;
                turnBox(c, a, shown, enemies.contains(a), a == sel, top + shown * ch, ch, bx, bw);
                shown++;
            }
        }

        /** One box of the turn list: a portrait for the party, a letter for an enemy; the first lit. */
        private void turnBox(Canvas c, Actor a, int i, boolean enemy, boolean lit, float cy, float ch, float bx, float bw) {
            float bh = ch - gap;
            r.set(bx, cy, bx + bw, cy + bh);
            fill.setColor(i == 0 ? Color.argb(70, 255, 214, 120) : enemy && lit ? Color.argb(90, 120, 130, 220) : Color.argb(26, 120, 130, 220));
            c.drawRoundRect(r, 0.8f * u, 0.8f * u, fill);
            if (i == 0) {
                line.setStrokeWidth(Math.max(1f, 0.15f * u));
                line.setColor(Color.argb(200, 255, 214, 120));
                c.drawRoundRect(r, 0.8f * u, 0.8f * u, line);
            }
            float ih = bh - 1.6f * u, mid = cy + bh / 2;
            if (!enemy) {
                float pw = art != null ? ih * 120f / 78f : 0;
                if (pw > 0) {
                    float px = bx + (bw - pw) / 2;
                    art.portrait(c, a.slot, px, mid - ih / 2, ih, 255);
                    r.set(px, mid - ih / 2, px + pw, mid + ih / 2);
                    line.setStrokeWidth(Math.max(1f, 0.12f * u));
                    line.setColor(SILVER);
                    c.drawRect(r, line);
                } else {
                    text.setTextAlign(Paint.Align.CENTER);
                    shadowText(c, a.name.length() > 5 ? a.name.substring(0, 5) : a.name, bx + bw / 2, mid + 1.2f * u, 3f * u, TEXT);
                    text.setTextAlign(Paint.Align.LEFT);
                }
            } else if (art == null || !art.letter(c, a.slot, bx + bw / 2, mid, ih * 0.95f)) {
                marker(c, a.slot, bx + (bw - ih * 0.8f) / 2, mid - ih * 0.4f, ih * 0.8f);
            }
            if (i == 0 && art != null) art.pointer(c, bx - 0.2f * u, mid, Math.min(3f * u, bh * 0.6f));
        }

        private void marker(Canvas c, int idx, float bx, float by, float bs) {
            r.set(bx, by, bx + bs, by + bs);
            fill.setColor(Color.rgb(170, 34, 40));
            c.drawRoundRect(r, 0.5f * u, 0.5f * u, fill);
            line.setStrokeWidth(Math.max(1f, 0.15f * u));
            line.setColor(Color.argb(200, 255, 200, 200));
            c.drawRoundRect(r, 0.5f * u, 0.5f * u, line);
            text.setTextAlign(Paint.Align.CENTER);
            shadowText(c, Character.toString((char) ('A' + idx)), bx + bs / 2, by + bs * 0.76f, bs * 0.72f, TEXT);
            text.setTextAlign(Paint.Align.LEFT);
        }

        /** One enemy: letter, name, statuses, HP. The selected one has a light outline and the
         *  game's gold pointer; others of its species a faint fill. */
        private void enemyRow(Canvas c, Actor a, int idx, RectF row, long now, boolean sel, boolean kin) {
            float x = row.left, y = row.top, w = row.width(), h = row.height();
            r.set(row);
            fill.setColor(sel ? Color.argb(90, 120, 130, 220) : kin ? Color.argb(46, 120, 130, 220) : Color.argb(26, 120, 130, 220));
            c.drawRoundRect(r, 0.8f * u, 0.8f * u, fill);
            float bs = Math.min(3.8f * u, h - 2 * gap);
            final float fl = row.left - 3 * u, ft = row.top - 6 * u, fr = row.right, fb = row.bottom;
            if (sel) {
                float t = Math.min(1f, (now - selectedAt) / 200f);
                if (t < 1) animating = true;
                line.setStrokeWidth(Math.max(1f, 0.18f * u));
                line.setColor(withAlpha(Color.rgb(220, 230, 255), 0.4f + 0.4f * t));
                c.drawRoundRect(r, 0.8f * u, 0.8f * u, line);
                /* live: the pointer bobs; the letter is drawn over it, so it goes live with it */
                final Actor fa = a;
                live((lc, tn) -> fadedRow(lc, fa, fl, ft, fr, fb, tn, (c2, t2) -> {
                    float tip = x + 2.6f * u + (float) Math.sin(still(t2) / 180.0) * 0.35f * u;
                    if (art != null) art.pointer(c2, tip, y + h / 2, Math.min(3.2f * u, h * 0.8f));
                    else pointer(c2, tip - 2.2f * u, y + h / 2);
                    if (art == null || !art.letter(c2, fa.slot, x + 3 * u + bs / 2, y + h / 2, bs * 1.1f))
                        marker(c2, fa.slot, x + 3 * u, y + (h - bs) / 2, bs);
                }));
            } else if (art == null || !art.letter(c, a.slot, x + 3 * u + bs / 2, y + h / 2, bs * 1.1f))
                marker(c, a.slot, x + 3 * u, y + (h - bs) / 2, bs);
            float tx = x + 3 * u + bs + 1.4f * u, right = x + w - 1.4f * u;
            float size = Math.min(3.3f * u, h * 0.42f), base = y + size + 0.5f * u;
            shadowText(c, a.name, tx, base, size, a.hp == 0 ? DIM : TEXT);
            text.setTextSize(size);
            float nameEnd = tx + width(text, a.name) + 1.4f * u;
            boolean seen = hpSeen(a);
            String hp = seen ? Math.round(a.shownHp) + " / " + a.mhp : "HP ???";
            text.setTextAlign(Paint.Align.RIGHT);
            shadowText(c, hp, right, base, size * 0.82f, seen ? hpColor(a) : DIM);
            text.setTextSize(size * 0.82f);
            float hpStart = right - width(text, hp) - 1.4f * u;
            text.setTextAlign(Paint.Align.LEFT);
            statuses(c, a, nameEnd, base - size * 0.82f, hpStart - nameEnd, size * 0.86f);
            float hf = a.mhp > 0 ? a.shownHp / a.mhp : 0, tf = a.mhp > 0 ? a.trailHp / a.mhp : 0;
            bar(c, tx, y + h - gap - 0.9f * u, right - tx, 0.9f * u, seen ? hf : 0, seen ? tf : 0, Color.rgb(236, 110, 96), 0);
            final Actor pa = a;
            final float px = (tx + right) / 2, py = y + 1.5f * u;
            live((lc, tn) -> fadedRow(lc, pa, fl, ft, fr, fb, tn, (c2, t2) -> pops(c2, pa.key, px, py, t2)));
        }

        /** The game's pointing hand, as a small gold arrow. */
        private void pointer(Canvas c, float x, float cy) {
            path.reset();
            path.moveTo(x, cy - 1.3f * u);
            path.lineTo(x + 2f * u, cy);
            path.lineTo(x, cy + 1.3f * u);
            path.close();
            fill.setColor(GOLD);
            c.drawPath(path, fill);
        }

        /** The selected enemy's species on a card of its own: name, its elements as the game's
         *  orbs each with a word under it, then (Reveal all) steal, drops and rewards as a
         *  table. Scaled to the room it has; once, however many of them there are. */
        private void species(Canvas c, Actor a, float x, float y, float w, float h, long now) {
            float k = Math.min(1.5f, h / (28 * u)), ku = k * u, ip = 1.8f * ku;
            float ch = Math.min(h, 28 * ku);
            r.set(x, y, x + w, y + ch);
            fill.setColor(Color.argb(70, 6, 10, 34));
            c.drawRoundRect(r, u, u, fill);
            line.setStrokeWidth(Math.max(1f, 0.12f * u));
            line.setColor(Color.argb(70, 176, 192, 228));
            c.drawRoundRect(r, u, u, line);
            int count = 0;
            for (Actor e : enemies) if (e.name.equals(a.name) && e.goneAt == 0) count++;
            float lx = x + ip, rx = x + w - ip;
            float base = y + ip + 3.2f * ku;
            shadowText(c, a.name, lx, base, 3.2f * ku, TEXT);
            boolean status = cardTabs(c, rx, y + 0.7f * ku, 4.6f * ku);
            if (count > 1) {
                text.setTextSize(3.2f * ku);
                smallText(c, "\u00D7" + count, lx + width(text, a.name) + 1.2f * ku, base, 2.4f * ku, DIM);
            }
            line.setColor(Color.argb(60, 176, 192, 228));
            c.drawLine(lx, base + 1.2f * ku, rx, base + 1.2f * ku, line);
            if (status) {
                statusRows(c, a, lx, base + 2.2f * ku, rx - lx, y + ch - base - 3.2f * ku, 3 * ku);
                return;
            }
            float iconR = 2.3f * ku, iy = base + 2.6f * ku + iconR, step = 9.5f * ku;
            if (speciesSeen(a.name)) {
                for (int e = 0; e < 5; e++) {
                    String how = how(a, e);
                    float cx = lx + step / 2 + e * step - 1.2f * ku;
                    if ("weak".equals(how)) {   /* live: its glow pulses (the whole symbol, which is drawn over it) */
                        final int fe = e;
                        final float ecx = cx, ecy = iy, er = iconR;
                        live((lc, tn) -> element(lc, fe, "weak", ecx, ecy, er, tn));
                    } else element(c, e, how, cx, iy, iconR, now);
                    String word = how == null ? ELEMENT_NAME[e] : Character.toUpperCase(how.charAt(0)) + how.substring(1);
                    int col = how == null ? withAlpha(DIM, 0.75f) : "weak".equals(how) ? GOLD
                            : "absorb".equals(how) ? Color.rgb(120, 220, 150) : "null".equals(how) ? TEXT : Color.rgb(176, 190, 230);
                    small.setTextAlign(Paint.Align.CENTER);   /* element() leaves it LEFT */
                    smallText(c, word, cx, iy + iconR + 2.4f * ku, 1.9f * ku, col);
                    small.setTextAlign(Paint.Align.LEFT);
                }
            } else smallText(c, "Elements show with Sensor or Scan.", lx, iy + 0.8f * ku, 2.3f * ku, DIM);
            float ly = iy + iconR + 2.4f * ku + 4.4f * ku;
            infoScale = k;
            if (revealAll) {
                float col2 = lx + (rx - lx) / 2;
                String common = item(a.st[0]), rare = item(a.st[2]);
                labelled(c, "Steal", common == null ? null : common + " \u00D7" + a.st[1], lx, ly);
                labelled(c, "Rare", rare == null ? null : rare + " \u00D7" + a.st[3], col2, ly);
                ly += 3.4f * ku;
                String[] d = drops(a);
                labelled(c, "Drop", d[0], lx, ly);
                labelled(c, "Rare", d[1], col2, ly);
                ly += 3.4f * ku;
                labelled(c, "AP", a.ap + "   (overkill " + a.apo + ")", lx, ly);
                labelled(c, "Gil", Integer.toString(a.gil), col2, ly);
            } else smallText(c, "Steal, drops and rewards: Enemy info \"Reveal all\" in Options.", lx, ly, 2.2f * ku, DIM);
        }

        private float infoScale = 1;
        /** A label and its value, the label in the menus' blue; nothing as a dim dash. */
        private void labelled(Canvas c, String what, String value, float x, float y) {
            float k = infoScale;
            smallText(c, what, x, y, 2.3f * k * u, Color.rgb(150, 196, 250));
            smallText(c, value == null ? "\u2014" : value, x + 7.2f * k * u, y, 2.3f * k * u, value == null ? DIM : TEXT);
        }

        static String how(Actor a, int e) {
            return (a.el[0] & (1 << e)) != 0 ? "absorb" : (a.el[1] & (1 << e)) != 0 ? "null"
                    : (a.el[2] & (1 << e)) != 0 ? "resist" : (a.el[3] & (1 << e)) != 0 ? "weak" : null;
        }

        // ------------------------------------------------------------------ the Spotlight layout

        /** The enemy slots in the order they came into this battle. Each keeps its card's place to the
         *  battle's end, so the cards never move or grow when one is defeated. */
        private final List<Integer> places = new ArrayList<>();

        /** The enemies alone: a card for each on the left, the chosen one's weakness, items and
         *  statuses large on the right. */
        private void spotlight(Canvas c, int w, int h, long now, float dt) {
            for (RectF k : rows) k.setEmpty();
            for (RectF k : cardTabs) k.setEmpty();
            int n = Math.min(enemies.size(), rows.length);
            for (int i = 0; i < n; i++) if (!places.contains(enemies.get(i).slot)) places.add(enemies.get(i).slot);
            float top = pad, full = h - 2 * pad, lw = Math.min(36 * u, w * 0.34f), cg = 1.4f * u;
            int count = Math.max(3, places.size());
            float ch = (full - (count - 1) * cg) / count;
            for (int i = 0; i < n; i++) {
                Actor a = enemies.get(i);
                float y = top + places.indexOf(a.slot) * (ch + cg);
                rows[i].set(pad, y, pad + lw, y + ch);
                step(a, dt);
                if (a.goneAt != 0) animating = true;
                final RectF row = rows[i];
                final boolean sel = i == selected;
                fadedRow(c, a, row.left - 2 * u, row.top - 6 * u, row.right + 2 * u, row.bottom + 2 * u, now, (c2, t2) -> spotCard(c2, a, row, sel));
            }
            float x = pad + lw + pad;
            trimmed(c, x, top, w - pad - x, full);
            if (n > 0) spotDetails(c, enemies.get(Math.min(selected, n - 1)), x, top, w - pad - x, full, now);
        }

        /** A window with the gold rim. */
        private void trimmed(Canvas c, float x, float y, float w, float h) {
            window(c, x, y, w, h, null);
            r.set(x, y, x + w, y + h);
            line.setStrokeWidth(Math.max(1f, 0.25f * u));
            line.setColor(Color.rgb(201, 162, 78));
            c.drawRoundRect(r, 1.2f * u, 1.2f * u, line);
        }

        /** One enemy's card: its letter, name, HP; the statuses of those not chosen, where there is room. */
        private void spotCard(Canvas c, Actor a, RectF at, boolean sel) {
            float x = at.left, y = at.top, w = at.width(), h = at.height(), in = 1.6f * u;
            if (sel) {   /* a soft gold glow around it */
                for (int i = 3; i > 0; i--) {
                    r.set(at);
                    line.setStrokeWidth(i * 0.7f * u);
                    line.setColor(Color.argb(46, 255, 200, 74));
                    c.drawRoundRect(r, 1.2f * u, 1.2f * u, line);
                }
                trimmed(c, x, y, w, h);
                r.set(at);
                fill.setColor(Color.argb(110, 92, 112, 220));
                c.drawRoundRect(r, 1.2f * u, 1.2f * u, fill);
                line.setStrokeWidth(Math.max(1f, 0.3f * u));
                line.setColor(Color.rgb(255, 224, 138));
                c.drawRoundRect(r, 1.2f * u, 1.2f * u, line);
            } else window(c, x, y, w, h, null);
            float k = Math.min(1f, (h - 2 * gap) / (11.4f * u)), block = 11.4f * u * k;   /* two lines and the bar */
            boolean chips = h > block + 7.5f * u;
            float ty = y + (h - block - (chips ? 5.5f * u : 0)) / 2, ls = 6.4f * u * k;
            if (art == null || !art.letter(c, a.slot, x + in + ls / 2, ty + 3.7f * u * k, ls)) marker(c, a.slot, x + in, ty + 0.5f * u * k, ls);
            float tx = x + in + ls + 1.4f * u, tw = x + w - in - tx;
            text.setTextSize(3.4f * u * k);
            float nw = width(text, a.name);
            shadowText(c, a.name, tx, ty + 3.2f * u * k, 3.4f * u * k * Math.min(1, tw / nw), a.hp == 0 ? DIM : TEXT);
            boolean seen = hpSeen(a);
            String hp = seen ? Integer.toString(Math.round(a.shownHp)) : "HP ???", of = seen ? " / " + a.mhp : "";
            float hs = 3.8f * u * k, os = 2.7f * u * k;
            text.setTextSize(hs);
            float hw = width(text, hp);
            text.setTextSize(os);
            float fit = Math.min(1, tw / (hw + width(text, of))), hy = ty + 7.5f * u * k;
            shadowText(c, hp, tx, hy, hs * fit, seen ? hpColor(a) : DIM);
            if (seen) shadowText(c, of, tx + hw * fit, hy, os * fit, SOFT);
            float bh = 1.7f * u * k, by = ty + block - bh;
            bar(c, x + in, by, w - 2 * in, bh, seen && a.mhp > 0 ? a.shownHp / a.mhp : 0, seen && a.mhp > 0 ? a.trailHp / a.mhp : 0, Color.rgb(236, 110, 96), 0);
            if (chips && !sel) statuses(c, a, x + in, by + bh + 1.6f * u, w - 2 * in, 3.6f * u);
            final float px = x + w * 0.72f, py = chips ? ty - 0.4f * u : hy;   /* above the name where there is room: beside the HP it read as part of it */
            live((lc, tn) -> fadedRow(lc, a, x, y - 6 * u, x + w, y + h, tn, (c2, t2) -> pops(c2, a.key, px, py, t2)));
        }

        /** The chosen enemy: what it is weak to on a panel in that element's colour, how it takes the
         *  others, its items, its statuses, what it gives. Every part keeps its place. */
        private void spotDetails(Canvas c, Actor a, float x0, float y0, float w0, float h0, long now) {
            final float k = Math.min(u, Math.min(h0 / 95f, w0 / 72f));
            float x = x0 + 2.6f * k, w = w0 - 5.2f * k, y = y0 + 2 * k;
            int count = 0;
            for (Actor e : enemies) if (e.name.equals(a.name) && e.goneAt == 0) count++;
            String times = count > 1 ? "\u00D7" + count : "";
            float ns = 5.4f * k;
            text.setTextSize(ns);
            float nw = width(text, a.name), room = w - (count > 1 ? 7 * k : 0) - (revealAll ? 11.2f * TAB * k : 0), nf = Math.min(1, room / nw);
            shadowText(c, a.name, x, y + 5 * k, ns * nf, TEXT);
            if (count > 1) smallText(c, times, x + nw * nf + 1.4f * k, y + 5 * k, 3.4f * k, SOFT);
            boolean status = cardTabs(c, x + w, y + 0.2f * k, 5.6f * k);
            y += 7.4f * k;
            if (status) {
                float chips = y0 + h0 - 2.8f * k;
                clearText(true);
                if (a.chips.isEmpty()) smallText(c, "No status effects", x, chips, 2.8f * k, MUTED);
                else spotStatuses(c, a, x, chips - 3 * k, w, 4.6f * k);
                statusRows(c, a, x, y + k, w, chips - 11 * k - y, 4.2f * k);
                return;
            }

            float ph = 21 * k;
            boolean seen = speciesSeen(a.name);
            int[] weak = new int[5];
            int nWeak = 0, nOther = 0;
            for (int e = 0; seen && e < 5; e++) {
                String how = how(a, e);
                if ("weak".equals(how)) weak[nWeak++] = e;
                else if (how != null) nOther++;
            }
            int from = nWeak > 0 ? ELEMENT_COLOR[weak[0]] : Color.rgb(120, 132, 190), to = nWeak > 1 ? ELEMENT_COLOR[weak[nWeak - 1]] : from;
            r.set(x, y, x + w, y + ph);
            fill.setColor(Color.BLACK);   /* a shader is drawn at the paint's alpha: opaque */
            fill.setShader(new LinearGradient(x, 0, x + w, 0, withAlpha(blend(from, Color.BLACK, 0.3f), nWeak > 0 ? 0.75f : 0.3f),
                    withAlpha(blend(to, Color.BLACK, 0.3f), nWeak > 1 ? 0.5f : 0.08f), Shader.TileMode.CLAMP));
            c.drawRoundRect(r, 1.4f * k, 1.4f * k, fill);
            fill.setShader(null);
            if (nWeak > 0) {
                float rad = new float[] { 7.4f, 5.4f, 3.6f, 3f, 2.7f }[nWeak - 1] * k, ox = x + 2.4f * k + rad;
                for (int i = 0; i < nWeak; i++, ox += 2.5f * rad) {   /* live: they glow */
                    final int fe = weak[i];
                    final float ecx = ox, ecy = y + ph / 2;
                    live((lc, tn) -> element(lc, fe, "weak", ecx, ecy, rad, tn));
                }
                float tx = ox - rad + 0.6f * k, tw = x + w - 2 * k - tx;
                StringBuilder s = new StringBuilder(), s2 = new StringBuilder();
                int first = nWeak > 2 ? (nWeak + 1) / 2 : nWeak;   /* three or more: on two lines */
                for (int i = 0; i < nWeak; i++) {
                    StringBuilder on = i < first ? s : s2;
                    on.append(on.length() > 0 ? ", " : "").append(ELEMENT_NAME[weak[i]]);
                }
                boolean lines = s2.length() > 0;
                float size = (lines ? 5 : 8) * k;
                shadowText(c, "WEAK TO", tx, y + (lines ? 6 : 7.2f) * k, 3.4f * k, GOLD);
                text.setTextSize(size);
                float f = Math.min(1, tw / Math.max(width(text, s.toString()), lines ? width(text, s2.toString()) : 0));
                shadowText(c, s.toString(), tx, y + (lines ? 11.8f : 15.6f) * k, size * f, TEXT);
                if (lines) shadowText(c, s2.toString(), tx, y + 17.4f * k, size * f, TEXT);
            } else if (seen) shadowText(c, "No weakness", x + 3 * k, y + ph / 2 + 2 * k, 5.6f * k, SOFT);
            else {
                shadowText(c, "Weakness ???", x + 3 * k, y + ph / 2, 5.6f * k, SOFT);
                smallText(c, "Shows with Sensor or Scan.", x + 3 * k, y + ph / 2 + 5 * k, 2.9f * k, SOFT);
            }
            y += ph + 2 * k;
            clearText(true);   /* smaller text from here on */

            if (nOther > 0) {
                float step = w / Math.max(3, nOther), or = 2.5f * k, cx = x;
                for (int e = 0; e < 5; e++) {
                    String how = how(a, e);
                    if (how == null || "weak".equals(how)) continue;
                    element(c, e, how, cx + or, y + 3 * k, or, now);
                    fitText(c, ELEMENT_NAME[e], cx + 2 * or + k, y + 2.4f * k, 2.5f * k, step - 2 * or - 1.4f * k, SOFT);
                    fitText(c, "absorb".equals(how) ? "Absorbs" : "null".equals(how) ? "Immune" : "Resists", cx + 2 * or + k, y + 5.4f * k, 2.7f * k,
                            step - 2 * or - 1.4f * k, "absorb".equals(how) ? GAIN : TEXT);
                    cx += step;
                }
            } else if (seen) smallText(c, nWeak > 0 ? "Takes the other elements normally." : "Takes every element normally.", x, y + 4 * k, 2.8f * k, SOFT);
            y += 8 * k;

            if (revealAll) {
                String common = item(a.st[0]), rare = item(a.st[2]);
                spotItems(c, "Steal", common == null ? null : common + " \u00D7" + a.st[1], rare == null ? null : rare + " \u00D7" + a.st[3], x, y, w, k);
                y += 16.8f * k;
                String[] d = drops(a);
                spotItems(c, "Drop", d[0], d[1], x, y, w, k);
                y += 16.8f * k;
            } else {
                smallText(c, "Steal, drops and rewards: Enemy info", x, y + 4 * k, 2.9f * k, SOFT);
                smallText(c, "\"Reveal all\" in Options.", x, y + 8 * k, 2.9f * k, SOFT);
                y += 33.6f * k;
            }

            float foot = y0 + h0 - 2.8f * k;
            if (a.chips.isEmpty()) smallText(c, "No status effects", x, foot - 6.4f * k, 2.8f * k, MUTED);
            else spotStatuses(c, a, x, foot - 9.4f * k, w, 4.6f * k);
            if (revealAll) {
                float fx = x;
                fx = spotPair(c, "AP", Integer.toString(a.ap), fx, foot, k);
                fx = spotPair(c, "Overkill", Integer.toString(a.apo), fx, foot, k);
                spotPair(c, "Gil", Integer.toString(a.gil), fx, foot, k);
            }
            clearText(false);
        }

        // ------------------------------------------------------------------ the card's Status page

        /** The enemy card's page, kept until the other is touched: from enemy to enemy and fight to fight. */
        private static boolean statusPage;
        private final RectF[] cardTabs = { new RectF(), new RectF() };
        private static final float TAB = 2.6f;   /* a tab's width in its height */

        /** "Items" and "Status" at the card's top right; true when Status is the page. Only with
         *  Enemy info on "Reveal all": what Status shows is known to no Sensor or Scan. */
        private boolean cardTabs(Canvas c, float right, float y, float h) {
            if (!revealAll) return false;
            clearText(true);
            for (int i = 0; i < 2; i++) {
                boolean on = (i == 1) == statusPage;
                float tw = TAB * h * 0.98f, x = right - (2 - i) * TAB * h;
                highlight(c, x, y, tw, h, on ? Color.rgb(74, 86, 168) : Color.argb(120, 40, 46, 92));
                if (on) {
                    r.set(x, y, x + tw, y + h);
                    line.setStrokeWidth(Math.max(1f, 0.2f * u));
                    line.setColor(GOLD);
                    c.drawRoundRect(r, 0.6f * u, 0.6f * u, line);
                }
                small.setTextAlign(Paint.Align.CENTER);
                smallText(c, i == 0 ? "Items" : "Status", x + tw / 2, y + 0.69f * h, 0.6f * h, on ? TEXT : SOFT);
                small.setTextAlign(Paint.Align.LEFT);
                cardTabs[i].set(x, y - u, x + TAB * h, y + h + 2 * u);   /* easier to hit than it looks */
            }
            clearText(false);
            return statusPage;
        }

        /** The statuses a player gives an enemy, by their place in "rs"; the four Breaks (4 to 7) are one entry when alike. */
        private static final String[] RESIST = { "Death", "Zombie", "Petrify", "Poison", "Power Break", "Magic Break", "Armor Break", "Mental Break",
                "Confuse", "Berserk", "Provoke", "Threaten", "Sleep", "Silence", "Darkness" };

        /** What works on it, what it resists and is immune to, and its bribe: as large as fits the place. */
        private void statusRows(Canvas c, Actor a, float x, float y, float w, float h, float size) {
            StringBuilder[] by = { new StringBuilder(), new StringBuilder(), new StringBuilder() };
            boolean breaks = a.rs[4] == a.rs[5] && a.rs[5] == a.rs[6] && a.rs[6] == a.rs[7];
            for (int i = 0; i < RESIST.length; i++)
                if (!breaks || i < 4 || i > 7) resist(by, RESIST[i], a.rs[i]);
            if (breaks) resist(by, "all Breaks", a.rs[4]);
            resist(by, "Slow", a.rs[24]);
            resist(by, "Doom", (a.rx & 1 << 14) != 0 ? 255 : 0);
            List<Object[]> out = new ArrayList<>();
            if (by[0].length() > 0) out.add(new Object[] { "Works", GAIN, by[0].toString() });
            if (by[1].length() > 0) out.add(new Object[] { "Resists", GOLD, by[1].toString() });
            if (by[2].length() > 0) out.add(new Object[] { "Immune", Color.rgb(250, 160, 140), by[2].toString() });
            int blue = Color.rgb(150, 196, 250);
            if (a.noBribe) out.add(new Object[] { "Bribe", blue, "Can't be bribed" });
            else {   /* the game's own sum: 25 times its max HP in all always works, 15 times half the time */
                long always = 25L * a.mhp - a.paid, half = 15L * a.mhp - a.paid;
                String more = a.paid > 0 ? " more gil" : " gil", item = item(a.br[0]);
                out.add(new Object[] { "Bribe", blue, always <= 0 ? "Any amount works now" : gil(always) + more + " always works"
                        + (half > 0 ? ", " + gil(half) + " half the time" : "") });
                if (item != null) out.add(new Object[] { "You get", blue, item + (a.br[1] > 1 ? ", about " + a.br[1] : "") });
            }
            clearText(true);
            List<List<String>> lines = new ArrayList<>();
            float lead = 1.3f, apart = 0.35f;
            for (;; size *= 0.95f) {
                lines.clear();
                int n = 0;
                small.setTextSize(size);
                for (Object[] o : out) {
                    List<String> l = wrap((String) o[2], w - 4.4f * size);
                    lines.add(l);
                    n += l.size();
                }
                if ((n * lead + (out.size() - 1) * apart) * size <= h || size < 1.2f * u) break;
            }
            float ty = y + size;
            for (int i = 0; i < out.size(); i++) {
                Object[] o = out.get(i);
                smallText(c, (String) o[0], x, ty, size, (Integer) o[1]);
                for (String l : lines.get(i)) {
                    smallText(c, l, x + 4.4f * size, ty, size, TEXT);
                    ty += lead * size;
                }
                ty += apart * size;
            }
            clearText(false);
        }

        private static void resist(StringBuilder[] by, String name, int off) {
            StringBuilder s = by[off == 0 ? 0 : off < 100 ? 1 : 2];
            s.append(s.length() > 0 ? ", " : "").append(off > 0 && off < 100 ? name + " " + off + "%" : name);
        }

        private static String gil(long n) { return String.format(java.util.Locale.US, "%,d", n); }

        /** The list in lines no wider than this, at the small text's size now, broken after commas. */
        private List<String> wrap(String s, float max) {
            List<String> out = new ArrayList<>();
            String line = "";
            for (String part : s.split("(?<=, )")) {
                if (!line.isEmpty() && width(small, (line + part).trim()) > max) { out.add(line.trim()); line = ""; }
                line += part;
            }
            out.add(line.trim());
            return out;
        }

        /** Its statuses on the line above the foot, and on a second above that when they need it; what
         *  still does not fit as "+n". */
        private void spotStatuses(Canvas c, Actor a, float x, float y, float w, float ch) {
            small.setTextSize(ch * 0.68f);
            float full = 0, cx = x;
            for (String s : a.chips.keySet()) full += width(small, s) + 2.2f * u;
            boolean last = full <= w;
            float ly = last ? y : y - ch - 0.8f * u;
            int left = a.chips.size();
            for (Map.Entry<String, float[]> e : ordered(a)) {
                small.setTextSize(ch * 0.68f);
                float tw = width(small, e.getKey()) + 1.6f * u, more = full > w && left > 1 ? width(small, "+" + left) + u : 0;
                if (!last && cx + tw > x + w) { last = true; cx = x; ly = y; }
                if (last && cx + tw > x + w - more) { smallText(c, "+" + left, cx, ly + ch * 0.76f, ch * 0.68f, DIM); return; }
                chip(c, e.getKey(), e.getValue(), cx, ly, tw, ch);
                cx += tw + 0.6f * u;
                left--;
            }
        }

        private float spotPair(Canvas c, String what, String value, float x, float y, float k) {
            smallText(c, what, x, y, 2.8f * k, GOLD);
            x += width(small, what) + 1.2f * k;
            smallText(c, value, x, y, 3.7f * k, TEXT);
            return x + width(small, value) + 3.4f * k;
        }

        /** A heading on the menus' purple band, then the common item and the rare one. */
        private void spotItems(Canvas c, String what, String common, String rare, float x, float y, float w, float k) {
            if (art != null) art.band(c, x, y, w, 4.6f * k, 255);
            r.set(x, y, x + 0.5f * k, y + 4.6f * k);
            fill.setColor(GOLD);
            c.drawRect(r, fill);
            smallText(c, what, x + 1.8f * k, y + 3.4f * k, 3 * k, TEXT);
            float lw = 13 * k;
            smallText(c, "Common", x, y + 9.4f * k, 2.9f * k, GOLD);
            fitText(c, common == null ? "\u2014" : common, x + lw, y + 9.4f * k, 4 * k, w - lw, common == null ? MUTED : TEXT);
            smallText(c, "Rare", x, y + 14.6f * k, 2.9f * k, GOLD);
            fitText(c, rare == null ? "\u2014" : rare, x + lw, y + 14.6f * k, 4 * k, w - lw, rare == null ? MUTED : TEXT);
        }

        /** { what it drops, its rare drop }, null for none. */
        private String[] drops(Actor a) {
            String d1 = item(a.dr[0]), d2 = item(a.dr[2]), r1 = item(a.dr[1]), r2 = item(a.dr[3]);
            StringBuilder d = new StringBuilder();
            if (d1 != null) d.append(d1);
            if (d2 != null && !d2.equals(d1)) d.append(d.length() > 0 ? ", " : "").append(d2);
            String rd = r1 != null && !r1.equals(d1) ? r1 : r2 != null && !r2.equals(d2) ? r2 : null;
            return new String[] { d.length() == 0 ? null : d.toString(), rd };
        }

        // ------------------------------------------------------------------ element symbols

        /** An element's symbol in a ring: dim when the enemy takes it normally; lit and softly
         *  glowing when weak to it; a badge for resist, null and absorb. */
        void element(Canvas c, int e, String how, float cx, float cy, float rad, long now) {
            int col = ELEMENT_COLOR[e];
            boolean weak = "weak".equals(how);
            float a = how == null ? 0.38f : 1f;
            if (weak) {
                float p = 0.55f + 0.45f * (float) Math.sin(still(now) / 280.0);
                fill.setColor(Color.BLACK);   /* a shader is drawn at the paint's alpha: opaque */
            fill.setShader(new RadialGradient(cx, cy, rad * 1.7f, withAlpha(col, 0.45f * p), withAlpha(col, 0), Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, rad * 1.7f, fill);
                fill.setShader(null);
            }
            if (art != null) {   /* the game's orb, the element's symbol on it in white */
                art.orb(c, e, cx, cy, rad, (int) (255 * a));
                if (weak) {
                    line.setStrokeWidth(Math.max(1f, 0.18f * u));
                    line.setColor(GOLD);
                    c.drawCircle(cx, cy, rad, line);
                }
                glyph(c, e, cx, cy, rad * 0.5f, withAlpha(Color.argb(235, 255, 255, 255), a));
            } else {
                fill.setColor(Color.argb(150, 6, 8, 26));
                c.drawCircle(cx, cy, rad, fill);
                line.setStrokeWidth(Math.max(1f, 0.15f * u));
                line.setColor(weak ? GOLD : withAlpha(SILVER, a));
                c.drawCircle(cx, cy, rad, line);
                glyph(c, e, cx, cy, rad * 0.62f, withAlpha(col, a));
            }
            if ("null".equals(how)) {   /* struck through */
                line.setColor(Color.argb(230, 230, 236, 250));
                line.setStrokeWidth(Math.max(1.5f, 0.3f * u));
                float d = rad * 0.7f;
                c.drawLine(cx - d, cy + d, cx + d, cy - d, line);
            }
            String badge = weak ? "\u25B2" : "resist".equals(how) ? "\u00BD" : "absorb".equals(how) ? "+" : null;
            if (badge != null) {
                float bx = cx + rad * 0.78f, by = cy - rad * 0.78f, br = rad * 0.46f;
                fill.setColor(weak ? GOLD : "absorb".equals(how) ? Color.rgb(96, 200, 130) : Color.rgb(120, 132, 170));
                c.drawCircle(bx, by, br, fill);
                small.setTextAlign(Paint.Align.CENTER);
                small.setTextSize(br * 1.3f);
                small.setColor(weak ? Color.rgb(60, 36, 0) : Color.WHITE);
                c.drawText(badge, bx, by + br * 0.45f, small);
                small.setTextAlign(Paint.Align.LEFT);
            }
        }

        /** The symbols: a flame, a snowflake, a bolt, a drop, a four-point star. */
        private void glyph(Canvas c, int e, float cx, float cy, float s, int col) {
            fill.setColor(col);
            line.setColor(col);
            path.reset();
            switch (e) {
                case FIRE:
                    path.moveTo(cx, cy - s);
                    path.cubicTo(cx + s * 0.9f, cy - s * 0.2f, cx + s * 0.8f, cy + s, cx, cy + s);
                    path.cubicTo(cx - s * 0.8f, cy + s, cx - s * 0.9f, cy + s * 0.1f, cx - s * 0.35f, cy - s * 0.35f);
                    path.cubicTo(cx - s * 0.3f, cy, cx - s * 0.05f, cy + s * 0.1f, cx, cy - s);
                    path.close();
                    c.drawPath(path, fill);
                    break;
                case ICE:
                    line.setStrokeWidth(Math.max(1.2f, s * 0.16f));
                    line.setStrokeCap(Paint.Cap.ROUND);
                    for (int k = 0; k < 3; k++) {
                        double ang = Math.PI / 2 + k * Math.PI / 3;
                        float dx = (float) Math.cos(ang) * s, dy = (float) Math.sin(ang) * s;
                        c.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, line);
                        for (int sgn = -1; sgn <= 1; sgn += 2) {   /* little branches near each tip */
                            float tx = cx + sgn * dx * 0.6f, ty = cy + sgn * dy * 0.6f;
                            double b1 = ang + Math.PI / 4, b2 = ang - Math.PI / 4;
                            float l = s * 0.3f * sgn;
                            c.drawLine(tx, ty, tx + (float) Math.cos(b1) * l, ty + (float) Math.sin(b1) * l, line);
                            c.drawLine(tx, ty, tx + (float) Math.cos(b2) * l, ty + (float) Math.sin(b2) * l, line);
                        }
                    }
                    line.setStrokeCap(Paint.Cap.BUTT);
                    break;
                case THUNDER:
                    path.moveTo(cx + s * 0.25f, cy - s);
                    path.lineTo(cx - s * 0.55f, cy + s * 0.12f);
                    path.lineTo(cx - s * 0.02f, cy + s * 0.12f);
                    path.lineTo(cx - s * 0.3f, cy + s);
                    path.lineTo(cx + s * 0.6f, cy - s * 0.18f);
                    path.lineTo(cx + s * 0.06f, cy - s * 0.18f);
                    path.close();
                    c.drawPath(path, fill);
                    break;
                case WATER:
                    path.moveTo(cx, cy - s);
                    path.cubicTo(cx + s * 0.3f, cy - s * 0.4f, cx + s * 0.75f, cy + s * 0.05f, cx + s * 0.75f, cy + s * 0.35f);
                    path.cubicTo(cx + s * 0.75f, cy + s * 0.8f, cx + s * 0.4f, cy + s, cx, cy + s);
                    path.cubicTo(cx - s * 0.4f, cy + s, cx - s * 0.75f, cy + s * 0.8f, cx - s * 0.75f, cy + s * 0.35f);
                    path.cubicTo(cx - s * 0.75f, cy + s * 0.05f, cx - s * 0.3f, cy - s * 0.4f, cx, cy - s);
                    path.close();
                    c.drawPath(path, fill);
                    break;
                default:   /* HOLY */
                    path.moveTo(cx, cy - s);
                    path.quadTo(cx + s * 0.15f, cy - s * 0.15f, cx + s, cy);
                    path.quadTo(cx + s * 0.15f, cy + s * 0.15f, cx, cy + s);
                    path.quadTo(cx - s * 0.15f, cy + s * 0.15f, cx - s, cy);
                    path.quadTo(cx - s * 0.15f, cy - s * 0.15f, cx, cy - s);
                    path.close();
                    c.drawPath(path, fill);
                    break;
            }
        }

        // ------------------------------------------------------------------ numbers

        /** Damage and healing numbers rising and fading off the row they came from. */
        void pops(Canvas c, String who, float x, float y, long now) {
            text.setTextAlign(Paint.Align.CENTER);
            for (int i = pops.size() - 1; i >= 0; i--) {
                Pop p = pops.get(i);
                if (!p.who.equals(who)) continue;
                float age = (now - p.born) / 1000f;
                if (age > 1.2f) { pops.remove(i); continue; }
                float rise = 4 * u * Math.min(1, age * 1.6f);
                float pop = age < 0.15f ? 1.2f - age : 1f;
                shadowText(c, p.text, x, y - rise, 4.4f * u * pop, withAlpha(p.color, (1.2f - age) / 0.4f));
            }
            text.setTextAlign(Paint.Align.LEFT);
        }
    }
}
