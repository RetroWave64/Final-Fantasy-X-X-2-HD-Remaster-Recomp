package com.ffxthor.game;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.Random;

/** The start screen, laid out like the PC launcher: a dark panel of framed buttons on the left
 *  (the games, then the options), the title on a starry backdrop on the right. A game whose files
 *  are missing, incomplete, changed or of another version says so and where they go (GameFiles); one not built into this APK is
 *  shown as coming later. The options are kept between launches; GameActivity hands Skip tutorials
 *  and Turbo speed to the game as its environment, and Resolution and Textures go into the game's
 *  own GameSetting.ini (which the PC launcher would write) just before it starts. */
public class StartActivity extends Activity {
    /** FFX: which of the bottom screen's pages outside battle show, in BattlePanel's order; the party always does. */
    static final String[] PAGES_X = { "page_party", "page_arena", "page_celestial", "page_primers", "page_map", "page_cheats" };
    static final String STAY_X = "stay_x", FOLLOW_X2 = "follow_x2", CALM = "calm_bottom";
    /* the games' own volumes, by their names in GameSetting.ini; a line is left alone until one is chosen here */
    static final String[] VOLUMES = { "MusicVolume", "VoiceVolume", "SFXVolume" };
    static final int[] LOUD = { 0, 20, 40, 60, 80, 100 };
    static boolean calm(android.content.Context c) { return c.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(CALM, false); }
    static final String PREFS = "options", SKIP_TUTORIALS = "skip_tutorials", TURBO_SPEED = "turbo_speed",
            HIGH_RES = "high_res", HIGH_TEXTURES = "high_textures", HIGH_QUALITY = "high_quality",   /* smooth edges */
            SHADOWS = "full_shadows", SHADING = "ambient_shading",
            SKIP_SCENES = "skip_scenes",         /* FFX: Select + R2 skips a scene */
            VIBRATION = "vibration",
            NEWS_SEEN = "news_seen",             /* the version whose news was shown */
            SHARED_AP = "shared_ap",             /* FFX: everyone in the party earns AP (a cheat) */
            MODS = "mods",                       /* both: files from data/mods (ffx_mods.c) */
            FPS60 = "fps60",                     /* FFX, test version only: draws each step twice (ffx_extra.c) */
            TOUCH_CHANGE = "touch_change",       /* FFX-2: change dresspheres from the garment grid page */
            FOLLOW_AIM = "follow_aim",           /* FFX: the bottom screen shows the enemy being targeted */
            HIDE_MAP = "hide_map",               /* FFX: no mini-map on the top screen */
            CHESTS = "map_chests",               /* FFX: treasure chests on the Map page */
            FIRST_PAGE = "first_page",           /* FFX: the bottom screen's page outside battle at the start, by PAGES_X */
            HIDE_HUD = "hide_hud",               /* FFX: no party and turn order on the top screen in battles */
            ENCOUNTERS = "encounters",           /* FFX: 0 normal, 1 no random battles, 2 ten times as many */
            OWN_PICTURE = "own_picture", OWN_LAYOUT = "own_layout",   /* Custom was chosen, also while the settings equal a preset */
            BALANCED_KEPT = "balanced_kept",     /* 0.1.2's Balanced was moved to today's, which smooths edges too */
            LAYOUT_KEPT = "layout_kept",         /* the layout defaults of 0.1.2 were written down for who had them */
            BATTLE_LAYOUT = "battle_layout",     /* FFX's battle page: 0 Full, 1 Spotlight */
            REVEAL_ENEMIES = "reveal_enemies",   /* the battle panel: all enemy info, not only what Scan or Sensor shows */
            HIDE_FPS = "hide_fps",
            TURBO_NO_BATTLE = "turbo_no_battle";   /* Turbo stands aside in battles (it runs in them by default) */   /* the FPS readout over the game: hidden from the start */

    private static final int TEXT = Color.rgb(222, 230, 242), BORDER = Color.rgb(108, 127, 160),
            GOLD = Color.rgb(216, 181, 106);
    private FrameLayout root;
    private StartArt.Backdrop backdrop;
    private StartArt.Save save;
    private StartArt.Save[] saves = new StartArt.Save[0];
    private int saveIndex;   /* which save the card shows; 0 the newest */
    private StartArt.Save[] savesX2 = new StartArt.Save[0];
    private int saveIndexX2;
    private Button ffxButton, ffx2Button;

    /** Left/Right (or L1/R1) on FINAL FANTASY X: the save before or after; Start: play from it. */
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        View f = getCurrentFocus();
        if (!options && f != null && f == ffx2Button && savesX2.length > 0) {
            int k = e.getKeyCode();
            int step = k == android.view.KeyEvent.KEYCODE_DPAD_LEFT || k == android.view.KeyEvent.KEYCODE_BUTTON_L1 ? -1
                    : k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT || k == android.view.KeyEvent.KEYCODE_BUTTON_R1 ? 1 : 0;
            if (step != 0) {
                if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) pickSaveX2(step);
                return true;
            }
            if (k == android.view.KeyEvent.KEYCODE_BUTTON_START) {
                if (e.getAction() == android.view.KeyEvent.ACTION_UP) play(Games.FFX2, savesX2[saveIndexX2].slot - 1);
                return true;
            }
        }
        if (!options && f != null && f == ffxButton && saves.length > 0) {
            int k = e.getKeyCode();
            int step = k == android.view.KeyEvent.KEYCODE_DPAD_LEFT || k == android.view.KeyEvent.KEYCODE_BUTTON_L1 ? -1
                    : k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT || k == android.view.KeyEvent.KEYCODE_BUTTON_R1 ? 1 : 0;
            if (step != 0) {
                if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) pickSave(step);
                return true;
            }
            if (k == android.view.KeyEvent.KEYCODE_BUTTON_START) {
                if (e.getAction() == android.view.KeyEvent.ACTION_UP) play(Games.FFX, save.slot - 1);
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    private void pickSave(int step) {
        if (saves.length < 2) return;
        saveIndex = (saveIndex + step + saves.length) % saves.length;
        save = saves[saveIndex];
        backdrop.setSave(save);
        if (bottom != null) bottom.setIndex(saveIndex);
        if (card instanceof StartArt.SaveCard) ((StartArt.SaveCard) card).show(save, saveIndex, saves.length);
    }

    private void pickSaveX2(int step) {
        if (savesX2.length < 2) return;
        saveIndexX2 = (saveIndexX2 + step + savesX2.length) % savesX2.length;
        backdrop.setSaveX2(savesX2[saveIndexX2]);
        if (bottom != null) bottom.setIndexX2(saveIndexX2);
        if (cardX2 != null) cardX2.show(savesX2[saveIndexX2], saveIndexX2, savesX2.length);
    }
    private int shownGame;   /* whose card shows: 0 FFX, 1 FFX-2 */
    private StartArt.X2Card cardX2;
    private View card;
    private StartArt.BottomScreen bottom;   /* the save card on the second screen, when there is one */

    /** The bottom screen's save card: opened with the start screen, closed when it goes (a game
     *  takes the bottom screen for its own panel). */
    private void showBottom() {
        if (bottom != null || paused) return;   /* a build that ends once a game is up redraws this screen */
        android.view.Display d = BattlePanel.findDisplay(this, getDisplay());
        if (d == null) return;
        try {
            bottom = new StartArt.BottomScreen(this, d, saves, saveIndex, savesX2, saveIndexX2,
                    step -> { if (shownGame == 0) pickSave(step); else pickSaveX2(step); });
            bottom.show();
        } catch (android.view.WindowManager.InvalidDisplayException e) {
            android.util.Log.w("ffx", "start screen could not open on display " + d.getDisplayId(), e);
            bottom = null;
        }
    }

    private boolean paused;

    @Override
    protected void onPause() {
        paused = true;
        Updater.listen(null);
        if (bottom != null) bottom.dismiss();
        bottom = null;
        super.onPause();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        /* Smooth edges on High used to bring the shadows with it: whoever had it keeps them */
        SharedPreferences old = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!old.contains(SHADOWS) && old.getBoolean(HIGH_QUALITY, false)) old.edit().putBoolean(SHADOWS, true).apply();
        /* Balanced was high textures alone, and Smooth edges Low; without this it would now read as Custom */
        if (!old.contains(BALANCED_KEPT)) {
            SharedPreferences.Editor e = old.edit().putBoolean(BALANCED_KEPT, true);
            if (old.getBoolean(HIGH_TEXTURES, false) && !old.getBoolean(HIGH_RES, false) && !old.getBoolean(HIGH_QUALITY, false)
                    && !old.getBoolean(SHADOWS, false) && !old.getBoolean(SHADING, false) && !old.getBoolean(OWN_PICTURE, false)) e.putBoolean(HIGH_QUALITY, true);
            e.apply();
        }
        /* new players with two screens begin with Clean top. Whoever had the app before keeps what they had, also what they never touched */
        if (!old.contains(LAYOUT_KEPT)) {
            SharedPreferences.Editor e = old.edit().putBoolean(LAYOUT_KEPT, true);
            boolean before = true;
            try {
                android.content.pm.PackageInfo i = getPackageManager().getPackageInfo(getPackageName(), 0);
                before = i.firstInstallTime != i.lastUpdateTime;
            } catch (android.content.pm.PackageManager.NameNotFoundException x) { /* not possible: this app */ }
            /* with one screen it is off: nothing leaves the top one, also if another is connected some day */
            if (before || BattlePanel.findDisplay(this, getDisplay()) == null) {
                if (!old.contains(HIDE_HUD)) e.putBoolean(HIDE_HUD, false);
                if (!old.contains(HIDE_MAP)) e.putBoolean(HIDE_MAP, false);
                if (!old.contains(FIRST_PAGE)) e.putInt(FIRST_PAGE, 0);
            }
            e.apply();
        }
        /* the news once after an update; a new player has none to hear */
        if (!BuildConfig.VERSION_NAME.equals(old.getString(NEWS_SEEN, ""))) {
            boolean had = old.contains(NEWS_SEEN);
            try {
                android.content.pm.PackageInfo i = getPackageManager().getPackageInfo(getPackageName(), 0);
                had |= i.firstInstallTime != i.lastUpdateTime;
            } catch (android.content.pm.PackageManager.NameNotFoundException x) { /* not possible: this app */ }
            old.edit().putString(NEWS_SEEN, BuildConfig.VERSION_NAME).apply();
            if (had) showNews();
        }
        SteamLink.later(this);   /* achievements earned while there was no network */
        if (Updater.ON && getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(Updater.AUTO, true)) Updater.look(this, false);
        root = new FrameLayout(this);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        paused = false;
        askZips();                /* when a zip was in place before the picker had closed */
        Updater.listen(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (options && ps2) return;
            if (options && menu != null) menu.refresh(); else showUpdate();
        });
        immersive();
        checked.clear();   /* files may have been copied meanwhile */
        Games.openSaves(this);
        build();
    }

    /** What is known of each game's files. Files that passed before and have not changed since pass
     *  at once; otherwise they are read whole on a thread of their own, and the screen is built
     *  again with the answer. */
    private final java.util.Map<Games.Game, GameFiles.Result> checked = new java.util.HashMap<>();
    private boolean checking;
    private static GameFiles files;

    private GameFiles.Result files(Games.Game g) {
        GameFiles.Result r = checked.get(g);
        if (r != null) return r;
        SharedPreferences seen = getSharedPreferences("files", MODE_PRIVATE);
        try {
            if (files == null) files = new GameFiles(getAssets().open("releases.txt"));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("releases.txt is not in the app", e);
        }
        File dir = Games.folder(this);
        String stamp = files.stamp(dir, g.exe, g.data, g.magic);
        if (stamp.equals(seen.getString(g.lib, ""))) {
            r = new GameFiles.Result(true, seen.getString(g.lib + "_store", ""), seen.getString(g.lib + "_note", ""));
            checked.put(g, r);
            return r;
        }
        if (checking) return null;   /* one at a time: this one when the screen is built again */
        checking = true;
        new Thread(() -> {
            long t = android.os.SystemClock.elapsedRealtime();
            GameFiles.Result now = files.check(dir, g.exe, g.data, g.magic);
            android.util.Log.i("ffx", g.exe + ": files checked in " + (android.os.SystemClock.elapsedRealtime() - t) + " ms: "
                    + (now.ok ? "good, " : "refused, ") + now.store + " " + now.note);
            if (now.ok) seen.edit().putString(g.lib, stamp).putString(g.lib + "_store", now.store).putString(g.lib + "_note", now.note).apply();
            runOnUiThread(() -> {
                checking = false;
                checked.put(g, now);
                if (isFinishing() || isDestroyed()) return;
                if (options && menu != null) menu.refresh(); else build();
            });
        }, "files").start();
        return null;
    }

    /** Full screen: the navigation and status bars hidden (a swipe from the edge shows them). */
    private void immersive() {
        android.view.WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.hide(android.view.WindowInsets.Type.systemBars());
        c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void build() {
        root.removeAllViews();
        saves = StartArt.saves(this);
        if (saveIndex >= saves.length) saveIndex = 0;
        save = saves.length > 0 ? saves[saveIndex] : null;
        savesX2 = StartArt.savesX2(this);
        if (saveIndexX2 >= savesX2.length) saveIndexX2 = 0;
        backdrop = new StartArt.Backdrop(this, save, true);
        backdrop.setSaveX2(savesX2.length > 0 ? savesX2[saveIndexX2] : null);
        root.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        menu = null;
        if (options) { if (ps2) showPs2(); else showOptions(); return; }
        if (bottom != null) bottom.setOver(null);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(row, new FrameLayout.LayoutParams(-1, -1));

        // the left panel
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(28), dp(18), dp(28), dp(14));
        /* in a scroll view: more options than fit the screen scroll, and the controller's focus
         * scrolls them into view; when all fit, the spacers still spread them out */
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] { Color.argb(240, 22, 22, 24), Color.argb(235, 44, 44, 48), Color.argb(240, 26, 26, 28) }));
        scroll.addView(panel, new FrameLayout.LayoutParams(-1, -2));
        row.addView(scroll, new LinearLayout.LayoutParams(0, -1, 0.36f));
        View edge = new View(this);
        edge.setBackgroundColor(Color.argb(160, 120, 120, 130));
        row.addView(edge, new LinearLayout.LayoutParams(dp(2), -1));

        panel.addView(ornament());
        panel.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));

        StringBuilder notes = new StringBuilder();
        boolean copy = false;   /* a game needs its files copied (again) */
        store = "";
        ffxButton = null;
        ffx2Button = null;
        Button first = null;
        for (Games.Game g : Games.ALL) {
            if (awards) break;   /* this page shows only their own */
            GameFiles.Result f = BuildConfig.ON_DEVICE && BuildService.running ? null : BuildConfig.ON_DEVICE || g.built(this) ? files(g) : null;
            if (f != null && !f.note.isEmpty() && !(BuildConfig.ON_DEVICE && !f.ok && !new File(Games.folder(this), g.exe).isFile())) notes.append(g.title).append(' ').append(f.note).append("\n");
            if (f != null && !f.store.isEmpty() && !store.contains(f.store)) store += (store.isEmpty() ? "" : " and ") + f.store;
            Button btn;
            if (BuildConfig.ON_DEVICE && BuildService.running) {
                btn = frameButton(g.title, 21, false);
            } else if (BuildConfig.ON_DEVICE && f != null && !(f.ok && g.built(this))) {
                final boolean gone = away(g);
                btn = f.ok ? frameButton(g.title + (OnDevice.outdated(this, g) ? "\nfinish the update" : OnDevice.begun(this, g) ? "\ngo on building it" : "\nbuild it (once)"), 19, true)
                        : frameButton(g.title + (gone ? "\nfolder not connected" : "\nchoose your game folder"), 19, true);
                btn.setOnClickListener(v -> {
                    if (f.ok) askBuild(g);
                    else if (gone && !away(g)) { checked.clear(); build(); }   /* back again: look at it */
                    else pickFolder();
                });
                if (first == null) first = btn;
            } else if (!BuildConfig.ON_DEVICE && !g.built(this)) {
                btn = frameButton(g.title + "\ncoming later", 19, false);
            } else if (f == null) {
                btn = frameButton(g.title + "\nchecking the game files\u2026", 19, false);
            } else if (!f.ok) {
                btn = frameButton(g.title + "\ngame files needed", 19, false);
                copy = true;
            } else {
                btn = frameButton(g.title, 20, true);
                btn.setPadding(dp(4), dp(14), dp(4), dp(14));   /* FINAL FANTASY X-2 on one line */
                btn.setOnClickListener(v -> play(g, -1));
                if (g == Games.FFX) ffxButton = btn;
                if (g == Games.FFX2) ffx2Button = btn;
                final int tint = g == Games.FFX2 ? 1 : 0;
                final View.OnFocusChangeListener lit = btn.getOnFocusChangeListener();
                btn.setOnFocusChangeListener((v, has) -> {
                    lit.onFocusChange(v, has);
                    if (has) {
                        shownGame = tint;
                        backdrop.setGame(tint);
                        if (bottom != null) bottom.setGame(tint);
                        if (card != null) card.animate().alpha(tint == 0 ? 1f : 0f).setDuration(400).start();
                        if (cardX2 != null) cardX2.animate().alpha(tint == 0 ? 0f : 1f).setDuration(400).start();
                    }
                });
                if (first == null) first = btn;
            }
            panel.addView(btn);
        }

        View sep = ornament();
        ((LinearLayout.LayoutParams) sep.getLayoutParams()).topMargin = dp(18);
        panel.addView(sep);
        if (awards) awards(panel);
        else {   /* the main screen: the games, then a way into the options */
            Button opt = optionButton();
            opt.setText("Options");
            opt.setTextSize(17);
            opt.setOnClickListener(v -> { OptionsMenu.page = OptionsMenu.row = 0; options = true; build(); });
            panel.addView(opt);
            optButton = opt;
            Button won = optionButton();
            won.setText("Achievements");
            won.setTextSize(17);
            won.setOnClickListener(v -> { fromOptions = false; awards = true; awardsOf = shownGame == 1 ? Games.FFX2 : Games.FFX; build(); });
            panel.addView(won);
            if (Updater.ON) {   /* there once an update is found */
                updateButton = optionButton();
                updateButton.setTextSize(17);
                updateButton.setTextColor(GOLD);
                updateButton.setOnClickListener(v -> updatePressed());
                panel.addView(updateButton);
            }
            if (first == null) first = opt;
        }
        if (BuildConfig.ON_DEVICE && !awards) {
            if (BuildService.running) {
                Button halt = optionButton();
                halt.setText("Stop");
                halt.setOnClickListener(v -> { halt.setEnabled(false); halt.setText("Stopping\u2026"); new Thread(OnDevice::stop).start(); });
                panel.addView(halt);
                first = halt;
            } else if (!BuildService.problem.isEmpty()) notes.append("\n").append(BuildService.problem);
        }
        if (copy) notes.append("\nCopy the files from your own Steam or GOG install (FINAL FANTASY FFX&FFX-2 HD Remaster) into\n")
                .append(Games.folder(this).getAbsolutePath());
        if (left && optButton != null) first = optButton;   /* out of the menu: the pointer stays where it was */
        left = false;
        finishPanel(panel, row, notes, first);
    }

    private String store = "";   /* where the files in the game folder come from */

    /** The Options menu: every setting, kept between launches, and Back to the games. */
    private boolean options;

    private OptionsMenu menu;   /* while it shows */
    private Button optButton;
    private boolean left;       /* just now */

    private void showOptions() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        OptionsMenu m = menu = new OptionsMenu(this, () -> { options = false; left = true; build(); }, g -> {
            shownGame = g;
            backdrop.setGame(g);
            if (bottom != null) bottom.setGame(g);
        });
        final int both = OptionsMenu.BOTH, x = OptionsMenu.X, x2 = OptionsMenu.X2;

        OptionsMenu.Page p = new OptionsMenu.Page("Gameplay");
        m.pages.add(p);
        p.add(OptionsMenu.flag(prefs, "Enemy info", both, REVEAL_ENEMIES, true, true, "Reveal all", "Spoiler-free")).starts()
                .says("How much the bottom screen tells you about enemies.", "The enemy part of the battle page. The game itself stays the same.",
                        "Reveal all, for HP, weaknesses, steals and drops.", "Spoiler-free: FFX shows what Scan or Sensor has told you. FFX-2 leaves these out, also after a Scan.");
        p.add(OptionsMenu.flag(prefs, "Vibration", both, VIBRATION, true, true, "On", "Off")).starts()
                .says("The device vibrates when the game asks for it.", "Both games, on devices with a motor. The game's own Config can turn it off too.", "On.", "");
        p.add(OptionsMenu.flag(prefs, "Skip tutorials", x, SKIP_TUTORIALS, true, "On", "Off")).starts()
                .says("Skips the tutorials.", "Tutorials in FFX only.", "Off the first time you play, On after that.", "");
        p.add(new OptionsMenu.Row("Turbo speed", x)).picks(1, () -> prefs.getInt(TURBO_SPEED, 4) == 2 ? 0 : 1,
                        i -> prefs.edit().putInt(TURBO_SPEED, i == 0 ? 2 : 4).apply(), "2x", "4x").starts()
                .says("How fast the game runs while Turbo is on. Press Select + X while playing to turn Turbo on or off.", "Walking, scenes and battles in FFX.",
                        "4x for grinding, 2x if that is hard to control.", "Turbo works the processor harder, so expect a warmer device.");
        p.add(OptionsMenu.flag(prefs, "Turbo in battles", x, TURBO_NO_BATTLE, false, "On", "Off")).starts()
                .says("Keeps Turbo running in battles. Off returns to normal speed when a battle starts.", "Battles in FFX, only while Turbo is on.", "On for grinding.", "");
        p.add(OptionsMenu.flag(prefs, "Skip scenes", x, SKIP_SCENES, true, true, "Select + R2", "Off")).starts()
                .says("Press Select and R2 together in a scene to skip it. The picture goes dark while the game runs through it very fast.",
                        "Scenes in FFX with the game's own characters, not movies. It stops when you can walk, a battle starts or the game asks you something.", "On.",
                        "Nothing of the story is missed. Any button stops it. Holding R2 alone still fast-forwards.");

        p = new OptionsMenu.Page("Cheats");
        m.pages.add(p);
        if (bottom != null || BattlePanel.findDisplay(this, getDisplay()) != null)
            p.add(OptionsMenu.flag(prefs, "Cheats page", both, PAGES_X[5], true, true, "Shown", "Hidden")).starts()
                    .says("A page on the bottom screen with the cheats, to switch while you play. FFX's has Turbo too.", "The bottom screen outside battles in both games. Hidden takes its button away.", "", "");
        for (Cheats k : Cheats.ALL)
            p.add(new OptionsMenu.Row(k.name, k.both() ? both : x).picks(0, () -> k.get(prefs), i -> k.set(prefs, i), k.choices)).starts()
                    .says(k.says, k.both() ? "Battles in both games." : "FFX.", "To play the way it was made, keep " + k.choices[0] + ".", k.note);

        p = new OptionsMenu.Page("Graphics");
        m.pages.add(p);
        final String[] keys = { HIGH_RES, HIGH_TEXTURES, HIGH_QUALITY, SHADOWS, SHADING };
        final boolean[][] sets = { { false, false, false, false, false }, { false, true, true, false, false }, { true, true, true, true, false } };
        OptionsMenu.Row preset = p.add(new OptionsMenu.Row("Preset", both)).picks(0, () -> {
            if (prefs.getBoolean(OWN_PICTURE, false)) return sets.length;
            for (int i = 0; i < sets.length; i++) {
                boolean same = true;
                for (int j = 0; j < keys.length; j++) same &= prefs.getBoolean(keys[j], false) == sets[i][j];
                if (same) return i;
            }
            return sets.length;
        }, i -> {
            SharedPreferences.Editor e = prefs.edit().putBoolean(OWN_PICTURE, i == sets.length);
            if (i < sets.length) for (int j = 0; j < keys.length; j++) e.putBoolean(keys[j], sets[i][j]);
            e.apply();
        }, "Performance", "Balanced", "Quality", "Custom").starts()
                .says("Resolution, textures, edges, shadows and shading in one go. Choose Custom to set each one yourself.", "Picture quality in both games.",
                        "Performance. The steady 30 fps we measured was with these settings.", "");
        preset.preset = true;
        preset.under = new String[] { "720p, all low", "720p, sharp", "1080p, shadows", "each by itself" };
        p.add(OptionsMenu.flag(prefs, "Resolution", both, HIGH_RES, false, "720p", "1080p")).starts()
                .says("How many pixels the game draws. 1080p looks sharper.", "Sharpness, and the work for the graphics chip.", "720p.", "1080p is more than twice as many pixels.");
        p.add(OptionsMenu.flag(prefs, "Textures", both, HIGH_TEXTURES, false, "Low", "High")).starts()
                .says("How detailed characters, clothes and places look, also far away.", "Picture detail and memory.", "Low.", "");
        p.add(OptionsMenu.flag(prefs, "Smooth edges", both, HIGH_QUALITY, false, "Off", "On")).starts()
                .says("Softens jagged lines around characters and objects (anti-aliasing).", "Edges. Little work for the graphics chip.", "Off.", "");
        p.add(OptionsMenu.flag(prefs, "Shadows", both, SHADOWS, false, "Simple", "Full")).starts()
                .says("Full adds real shadows under characters.", "Shadows. Little work for the graphics chip.", "Simple.", "");
        p.add(OptionsMenu.flag(prefs, "Ambient shading", both, SHADING, false, "Off", "On")).starts()
                .says("Darkens corners and creases a little (HDAO).", "Depth in the picture, and a lot of work for the graphics chip.", "Off.",
                        "The heaviest option here. If the game slows down, turn this off first.");
        for (OptionsMenu.Row o : p.all) if (o != preset) under(o, preset, sets.length, prefs, OWN_PICTURE, true);
        if (Driver.here(this)) p.add(Driver.row(this));
        p.add(OptionsMenu.flag(prefs, "FPS counter", both, HIDE_FPS, false, "Shown", "Hidden")).starts()
                .says("The small frame rate readout in the corner of the top screen.", "Only what you see. The game runs the same.", "", "While playing, tap that corner to show or hide it.");

        if (BattlePanel.findDisplay(this, getDisplay()) != null) {
            p = new OptionsMenu.Page("Dual Screen");
            m.pages.add(p);
            OptionsMenu.Row lay = new OptionsMenu.Row("Layout", x).picks(0, () -> {
                if (prefs.getBoolean(OWN_LAYOUT, false)) return 2;
                boolean map = prefs.getBoolean(HIDE_MAP, true);
                int first = prefs.getInt(FIRST_PAGE, 4);
                if (prefs.getInt(BATTLE_LAYOUT, 0) == 1) return !map && first == 0 ? 1 : 2;
                return prefs.getBoolean(HIDE_HUD, true) && map && first == 4 && prefs.getBoolean(PAGES_X[4], true) ? 0 : 2;
            }, i -> {
                if (i == 2) { prefs.edit().putBoolean(OWN_LAYOUT, true).apply(); return; }
                SharedPreferences.Editor e = prefs.edit().putBoolean(OWN_LAYOUT, false).putInt(BATTLE_LAYOUT, i).putBoolean(HIDE_HUD, i == 0).putBoolean(HIDE_MAP, i == 0).putInt(FIRST_PAGE, i == 0 ? 4 : 0);
                if (i == 0) e.putBoolean(PAGES_X[4], true);
                e.apply();
            }, LayoutDemo.NAME).starts();
            lay.preset = true;
            lay.demo = new LayoutDemo(this);
            lay.first = () -> prefs.getBoolean(PAGES_X[prefs.getInt(FIRST_PAGE, 4)], true) ? prefs.getInt(FIRST_PAGE, 4) : 0;
            lay.seen = () -> new boolean[] { prefs.getInt(BATTLE_LAYOUT, 0) == 1, prefs.getBoolean(HIDE_HUD, true),
                    prefs.getBoolean(HIDE_MAP, true) && prefs.getBoolean(PAGES_X[4], true) };
            p.add(lay.says("Where things go on the two screens. Choose Custom to set each part yourself.",
                    "FFX, in battles and while walking around.", "", ""));
            final int at = p.all.size();
            p.add(new OptionsMenu.Row("Battle layout", x)).picks(0, () -> prefs.getInt(BATTLE_LAYOUT, 0) == 1 ? 1 : 0,
                            i -> prefs.edit().putInt(BATTLE_LAYOUT, i).apply(), "Full", "Spotlight").starts()
                    .says("Full shows the party, the turn order and the enemies. Spotlight gives the whole bottom screen to the enemies, their weakness first.",
                            "Battles in FFX. The top screen stays the same.", "", "Tap an enemy to see its details, in either layout.");
            p.add(OptionsMenu.flag(prefs, "Battle info on top", x, HIDE_HUD, false, true, "Shown", "Hidden")).starts()
                    .says("Hidden takes the party's HP and MP and the turn order off the top screen. The bottom screen shows them.",
                            "Battles in FFX, with the Full layout. Spotlight doesn't show the party, so there they stay on top.", "",
                            "Commands and damage numbers stay on the top screen.");
            p.add(OptionsMenu.flag(prefs, "Map on top", x, HIDE_MAP, false, true, "Shown", "Hidden")).starts()
                    .says("Hidden takes the game's small map off the top screen. The Map page on the bottom screen has it, larger.",
                            "Walking around in FFX. If the Map page is off, the map stays on top.", "", "");
            p.add(OptionsMenu.flag(prefs, "Follow your aim", x, FOLLOW_AIM, true, true, "On", "Off")).starts()
                    .says("When you choose a target, the bottom screen shows that enemy by itself.", "Battles in FFX, in either layout.", "On.",
                            "You can still tap an enemy. Your tap stays until you aim at another one.");
            final int[] order = { 0, 4, 1, 2, 3 };
            p.add(new OptionsMenu.Row("First page", x)).picks(1, () -> {
                for (int i = 0; i < 5; i++) if (order[i] == prefs.getInt(FIRST_PAGE, 4)) return i;
                return 0;
            }, i -> prefs.edit().putInt(FIRST_PAGE, order[i]).apply(), "Party", "Map", "Arena", "Celestial", "Primers").starts()
                    .says("The page the bottom screen opens with.", "Outside battles in FFX.", "", "If that page is off, it opens with Party.");
            String[] pageName = { null, "Arena page", "Celestial page", "Primers page", "Map page" }, pageSays = { null,
                    "The Monster Arena: which monsters you have caught, by area.", "The celestial weapons, their crests and sigils, and where they are.",
                    "The Al Bhed Primers: which you have, and where the others are.", "The map of where you are, larger than the game's own." };
            for (int i = 1; i < 5; i++) {
                int k = order[i];
                p.add(OptionsMenu.flag(prefs, pageName[k], x, PAGES_X[k], true, true, "Shown", "Hidden")).starts()
                        .says(pageSays[k], "The bottom screen outside battles in FFX. Hidden takes its button away.", "", "The Party page is always there.");
            }
            for (int i = at; i < p.all.size(); i++) {      /* what the two layouts set, and what only Custom shows */
                OptionsMenu.Row o = p.all.get(i);
                under(o, lay, 2, prefs, OWN_LAYOUT, !o.name.equals("Follow your aim") && (!o.name.endsWith(" page") || o.name.equals("First page")));
            }
            p.add(OptionsMenu.flag(prefs, "Chests on the map", x, CHESTS, true, true, "Shown", "Hidden")).starts()
                    .says("Marks the treasure chests of the area on the Map page, and people who have something for you: gold until you have it, then grey.",
                            "The Map page in FFX.", "", "Touch one to see if you have it. Touch it again to see what it is.");
            p.add(new OptionsMenu.Row("Follow the game's menu", both)).picks(1, () -> (prefs.getBoolean(STAY_X, false) ? 0 : 1) + (prefs.getBoolean(FOLLOW_X2, false) ? 2 : 0),
                            i -> prefs.edit().putBoolean(STAY_X, (i & 1) == 0).putBoolean(FOLLOW_X2, (i & 2) != 0).apply(), "Off", "FFX", "FFX-2", "Both").starts()
                    .says("The bottom screen opens the page that fits when you open Items, Equip, the Sphere Grid, Garment Grids and other menus in the game.",
                            "The game or games you choose here. Battles always have their own page.", "",
                            "Off keeps the page you chose.");
            p.add(new OptionsMenu.Row("Brightness", both)).picks(0, () -> {
                int now = prefs.getInt(BottomLight.KEY, 0);
                for (int i = 0; i < BottomLight.LEVELS.length; i++) if (BottomLight.LEVELS[i] == now) return i;
                return 0;
            }, i -> {
                prefs.edit().putInt(BottomLight.KEY, BottomLight.LEVELS[i]).apply();
                if (bottom != null) BottomLight.apply(bottom.getWindow(), BottomLight.LEVELS[i]);
            }, "As the Thor", "100%", "75%", "50%", "25%", "10%")
                    .says("How bright the bottom screen is while this app is open. The top screen keeps its own brightness.",
                            "The bottom screen here and in both games. The Thor's own setting comes back when you leave.", "", "");
            p.add(new OptionsMenu.Row("Dim when idle", both)).picks(0, () -> {
                int now = prefs.getInt(BottomLight.IDLE, 0);
                for (int i = 0; i < BottomLight.IDLES.length; i++) if (BottomLight.IDLES[i] == now) return i;
                return 0;
            }, i -> prefs.edit().putInt(BottomLight.IDLE, BottomLight.IDLES[i]).apply(), "Never", "30 seconds", "1 minute", "3 minutes").starts()
                    .says("Turns the bottom screen down low while you play without touching it.",
                            "The bottom screen in both games. A touch, a battle or an achievement lights it up again.", "",
                            "The touch that lights it up does nothing else.");
            OptionsMenu.Row anim = OptionsMenu.flag(prefs, "Animations", both, CALM, false, "Full", "Reduced");
            final IntConsumer keep = anim.set;
            anim.set = i -> { keep.accept(i); if (bottom != null) bottom.backdrop.calm = calm(this); };
            p.add(anim).says("Reduced stops what moves only for show: floating lights, pulses and glows.",
                    "The bottom screen here and in both games. HP bars, turn gauges and damage numbers still move.", "Full.", "");
            BattlePanel.calm = calm(this);
        }

        p = new OptionsMenu.Page("Audio");
        m.pages.add(p);
        String[][] sounds = { { "Music", "The music in both games." }, { "Voice", "Speech in scenes and battles, in both games." },
                { "Sound effects", "Battle, menu and world sounds in both games." } };
        for (int k = 0; k < VOLUMES.length; k++) {
            final String key = VOLUMES[k];
            p.add(new OptionsMenu.Row(sounds[k][0] + " volume", both)).picks(LOUD.length - 1, () -> {
                int now = prefs.getInt(key, 100);
                for (int i = 0; i < LOUD.length; i++) if (LOUD[i] == now) return i;
                return LOUD.length - 1;
            }, i -> prefs.edit().putInt(key, LOUD[i]).apply(), "Off", "20%", "40%", "60%", "80%", "100%").starts()
                    .says("How loud this is, next to the other sounds.", sounds[k][1], "100%. Use the Thor's volume buttons for everything together.", "");
        }

        p = new OptionsMenu.Page("Achievements");
        m.pages.add(p);
        String who = SteamLink.account(this);
        p.add(new OptionsMenu.Row("Steam account", both)).does(who.isEmpty() ? "Sign in" : "Sign out", () -> who.isEmpty() ? "Not signed in" : "Signed in", () -> {
            if (who.isEmpty()) { fromOptions = true; options = false; awards = steamCode = true; steamGo++; }
            else SteamLink.signOut(this);
            build();
        }).says("Sign in by scanning a code with the Steam app on your phone. Your password is never typed here.",
                "Only sending achievements. Playing never needs it, with a Steam or a GOG copy.", "", "");
        if (!who.isEmpty()) {
            OptionsMenu.Row send = p.add(new OptionsMenu.Row("Send to Steam", both)).picks(1, () -> SteamLink.sending(this) ? 0 : 1, i -> sendToSteam(i == 0), "On", "Off")
                    .says("Unlocks the achievements you earn here on your Steam account too.", "Your Steam account, straight away. An unlock cannot be undone from here.", "",
                            "The game must be on your Steam account. With a GOG copy only, your achievements are still kept in this app.");
            send.keep = true;
            send.say = () -> asking ? "Asking Steam\u2026" : "";
        }
        p.add(new OptionsMenu.Row("Pop-up messages", both)).picks(0, () -> Achievements.messages(this), i -> prefs.edit().putInt(Achievements.MESSAGES, i).apply(),
                "On", "Short", "Off").starts()
                .says("The message on the bottom screen when you earn an achievement.", "Only the message. Achievements are still earned, listed and sent as before.",
                        "", "On stays for 6 seconds, Short for 3.");

        p = new OptionsMenu.Page("Mods");
        m.pages.add(p);
        java.util.List<Mods.Mod> mods = Mods.list(this);
        p.add(new OptionsMenu.Row("PS2 characters", x)).does("Open", () -> Ps2Mods.count(prefs, mods), () -> { ps2 = true; Mods.said = ""; build(); })
                .says("The PS2 heads, faces and hair for seven characters. See which ones you have, turn them on or off, and get the others.", "FFX.", "",
                        "Mods by vyacharin on Nexus Mods. You download them there, then add the zip here. Faces are simpler than on PC.");
        OptionsMenu.Row zip = p.add(new OptionsMenu.Row("Add a mod from a zip", both)).does("Choose the zip", () -> Mods.adding.isEmpty() ? "Choose" : "Adding\u2026", this::pickZip)
                .says("Choose a mod you downloaded. The app unpacks it and puts it in the list. Hold a file to choose several.", "Your copy of the game is not changed.", "", "Only zip files. A 7z or rar has to be unpacked first.");
        zip.say = () -> Mods.said;
        p.add(new OptionsMenu.Row("How to add a mod", both)).does("Show me", () -> "Open", () -> m.read("#How to add a mod\n"
                + "The easy way: download the mod as a zip, then choose Add a mod from a zip on this page.\n\n"
                + "#By hand\n"
                + "1. Download the mod and unpack it.\n"
                + "2. Go to the folder of your FFX / X-2 copy, the one with FFX.exe that you chose in this app. Make a folder named mods in it, "
                + "and copy the mod's folder into that.\n"
                + "    For example: FFX.exe, data, mods/Name of the mod\n"
                + "3. Open Options again. The mod is in the list, with its own switch.\n\n"
                + "#Good to know\n"
                + "To take a mod out, delete its folder.\n"
                + "If two mods bring the same file, the one higher in the list is used. The list goes by the folders' names.\n"
                + "Mods for the PC version that replace files can work. A program that comes with a mod (a .dll) can't run here. "
                + "What it does will be missing, except for the PS2 characters' faces, which the app does itself.\n"
                + "Files laid out as on PC, straight in data/mods, work as well.\n"
                + "Mods can also go into this app's own folder: Android/data/" + getPackageName() + "/files/mods"))
                .says("Where to put a mod, and what can work.", "", "", "");
        p.add(OptionsMenu.flag(prefs, "All mods", both, MODS, true, true, "On", "Off")).starts()
                .says("Mods replace files of the game with their own. Off turns all of them off at once and keeps their own switches.",
                        "Models, textures and other files. Your copy of the game is not changed.", "On. Without mods it does nothing.",
                        "New, with little testing so far. If a game won't start, turn this off.");
        for (Mods.Mod o : mods) {
            if (Ps2Mods.shows(o)) continue;       /* its switch is on its card */
            OptionsMenu.Row r = p.add(OptionsMenu.flag(prefs, o.name, o.game, Mods.KEY + o.id, true, true, "On", "Off")).starts()
                    .says((o.loose ? "The files lying straight in data/mods. They count as one mod." : "This mod's files, in place of the game's own.")
                                    + (o.theirs ? " In your game's folder." : " In the app's folder."),
                            o.game == x ? "FFX." : o.game == x2 ? "FFX-2." : "", "", "");
            r.keep = true;
            r.say = () -> Mods.about(prefs, mods, o);
        }
        Mods.read(mods, m::refresh);
        Mods.look(this, () -> {           /* the picked folder takes a moment */
            if (!options || menu != m) return;
            if (m.quiet() && !Mods.sign(Mods.list(this)).equals(Mods.sign(mods))) build(); else m.refresh();
        });

        p = new OptionsMenu.Page("Experimental");
        m.pages.add(p);
        p.add(OptionsMenu.flag(prefs, "Touch spherechange", x2, TOUCH_CHANGE, true, "On", "Off")).starts()
                .says("Change dresspheres in battle from the Garment Grid on the bottom screen.",
                        "Battles in FFX-2. It presses the game's own buttons, so ATB, gates and restrictions still count.",
                        "Off, unless you want to help test it.", "Not tested yet in boss battles, or with Curse or Petrify.");
        if (BuildConfig.FOLDER_TEST)   /* not for players until the movement in between is there (docs/60fps.md) */
            p.add(OptionsMenu.flag(prefs, "60 fps test", x, FPS60, true, "On", "Off")).starts()
                    .says("Shows 60 pictures a second in FFX. It does not look smoother yet: each picture is shown twice.",
                            "The field and battles in FFX. Menus, movies and Turbo stay as they are.", "Off, unless you want to help test it.",
                            "Uses more power. Where the device can't keep up, the game runs slow.");

        p = new OptionsMenu.Page("System");
        m.pages.add(p);
        if (!Updater.ON)
            p.add(new OptionsMenu.Row("App version", both)).says("The version of this app. Please include it when you report a problem.", "", "", "").value = () -> BuildConfig.VERSION_NAME;
        else {
            OptionsMenu.Row up = p.add(new OptionsMenu.Row("Version and updates", both)).does("Check now",
                    () -> BuildConfig.VERSION_NAME + (Updater.state == Updater.State.IDLE && Updater.problem.isEmpty() ? "" : "  \u00B7  " + updateState()), () -> {
                if (Updater.state == Updater.State.FOUND) { options = false; left = true; build(); updatePressed(); }
                else Updater.look(this, true);
            }).says("The version of this app; please include it when you report a problem. Checking looks for a newer one on its GitHub page, and you choose whether to download it.",
                    "This app only. Your saves, settings and game files are kept.", "", "");
            up.say = () -> Updater.problem;
            p.add(OptionsMenu.flag(prefs, "Look for updates", both, Updater.AUTO, true, true, "On", "Off"))
                    .says("Looks for a newer version each time the app opens, and shows a button on the start screen when there is one.",
                            "Nothing is downloaded until you say so. Nothing about you, your saves or your games is sent.", "On.", "");
        }
        p.add(new OptionsMenu.Row("What's new", both)).does("Show", () -> "Show", () -> showNews())
                .says("What changed in this version of the app.", "It also shows once after an update.", "", "");
        p.add(new OptionsMenu.Row("Add saves", both)).does("Choose files", () -> "Choose files", this::pickSaves)
                .says("Brings saves from your PC into the games. Copy the files to this device first, then choose them here.",
                        "On a PC they are in Documents, SQUARE ENIX, FINAL FANTASY X&X-2 HD Remaster: ffx_001, ffx2_001 and so on. Steam and GOG saves both work.", "",
                        "Each becomes one more save in the list. Your own saves are never replaced.");
        OptionsMenu.Row f = p.add(new OptionsMenu.Row("Check game files", both)).does("Check now", () -> each(fileState(Games.FFX), fileState(Games.FFX2)),
                        this::checkAgain)
                .says("Reads your copies of both games again and compares them with the originals from Steam or GOG.",
                        "Nothing is changed. It only looks for missing, incomplete or changed files.", "", "");
        f.say = () -> {
            StringBuilder t = new StringBuilder();
            boolean fine = true;
            for (Games.Game g : Games.ALL) {
                GameFiles.Result r = checked.get(g);
                if (r == null) return "";
                if (!r.note.isEmpty()) t.append(t.length() > 0 ? " " : "").append(g == Games.FFX ? "FFX" : "FFX-2").append(": this copy ").append(r.note);
                fine &= r.note.isEmpty() && looked.contains(g);
            }
            return t.length() > 0 ? t.toString() : fine ? "Checked just now: everything is as it should be." : "";
        };
        if (BuildConfig.PLAY_FOLDER)
            p.add(new OptionsMenu.Row("Games play from", both)).does("Choose a folder", () -> each(playsFrom(Games.FFX), playsFrom(Games.FFX2)),
                            () -> { if (!BuildService.running) pickFolder(); })
                    .says("Where the games' big files are: in the folder you chose, or copied into the app.",
                            "Choose a folder again to change it, or if you moved it.", "", "SD cards and USB drives have had little testing.");
        p.add(new OptionsMenu.Row("Credits", both)).does("Open credits", () -> "Open", () -> m.read(credits()))
                .says("The free software inside this app and its licences.", "", "", "");
        OptionsMenu.Row all = p.add(new OptionsMenu.Row("Restore all defaults", both))
                .says("Puts every setting in every category back to how it came. You see the list and confirm first.",
                        "Settings only. Saves, game files, achievements and your Steam account stay.", "", "");
        all.apart = true;

        card = null;
        cardX2 = null;
        showBottom();
        m.alone = bottom == null;
        if (bottom != null) bottom.setOver(m.info = new OptionsMenu.Info(bottom.getContext(), m));
        backdrop.setGame(shownGame);
        root.addView(m, new FrameLayout.LayoutParams(-1, -1));
        m.ready();
        m.requestFocus();
    }

    private boolean ps2;                  /* the PS2 characters over the Options menu */
    private Ps2Mods ps2View;

    private void showPs2() {
        Ps2Mods v = ps2View = new Ps2Mods(this, getSharedPreferences(PREFS, MODE_PRIVATE), Mods.list(this), page -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(page))); }
            catch (android.content.ActivityNotFoundException e) { android.widget.Toast.makeText(this, "This device has no browser.", android.widget.Toast.LENGTH_LONG).show(); }
        }, this::pickZip, () -> { ps2 = false; ps2View = null; build(); });
        card = null;
        cardX2 = null;
        shownGame = 0;
        showBottom();
        if (bottom != null) { bottom.setGame(0); bottom.setOver(v.info = new Ps2Mods.Info(bottom.getContext(), v)); }
        backdrop.setGame(0);
        root.addView(v, new FrameLayout.LayoutParams(-1, -1));
        v.requestFocus();
        Mods.look(this, () -> { if (ps2View == v) v.show(Mods.list(this)); });
    }

    private static final int SAVES = 7443;

    private void pickSaves() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                /* the storage's Download folder: the "Downloads" place leaves out files that came by cable */
                .putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                        android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download"));
        try { startActivityForResult(i, SAVES); }
        catch (android.content.ActivityNotFoundException e) { android.widget.Toast.makeText(this, "This device has no file picker.", android.widget.Toast.LENGTH_LONG).show(); }
    }

    /** What this version brought: after an update, once, and from the Options menu. */
    private static final String NEWS = "\u2022 Cheats and difficulty, in Options. With two screens you can also switch them while you play.\n"
            + "\u2022 Skip a scene in FFX: press Select and R2 together.\n"
            + "\u2022 Vibration.\n"
            + "\u2022 Add saves from your PC: Options, System.\n"
            + "\u2022 Another graphics driver to choose, for devices whose own can't run the games.\n"
            + "\u2022 The game folder is found in more places.\n"
            + "\nIf a game says it needs an update, let it: your saves are kept.";

    private void showNews() {
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("What's new").setMessage(NEWS).setPositiveButton("OK", null).show();
    }

    private void pickZip() {
        if (!Mods.adding.isEmpty()) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "application/zip", "application/x-zip-compressed", "application/octet-stream" });
        // Downloads, the newest first, is where a browser leaves the zip; without this the picker opens wherever it was last.
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                android.provider.DocumentsContract.buildRootUri("com.android.providers.downloads.documents", "downloads"));
        try { startActivityForResult(i, ZIP); }
        catch (android.content.ActivityNotFoundException e) { android.widget.Toast.makeText(this, "This device has no file picker.", android.widget.Toast.LENGTH_LONG).show(); }
    }

    /** The mods are unpacked: whether the downloads may go. */
    private void askZips() {
        java.util.List<android.net.Uri> l = Mods.spare;
        if (l.isEmpty() || !Mods.adding.isEmpty() || isFinishing() || isDestroyed() || paused) return;
        Mods.spare = new java.util.ArrayList<>();
        boolean one = l.size() == 1;
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(one ? "Delete the zip?" : "Delete the " + l.size() + " zips?")
                .setMessage((one ? "The mod is in the app now, so the zip you downloaded is not needed any more." : "The mods are in the app now, so the zips you downloaded are not needed any more.")
                        + " Deleting can't be undone; you would have to download " + (one ? "it" : "them") + " again.")
                .setPositiveButton("Delete", (d, w) -> Mods.deleteZips(this, l, () -> { if (options && !isFinishing() && !isDestroyed() && !paused) build(); }))
                .setNegativeButton("Keep", null).show();
    }

    /** Two answers in one line: once when they are the same. */
    private static String each(String x, String x2) { return x.equals(x2) ? x : "FFX: " + x + "  \u00B7  X-2: " + x2; }

    private String playsFrom(Games.Game g) { return BigFile.picked(new File(Games.folder(this), g.data)) ? "Your folder" : "The app's copy"; }

    /** A line that shows only while its preset is on Custom, or while it differs from how it came and the preset does not set it.
     *  Changing it makes the preset Custom, so it does not disappear under the player's hand. */
    private static void under(OptionsMenu.Row o, OptionsMenu.Row preset, int custom, SharedPreferences prefs, String own, boolean covered) {
        o.sub = true;
        o.covered = covered;
        o.only = () -> preset.get.getAsInt() == custom || !covered && o.get.getAsInt() != o.def;
        IntConsumer set = o.set;
        o.set = i -> { set.accept(i); prefs.edit().putBoolean(own, true).apply(); };
    }

    /** What is known of a game's files, in a few words. */
    private String fileState(Games.Game g) {
        if (BuildConfig.ON_DEVICE && BuildService.running) return "Busy";
        GameFiles.Result r = files(g);
        if (r == null) return "Checking\u2026";
        if (!r.ok) return new File(Games.folder(this), g.exe).isFile() ? "Needs attention" : "Not found";
        return (r.store.isEmpty() ? "Your" : r.store) + " copy, ready";
    }

    /** The whole check once more, whatever was known. */
    private final java.util.Set<Games.Game> looked = new java.util.HashSet<>();
    private void checkAgain() {
        if (checking || BuildConfig.ON_DEVICE && BuildService.running) return;
        for (Games.Game g : Games.ALL) {
            getSharedPreferences("files", MODE_PRIVATE).edit().remove(g.lib).apply();
            checked.remove(g);
            looked.add(g);
        }
        files(Games.FFX);          /* the other one when the menu is drawn again after it */
    }

    /** The open source parts, then their licences in full where the app carries them. */
    private String credits() {
        StringBuilder s = new StringBuilder("#FINAL FANTASY X / X-2\n\u00A9 SQUARE ENIX. This app has none of the game's files: it runs your own copy.\n\n" + Ps2Mods.CREDITS + "\n#Free software in this app\n"
                + "pcrecomp - MIT\nSDL2 - zlib licence\nlibvpx, libogg, libvorbis - BSD\nJavaSteam - MIT\nProtocol Buffers - BSD\n"
                + "Bouncy Castle - Bouncy Castle licence (MIT style)\nZXing, Kotlin and its coroutines, Ktor, OkHttp, Okio, Apache Commons - Apache 2.0\n"
                + (new java.io.File(getApplicationInfo().nativeLibraryDir, "libturnipz.so").isFile() ? "TurnipZ by Charlie Sanz, from Mesa's Turnip driver - MIT\nlibadrenotools by Billy Laws - BSD\n" : ""));
        try (java.io.InputStream in = getAssets().open("licenses.txt")) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            s.append("LLVM, clang and lld, Python and the smaller parts they need: below\n\n#Licences\n").append(new String(o.toByteArray(), StandardCharsets.UTF_8)
                    .replaceAll("={20,}\\n(.*)\\n={20,}", "#$1"));
        } catch (java.io.IOException e) { /* an app without the build tools has no such file */ }
        return s.toString();
    }

    private boolean asking, fromOptions;   /* fromOptions: Back in the achievements returns to the menu */

    /** Send to Steam, on or off; on asks Steam first, and shows what it would unlock. */
    private void sendToSteam(boolean on) {
        if (!on) { SteamLink.sending(this, false); build(); return; }
        if (asking) return;
        asking = true;
        new Thread(() -> {
            try {
                SteamLink.Look l = SteamLink.sync(getApplicationContext(), false);
                runOnUiThread(() -> { asking = false; askSend(l); });
            } catch (SteamLink.Problem e) { runOnUiThread(() -> { asking = false; steamSays(e.getMessage()); }); }
            catch (Throwable e) { runOnUiThread(() -> { asking = false; steamSays("Something went wrong talking to Steam"); }); }
        }).start();
    }

    /** The Achievements page: a button for each game, its list on the right. */
    private boolean awards;
    private Games.Game awardsOf = Games.FFX;

    /* Steam: signing in shows a code in the list's place; steamGo counts, so a closed page's thread stops */
    private boolean steamCode;
    private int steamGo;

    private void steamButtons(LinearLayout panel) {
        String who = SteamLink.account(this);
        Button b = optionButton();
        panel.addView(b);
        if (who.isEmpty()) {
            b.setText(steamCode ? "Cancel signing in" : "Sign in to Steam");
            b.setOnClickListener(v -> { steamGo++; steamCode = !steamCode; build(); });
            return;
        }
        b.setText("Send to Steam:  " + (SteamLink.sending(this) ? "On" : "Off"));
        b.setOnClickListener(v -> {
            if (!SteamLink.sending(this)) { b.setEnabled(false); b.setText("Asking Steam\u2026"); }
            sendToSteam(!SteamLink.sending(this));
        });
        Button out = optionButton();
        out.setText("Sign out of Steam");
        out.setOnClickListener(v -> { SteamLink.signOut(this); build(); });
        panel.addView(out);
    }

    private void steamSays(String what) {
        if (isFinishing() || isDestroyed()) return;
        steamCode = false;
        build();
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Steam").setMessage(what).setPositiveButton("OK", null).show();
    }

    /** Before the first send: what it would unlock on the account. */
    private void askSend(SteamLink.Look l) {
        if (isFinishing() || isDestroyed()) return;
        StringBuilder s = new StringBuilder("Steam already has " + l.onSteam.size() + " of these.\n\n");
        if (l.missing.isEmpty()) s.append("Nothing to send now. From here on, each one you earn is unlocked on your Steam account too.");
        else {
            s.append("Turning this on unlocks ").append(l.missing.size()).append(" on your Steam account now. That can't be undone here:\n");
            for (String n : l.missing) s.append("\n").append(Achievements.byName(n)[1]);
            s.append("\n\nEach one you earn later is sent too.");
        }
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Send achievements to Steam?").setMessage(s)
                .setPositiveButton("Turn on", (d, w) -> { SteamLink.sending(this, true); SteamLink.later(this); build(); })
                .setNegativeButton("Not now", (d, w) -> build()).setOnCancelListener(d -> build()).show();
    }

    /** The sign-in code, in the list's place. */
    private View steamCodePage() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(24), dp(16), dp(24), dp(16));
        TextView say = text("Open the Steam app on your phone.\nTap Steam Guard, then scan this code.", 18, Color.WHITE);
        final boolean[][][] sq = { null };
        View code = new View(this) {
            final Paint p = new Paint();
            @Override protected void onDraw(Canvas c) {
                boolean[][] m = sq[0];
                c.drawColor(m == null ? Color.rgb(60, 60, 70) : Color.WHITE);
                if (m == null || m.length == 0) return;
                p.setColor(Color.BLACK);
                int n = m.length, k = Math.max(1, getWidth() / (n + 4)), at = (getWidth() - k * n) / 2;
                for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) if (m[y][x]) c.drawRect(at + x * k, at + y * k, at + x * k + k, at + y * k + k, p);
            }
        };
        box.addView(say);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(230), dp(230));
        lp.topMargin = lp.bottomMargin = dp(14);
        box.addView(code, lp);
        box.addView(text("Your password is never typed here.\nNothing is sent to Steam until you turn it on.", 15, Color.rgb(222, 226, 236)));
        final int go = ++steamGo;
        final Context app = getApplicationContext();
        new Thread(() -> {
            String[] end = { null };
            boolean in = false;
            try { in = SteamLink.signIn(app, m -> runOnUiThread(() -> { sq[0] = m; code.invalidate(); }), () -> go != steamGo); }
            catch (SteamLink.Problem e) { end[0] = e.getMessage(); }
            catch (Throwable e) { end[0] = "Something went wrong talking to Steam"; android.util.Log.w("ffx", "steam sign-in", e); }
            final boolean ok = in;
            runOnUiThread(() -> {
                if (go != steamGo || isDestroyed()) return;
                steamCode = false;
                if (ok) build(); else steamSays(end[0] == null ? "Signing in stopped" : end[0]);
            });
        }, "steam-code").start();
        return box;
    }

    private void awards(LinearLayout panel) {
        TextView head = text("ACHIEVEMENTS", 20, GOLD);
        head.setLetterSpacing(0.15f);
        head.setPadding(0, 0, 0, dp(6));
        panel.addView(head, panel.getChildCount() - 1);
        for (Games.Game g : Games.ALL) {
            Button b = frameButton(g.title + "\n" + Achievements.earned(this, g).size() + " of " + Achievements.of(g).length, 17, true);
            b.setOnClickListener(v -> { awardsOf = g; steamCode = false; steamGo++; build(); });
            panel.addView(b);
            if (g == awardsOf) b.post(b::requestFocus);
        }
        steamButtons(panel);
        Button back = optionButton();
        back.setText("Back");
        ((LinearLayout.LayoutParams) back.getLayoutParams()).topMargin = dp(18);
        back.setOnClickListener(v -> onBackPressed());
        panel.addView(back);
    }

    /** One game's achievements, the earned ones first (the newest on top). Right on the pad goes to
     *  the list, and up and down scroll it. */
    private View awardList() {
        java.util.Map<String, Long> got = Achievements.earned(this, awardsOf);
        List<String[]> l = new ArrayList<>(java.util.Arrays.asList(Achievements.of(awardsOf)));
        l.sort((a, b) -> Long.compare(got.containsKey(b[0]) ? got.get(b[0]) + 1 : 0, got.containsKey(a[0]) ? got.get(a[0]) + 1 : 0));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(14), dp(24), dp(20));
        for (String[] a : l) {
            boolean on = got.containsKey(a[0]);
            LinearLayout one = new LinearLayout(this);
            one.setOrientation(LinearLayout.VERTICAL);
            one.setPadding(dp(16), dp(9), dp(16), dp(10));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(on ? Color.argb(225, 58, 44, 20) : Color.argb(205, 16, 18, 34));
            bg.setCornerRadius(dp(4));
            bg.setStroke(dp(1.5f), on ? GOLD : BORDER);
            one.setBackground(bg);
            LinearLayout top = new LinearLayout(this);
            TextView name = text(a[1], 19, on ? Color.rgb(255, 226, 150) : Color.WHITE);
            name.setGravity(Gravity.START);
            top.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            if (on) {
                long t = got.get(a[0]);
                top.addView(text(t > 0 ? java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(new java.util.Date(t * 1000)) : "Earned", 15, GOLD));
            }
            one.addView(top);
            TextView what = text(Achievements.what(a, on), 16, Color.rgb(222, 226, 236));
            what.setGravity(Gravity.START);
            one.addView(what);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            box.addView(one, lp);
        }
        android.widget.ScrollView s = new android.widget.ScrollView(this);
        s.setFocusable(true);
        s.addView(box);
        return s;
    }

    /** The device\'s Back key in the Options menu goes back to the games. */
    @Override
    public void onBackPressed() {
        if (options && ps2 && ps2View != null) { ps2View.back(); return; }
        if (options && menu != null) { menu.back(); return; }
        if (awards) { awards = steamCode = false; steamGo++; options = fromOptions; fromOptions = false; build(); return; }
        super.onBackPressed();
    }

    private void finishPanel(LinearLayout panel, LinearLayout row, StringBuilder notes, Button first) {

        panel.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));
        panel.addView(ornament());
        TextView foot = text("Your own " + (store.isEmpty() ? "" : store + " ") + "copy, recompiled to run natively\nFINAL FANTASY X / X-2 \u00A9 SQUARE ENIX", 11,
                Color.rgb(170, 170, 178));
        foot.setPadding(0, dp(8), 0, 0);
        panel.addView(foot);

        if (awards) { showBottom(); row.addView(steamCode ? steamCodePage() : awardList(), new LinearLayout.LayoutParams(0, -1, 0.64f)); return; }
        // the right side: the title, and what is missing if anything is
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setGravity(Gravity.END);
        side.setPadding(dp(24), dp(40), dp(48), dp(24));
        row.addView(side, new LinearLayout.LayoutParams(0, -1, 0.64f));
        TextView title = text("FINAL FANTASY X | X-2", 40, Color.WHITE);
        title.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC));
        title.setShadowLayer(dp(10), 0, 0, Color.argb(220, 120, 170, 255));
        title.setGravity(Gravity.END);
        title.setPadding(0, 0, dp(14), 0);   /* the slanted last letter and its glow reach past the text's width */
        title.setMaxLines(1);   /* one line: smaller on a narrow screen */
        title.setAutoSizeTextTypeUniformWithConfiguration(20, 40, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        side.addView(title);
        TextView sub = text("HD Remaster", 22, Color.rgb(205, 215, 235));
        sub.setTypeface(Typeface.create(Typeface.SERIF, Typeface.ITALIC));
        sub.setLetterSpacing(0.15f);
        sub.setGravity(Gravity.END);
        sub.setPadding(0, 0, dp(14), 0);
        side.addView(sub);
        if (notes.length() > 0) {
            TextView n = text(notes.toString().trim(), 14, Color.rgb(240, 210, 160));
            n.setGravity(Gravity.END);
            n.setPadding(0, dp(40), 0, 0);
            side.addView(n);
        }
        if (BuildConfig.ON_DEVICE && BuildService.running) side.addView(progress());
        else if (Updater.ON) side.addView(updateBox());
        showUpdate();
        card = null;
        cardX2 = null;
        showBottom();
        if ((save != null || savesX2.length > 0) && bottom == null) {   /* no second screen: the selected game's save at the bottom right */
            side.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));
            FrameLayout both = new FrameLayout(this);
            if (save != null) {
                card = new StartArt.SaveCard(this, save);
                ((StartArt.SaveCard) card).show(save, saveIndex, saves.length);
                both.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
            }
            if (savesX2.length > 0) {
                cardX2 = new StartArt.X2Card(this, savesX2[saveIndexX2], saveIndexX2, savesX2.length, dp(290));
                cardX2.setAlpha(0f);
                both.addView(cardX2, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
            }
            side.addView(both, new LinearLayout.LayoutParams(-2, -2));
        }
        if (first != null && !awards) first.requestFocus();
    }

    // ---------------------------------------------------------------- the public APK: files and builds

    private static final int PICK = 1, ZIP = 2;

    /** The game is played from a folder that can't be reached now, and the rest of it is here. */
    private boolean away(Games.Game g) {
        File vbf = new File(Games.folder(this), g.data);
        return BigFile.picked(vbf) && !BigFile.there(vbf) && new File(Games.folder(this), g.exe).isFile();
    }

    /** The folder of the user's own copy, chosen in Android's own picker. */
    private void pickFolder() {
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Your own copy of the game")
                .setMessage("Copy FINAL FANTASY FFX&FFX-2 HD Remaster from your Steam or GOG install to this device or an SD card first"
                        + " (FFX.exe, the DLLs, data and magicFiles; about 21 GB for FFX). Then choose that folder. "
                        + (BuildConfig.PLAY_FOLDER ? "It is only read. A card or drive has to be exFAT. Next you choose whether to play from there or to copy the files into the app."
                        : "It is only read: the app makes its own copy."))
                .setPositiveButton("Choose the folder", (d, w) -> {
                    try {
                        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK);
                    } catch (android.content.ActivityNotFoundException e) {
                        android.widget.Toast.makeText(this, "This device has no folder picker.", android.widget.Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Not now", null).show();
    }

    @Override
    protected void onActivityResult(int what, int result, Intent data) {
        super.onActivityResult(what, result, data);
        if (what == ZIP && result == RESULT_OK && data != null) {
            java.util.List<android.net.Uri> zips = new java.util.ArrayList<>();
            android.content.ClipData many = data.getClipData();
            if (many != null) for (int i = 0; i < many.getItemCount(); i++) { if (many.getItemAt(i).getUri() != null) zips.add(many.getItemAt(i).getUri()); }
            else if (data.getData() != null) zips.add(data.getData());
            if (!zips.isEmpty()) Mods.add(this, zips, () -> { Ps2Mods.point(Mods.said); if (options && !isFinishing() && !isDestroyed() && !paused) { build(); askZips(); } });
            return;
        }
        if (what == SAVES) {
            java.util.List<android.net.Uri> l = new java.util.ArrayList<>();
            android.content.ClipData some = data == null ? null : data.getClipData();
            if (some != null) for (int i = 0; i < some.getItemCount(); i++) { if (some.getItemAt(i).getUri() != null) l.add(some.getItemAt(i).getUri()); }
            else if (data != null && data.getData() != null) l.add(data.getData());
            if (result == RESULT_OK && !l.isEmpty())
                new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Add saves").setMessage(Saves.add(this, l)).setPositiveButton("OK", null).show();
            return;
        }
        if (what != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
        getContentResolver().takePersistableUriPermission(data.getData(), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        String folder = data.getData().toString();
        if (options) { options = false; left = true; }   /* how it goes, and what is wrong, shows on the start screen */
        if (!BuildConfig.PLAY_FOLDER) { BuildService.start(this, BuildService.FOLDER, folder); build(); return; }
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Play from this folder?")
                .setMessage("Play from this folder: the big file stays where it is and only about 1 GB is copied. Keep the folder where it is, and never take"
                        + " out the card or drive while you play: Android then closes the game, and what you did since your last save is lost."
                        + " SD cards and USB drives have had little testing.\n\nCopy into the app: everything is copied, about 21 GB for FFX and 18 GB for FFX-2.")
                .setPositiveButton("Play from here", (d, w) -> { BuildService.start(this, BuildService.PLAY, folder); build(); })
                .setNeutralButton("Copy into the app", (d, w) -> { BuildService.start(this, BuildService.FOLDER, folder); build(); })
                .setNegativeButton("Not now", null).show();
    }

    private void askBuild(Games.Game g) {
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle((OnDevice.outdated(this, g) ? "Update " : "Build ") + g.title)
                .setMessage(Driver.warning(this) + (OnDevice.outdated(this, g) ? "The app was updated and has to put the game together again. Mostly this takes a minute;"
                        + " after a bigger update, as long as the first time. Your saves are kept."
                        : "The app now makes the game from your own files. It is done once and takes a while. The device gets warm: keep it plugged in,"
                        + " with room for air. You can turn the screen off, and a build that is stopped goes on where it was."))
                .setPositiveButton(OnDevice.outdated(this, g) ? "Update" : "Build", (d, w) -> { BuildService.start(this, BuildService.GAME, g.exe); build(); })
                .setNegativeButton("Not now", null).show();
    }

    /** What is being done, a bar and the percent, kept up to date; the screen is built again at the end. */
    private View progress() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(60), dp(40), 0, 0);
        TextView what = text("", 20, Color.WHITE), more = text("", 14, Color.rgb(240, 210, 160));
        what.setGravity(Gravity.END);
        more.setGravity(Gravity.END);
        android.widget.ProgressBar bar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(GOLD));
        box.addView(what);
        box.addView(bar, new LinearLayout.LayoutParams(-1, dp(24)));
        box.addView(more);
        box.post(new Runnable() {
            @Override public void run() {
                if (!box.isAttachedToWindow()) return;
                if (!BuildService.running) { checked.clear(); build(); return; }
                what.setText(BuildService.title);
                bar.setProgress(BuildService.thousandths);
                more.setText(BuildService.text + "   " + BuildService.thousandths / 10 + "%");
                box.postDelayed(this, 500);
            }
        });
        return box;
    }

    // ---------------------------------------------------------------- the public APK: its own updates

    private Button updateButton;
    private LinearLayout updateBox;
    private TextView updateWhat, updateMore;
    private android.widget.ProgressBar updateBar;

    /** How the download goes, or why it did not work; empty until there is something to say. */
    private View updateBox() {
        updateBox = new LinearLayout(this);
        updateBox.setOrientation(LinearLayout.VERTICAL);
        updateBox.setPadding(dp(60), dp(40), 0, 0);
        updateWhat = text("", 20, Color.WHITE);
        updateWhat.setGravity(Gravity.END);
        updateMore = text("", 15, Color.rgb(240, 210, 160));
        updateMore.setGravity(Gravity.END);
        updateBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        updateBar.setMax(1000);
        updateBar.setProgressTintList(android.content.res.ColorStateList.valueOf(GOLD));
        updateBox.addView(updateWhat);
        updateBox.addView(updateBar, new LinearLayout.LayoutParams(-1, dp(24)));
        updateBox.addView(updateMore);
        return updateBox;
    }

    /** The button and the box as the update stands; nothing else on the screen changes. */
    private void showUpdate() {
        if (!BuildConfig.ON_DEVICE || updateButton == null || updateBox == null || options || awards) return;
        Updater.State s = Updater.state;
        boolean loading = s == Updater.State.LOADING, installing = s == Updater.State.INSTALLING;
        boolean there = !BuildService.running && (s == Updater.State.FOUND || loading || installing);
        if (!there && updateButton.isFocused() && optButton != null) optButton.requestFocus();
        updateButton.setVisibility(there ? View.VISIBLE : View.GONE);
        updateButton.setText(loading ? "Stop the download" : installing ? "Installing\u2026" : "Update to " + Updater.version);
        updateButton.setAlpha(installing ? 0.45f : 1f);
        String said = there && s == Updater.State.FOUND ? Updater.problem : "";
        updateBox.setVisibility(loading || installing || !said.isEmpty() ? View.VISIBLE : View.GONE);
        updateBar.setVisibility(loading || installing ? View.VISIBLE : View.GONE);
        updateWhat.setText(loading ? "Downloading version " + Updater.version : installing ? "Android asks you before it installs" : said);
        long all = Math.max(1, Updater.size);
        updateBar.setProgress(installing ? 1000 : (int) (Updater.got * 1000 / all));
        updateMore.setText(loading ? Updater.got / 1000000 + " of " + (all + 500000) / 1000000 + " MB" : "");
        if (loading) { updateBox.removeCallbacks(updateTick); updateBox.postDelayed(updateTick, 300); }
    }
    private final Runnable updateTick = () -> { if (updateBox != null && updateBox.isAttachedToWindow()) showUpdate(); };

    private void updatePressed() {
        if (Updater.state == Updater.State.LOADING) { Updater.cancel(); return; }
        if (Updater.state != Updater.State.FOUND) return;
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Version " + Updater.version + " is out")
                .setMessage("You have " + BuildConfig.VERSION_NAME + ". The download is " + (Updater.size + 500000) / 1000000 + " MB.\n\n"
                        + "Android asks you before it installs. The first time, it also asks you to allow this app to install updates.\n\n"
                        + "Your saves, settings and game files are kept. Save and close your game first.")
                .setPositiveButton("Download", (d, w) -> Updater.load(this))
                .setNeutralButton("What's new", (d, w) -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Updater.page))); }
                    catch (android.content.ActivityNotFoundException e) { /* no browser */ }
                })
                .setNegativeButton("Not now", null).show();
    }

    /** The Options line about updates, in a few words. */
    private String updateState() {
        switch (Updater.state) {
            case LOOKING: return "Looking\u2026";
            case NEWEST: return "Up to date";
            case FOUND: return Updater.version + " is out";
            case LOADING: case INSTALLING: return "Updating\u2026";
            default: return Updater.problem.isEmpty() ? "Check now" : "Not reached";
        }
    }

    private static final int[] IDLE = { Color.rgb(58, 58, 64), Color.rgb(20, 20, 24), Color.rgb(12, 12, 16) };
    private static final int[] LIT = { Color.rgb(96, 74, 38), Color.rgb(48, 34, 16), Color.rgb(18, 14, 10) };

    /** A launcher-style button: a dark frame with a thin border, warm and gold-edged when selected. */
    private Button frameButton(String label, int sp, boolean enabled) {
        Button btn = new Button(this);
        btn.setAllCaps(false);
        btn.setText(label);
        btn.setTextSize(sp);
        btn.setTextColor(TEXT);
        btn.setTypeface(Typeface.create(Typeface.SERIF, Typeface.NORMAL));
        btn.setLetterSpacing(0.06f);
        btn.setShadowLayer(dp(3), 0, 0, Color.BLACK);
        btn.setStateListAnimator(null);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, IDLE);
        bg.setCornerRadius(dp(3));
        bg.setStroke(dp(1.5f), BORDER);
        btn.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        btn.setLayoutParams(lp);
        btn.setPadding(dp(12), dp(14), dp(12), dp(14));
        btn.setOnFocusChangeListener((v, has) -> {
            bg.setColors(has ? LIT : IDLE);
            bg.setStroke(dp(has ? 2.5f : 1.5f), has ? GOLD : BORDER);
        });
        if (!enabled) { btn.setEnabled(false); btn.setAlpha(0.45f); }
        return btn;
    }

    private Button optionButton() {
        Button btn = frameButton("", 15, true);
        ((LinearLayout.LayoutParams) btn.getLayoutParams()).topMargin = dp(8);
        btn.setPadding(dp(12), dp(8), dp(12), dp(8));
        return btn;
    }

    /** A thin line that fades out at both ends, with a small diamond in the middle. */
    private View ornament() {
        View v = new View(this) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                float w = getWidth(), h = getHeight(), y = h / 2;
                p.setShader(new LinearGradient(0, 0, w, 0, new int[] { Color.TRANSPARENT, Color.rgb(190, 190, 200), Color.TRANSPARENT },
                        null, Shader.TileMode.CLAMP));
                c.drawRect(0, y - 1, w, y + 1, p);
                p.setShader(null);
                p.setColor(Color.rgb(210, 210, 220));
                android.graphics.Path d = new android.graphics.Path();
                d.moveTo(w / 2, y - h / 2); d.lineTo(w / 2 + h / 2, y); d.lineTo(w / 2, y + h / 2); d.lineTo(w / 2 - h / 2, y); d.close();
                c.drawPath(d, p);
            }
        };
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(10)));
        return v;
    }

    /** The Graphics page into the game's GameSetting.ini (both games read it at start). Only those lines change; one that is
     *  missing is added. On a first start there is no file: the game would write one in Japanese, so it gets one with these
     *  lines and the device's language, and fills in the rest. */
    private void applyGraphics() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        /* The games take the lines below only with VQ_CUSTOM. Any other Quality puts its own values in their place:
         * VQ_HIGH brings HDAO, 8x MSAA and SMAA 4, about four times the graphics work (docs/ffx-rust-review.md). */
        java.util.Map<String, String> want = new java.util.LinkedHashMap<>();
        boolean sharp = prefs.getBoolean(HIGH_TEXTURES, false);
        want.put("Resolution", prefs.getBoolean(HIGH_RES, false) ? "1920*1080" : "1280*720");
        want.put("Quality", "VQ_CUSTOM");
        want.put("Anisotropic", sharp ? "16" : "1");
        want.put("Shadow", prefs.getBoolean(SHADOWS, false) ? "1" : "0");
        want.put("TextureQuality", sharp ? "TQ_HIGH" : "TQ_LOW");
        want.put("MSAA", "0");
        want.put("ColorCorrection", "On");
        want.put("PostAA", prefs.getBoolean(HIGH_QUALITY, false) ? "PAA_FXAA" : "PAA_OFF");
        want.put("UnSharpMask", "Off");
        want.put("HDAO", prefs.getBoolean(SHADING, false) ? "Low" : "Off");
        File ini = new File(Games.folder(this), "User/Documents/Square Enix/FINAL FANTASY X&X-2 HD Remaster/GameSetting.ini");
        try {
            List<String> out = new ArrayList<>(), in = List.of("Language=" + language());
            File dir = ini.getParentFile();
            if (ini.isFile()) in = Files.readAllLines(ini.toPath(), StandardCharsets.UTF_8);
            else if (!dir.isDirectory() && !dir.mkdirs()) return;
            java.util.Set<String> loud = new java.util.LinkedHashSet<>();
            for (String k : VOLUMES) if (prefs.contains(k)) loud.add(k);
            for (String l : in) {
                String name = l.substring(0, Math.max(0, l.indexOf('=')));
                if (loud.remove(name)) l = name + "=" + prefs.getInt(name, 100);
                String w = want.remove(name);
                if (w != null) l = name + "=" + w;
                out.add(l);
            }
            for (java.util.Map.Entry<String, String> e : want.entrySet()) out.add(e.getKey() + "=" + e.getValue());
            for (String k : loud) out.add(k + "=" + prefs.getInt(k, 100));
            Files.write(ini.toPath(), (String.join("\r\n", out) + "\r\n").getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException e) { /* the game keeps its settings */ }
    }

    /** The device's language as GameSetting.ini names it, or English. */
    private static String language() {
        switch (java.util.Locale.getDefault().getLanguage()) {
            case "ja": return "jp";
            case "fr": return "fr";
            case "de": return "de";
            case "it": return "it";
            case "es": return "es";
            case "ko": return "kr";
            case "zh": return "ch";
            default: return "en";
        }
    }

    /** Start a game; for FFX, slot >= 0 loads that save (0 is ffx_000) straight from the title. */
    private void play(Games.Game g, int slot) {
        if (!BigFile.there(new File(Games.folder(this), g.data))) { checked.clear(); build(); return; }   /* the drive went meanwhile */
        applyGraphics();
        startActivity(new Intent(this, GameActivity.class).putExtra(GameActivity.EXTRA_EXE, g.exe)
                .putExtra(GameActivity.EXTRA_CONTINUE, slot));
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }
}
