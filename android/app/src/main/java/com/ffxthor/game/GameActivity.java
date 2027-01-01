package com.ffxthor.game;

import android.app.AlertDialog;
import android.os.Process;
import android.view.KeyEvent;

import org.libsdl.app.SDLActivity;

/** Runs one lifted game (libffx.so or libffx2.so) on SDL2. Its log is ffx.log in the game folder. */
public class GameActivity extends SDLActivity {
    public static final String EXTRA_EXE = "exe";
    public static final String EXTRA_CONTINUE = "continue";   /* the save slot to load at once, or -1 */

    private Games.Game game() { return Games.byExe(getIntent().getStringExtra(EXTRA_EXE)); }

    @Override
    protected String[] getLibraries() { return new String[] { "SDL2", game().lib }; }

    /** The public APK runs the library made on this device (OnDevice). */
    @Override
    public void loadLibraries() {
        if (!BuildConfig.ON_DEVICE) { super.loadLibraries(); return; }
        org.libsdl.app.SDL.loadLibrary("SDL2", this);
        System.load(OnDevice.library(this, game()).getPath());
    }

    @Override
    protected String getMainSharedObject() {
        return BuildConfig.ON_DEVICE ? OnDevice.library(this, game()).getPath() : super.getMainSharedObject();
    }

    @Override
    protected String[] getArguments() { return new String[] { game().exe }; }

    /** Full screen: the game gets the whole panel, the status and navigation bars hidden
     *  (a swipe from the edge shows them for a moment). Again on each return to the game. */
    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) return;
        android.view.WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.hide(android.view.WindowInsets.Type.systemBars());
        c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    @Override
    protected void onCreate(android.os.Bundle b) {
        /* the start screen's options, as the game reads them: its environment, set before it starts */
        boolean skip = getSharedPreferences(StartActivity.PREFS, MODE_PRIVATE).getBoolean(StartActivity.SKIP_TUTORIALS, false);
        int turbo = getSharedPreferences(StartActivity.PREFS, MODE_PRIVATE).getInt(StartActivity.TURBO_SPEED, 4);
        try {
            android.system.Os.setenv("FFX_SKIP_TUTORIALS", skip ? "1" : "0", true);
            android.system.Os.setenv("FFX_TURBO_SPEED", Integer.toString(turbo), true);
            android.system.Os.setenv("FFX_TURBO_BATTLE",
                    getSharedPreferences(StartActivity.PREFS, MODE_PRIVATE).getBoolean(StartActivity.TURBO_NO_BATTLE, false) ? "0" : "1", true);
            android.system.Os.setenv("FFX_SHARED_AP",
                    getSharedPreferences(StartActivity.PREFS, MODE_PRIVATE).getBoolean(StartActivity.SHARED_AP, false) ? "1" : "0", true);
            android.content.SharedPreferences prefs = getSharedPreferences(StartActivity.PREFS, MODE_PRIVATE);
            /* only when the bottom screen shows the party and the turn order in its place */
            android.system.Os.setenv("FFX_HIDE_HUD", prefs.getBoolean(StartActivity.HIDE_HUD, true) && prefs.getInt(StartActivity.BATTLE_LAYOUT, 0) == 0
                    && BattlePanel.findDisplay(this, getDisplay()) != null ? "1" : "0", true);
            /* only when the bottom screen has the map in its place */
            android.system.Os.setenv("FFX_HIDE_MAP", prefs.getBoolean(StartActivity.HIDE_MAP, true) && prefs.getBoolean(StartActivity.PAGES_X[4], true)
                    && BattlePanel.findDisplay(this, getDisplay()) != null ? "1" : "0", true);
            android.system.Os.setenv("FFX_ENCOUNTERS", new String[] { "1", "0", "2" }[Math.max(0, Math.min(2, prefs.getInt(StartActivity.ENCOUNTERS, 0)))], true);
            android.system.Os.setenv("FFX_CHEATS", Cheats.line(prefs), true);
            android.system.Os.setenv("FFX_SKIP_SCENES", prefs.getBoolean(StartActivity.SKIP_SCENES, true) ? "1" : "0", true);
            android.system.Os.setenv("FFX_MODS", prefs.getBoolean(StartActivity.MODS, true) ? "1" : "0", true);   /* which: modList */
            android.system.Os.setenv("FFX_EXTRA", BuildConfig.FOLDER_TEST && prefs.getBoolean(StartActivity.FPS60, false) ? "2" : "0", true);
            Driver.set(this);
            android.system.Os.setenv("FFX_TOUCH_CHANGE",
                    getSharedPreferences(StartActivity.PREFS, MODE_PRIVATE).getBoolean(StartActivity.TOUCH_CHANGE, false) ? "1" : "0", true);
            boolean folder = BigFile.picked(new java.io.File(Games.folder(this), game().data));   /* ffx_files.c */
            android.system.Os.setenv("FFX_FOLDER", folder ? "1" : "0", true);
            android.system.Os.setenv("FFX_FOLDER_LOG", folder ? "1" : "0", true);
            android.system.Os.setenv("FFX_CONTINUE", Integer.toString(getIntent().getIntExtra(EXTRA_CONTINUE, -1)), true);
        } catch (android.system.ErrnoException e) { /* the options keep their defaults */ }
        super.onCreate(b);
        getWindow().getAttributes().layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setDecorFitsSystemWindows(false);
        addSkipCover();
        addFpsReadout();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(this::showPanel, 1500);
    }

    private BattlePanel panel;

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (panel != null && panel.light != null) panel.light.again(android.os.SystemClock.uptimeMillis());
    }

    /** The battle panel on the bottom screen, when there is one (X2Screens draws FFX-2's). */
    private void showPanel() {
        if (panel != null || isFinishing()) return;
        if (BuildConfig.FOLDER_TEST && new java.io.File(Games.folder(this), "nopanel.txt").exists()) return;   /* to measure what it costs */
        android.view.Display bottom = BattlePanel.findDisplay(this, getDisplay());
        if (bottom == null) return;
        try {
            panel = new BattlePanel(this, bottom);
            panel.setOnDismissListener(d -> { if (panel == d) panel = null; });
            panel.show();
        } catch (android.view.WindowManager.InvalidDisplayException e) {
            android.util.Log.w("ffx", "battle panel could not open on display " + bottom.getDisplayId(), e);
            panel = null;
        }
    }

    /** Left for a file manager, perhaps: what was saved can be copied and replaced there. */
    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        Games.openSaves(this);
    }

    @Override
    protected void onDestroy() {
        if (panel != null) panel.dismiss();
        panel = null;
        super.onDestroy();
    }

    /** Frames shown per second, from the game (ffx_jni.c); 0 until it presents its first. */
    private static native float nativeFps();

    private int slow, fine;

    /** Twice a second: a game that can't hold its 30 frames gets the time the bottom screen's drawing takes. After
     *  a second below 27 the panel redraws less often, until the game has held 29 for five seconds. */
    private void behind(float fps) {
        if (fps <= 0) return;
        slow = fps < 27 ? slow + 1 : 0;
        fine = fps >= 29 ? fine + 1 : 0;
        if (slow >= 2) BattlePanel.ease = true;
        else if (fine >= 10) BattlePanel.ease = BuildConfig.FOLDER_TEST && new java.io.File(Games.folder(this), "slowpanel.txt").exists();   /* to measure it */
    }
    private static native boolean nativeTurbo();   /* ffx_jni.c: Turbo on and in effect */

    private static native boolean nativeSkipping();   /* a scene is being skipped */
    private static native int nativeRumble();         /* low motor << 16 | high motor */

    /** Dark over the picture while a scene is skipped; and the device's motor, as the game asks for it. */
    private void addSkipCover() {
        final android.widget.TextView t = new android.widget.TextView(this);
        t.setText("Skipping the scene\u2026\nAny button stops it");
        t.setTextColor(0xFFCED6EC);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18);
        t.setGravity(android.view.Gravity.CENTER);
        t.setBackgroundColor(0xFF000000);
        t.setVisibility(android.view.View.GONE);
        addContentView(t, new android.widget.FrameLayout.LayoutParams(-1, -1));
        final android.os.Vibrator v = getSystemService(android.os.Vibrator.class);
        /* as a game's, so that Android's own switch for touch feedback has no say in it */
        final android.media.AudioAttributes game = new android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_GAME).build();
        final boolean shake = getSharedPreferences(StartActivity.PREFS, MODE_PRIVATE).getBoolean(StartActivity.VIBRATION, true);
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.post(new Runnable() {
            int was;
            long since;
            @Override public void run() {
                boolean skip = false;
                int r = 0;
                try { skip = nativeSkipping(); r = nativeRumble(); } catch (UnsatisfiedLinkError e) { /* the game library not loaded yet */ }
                int want = skip ? android.view.View.VISIBLE : android.view.View.GONE;
                if (t.getVisibility() != want) t.setVisibility(want);
                int hard = !shake || isFinishing() || !resumed ? 0 : Math.max(r >>> 16, (r & 0xFFFF) * 2 / 3) >> 8;   /* 0..255 */
                long now = android.os.SystemClock.uptimeMillis();
                if (v != null && (hard != was || hard > 0 && now - since > 700)) {
                    if (hard == 0) v.cancel();
                    else v.vibrate(android.os.VibrationEffect.createOneShot(1000, Math.max(1, hard)), game);   /* renewed while it lasts */
                    was = hard;
                    since = now;
                }
                h.postDelayed(this, 33);
            }
        });
    }
    private boolean resumed;

    private static native String nativeEarned(int k);   /* the k-th achievement earned since the start, or null */
    private int earnedSeen;

    /** Achievements earned since the last look: shown on the panel, or as a message without one. */
    private void showEarned() {
        for (;;) {
            String id;
            try { id = nativeEarned(earnedSeen); } catch (UnsatisfiedLinkError e) { return; }
            if (id == null) return;
            earnedSeen++;
            SteamLink.later(this);
            String[] a = Achievements.byName(id);
            if (a == null || Achievements.messages(this) == 2) continue;
            if (panel != null) panel.earned(a[1], Achievements.what(a, true));
            else android.widget.Toast.makeText(this, "Achievement: " + a[1], android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** The FPS readout: small, top left, over the game; tap it to hide or show it. The start
     *  screen's FPS counter option hides it from the start; Turbo's badge still shows then. */
    private void addFpsReadout() {
        final android.widget.TextView t = new android.widget.TextView(this);
        t.setTextColor(0xFFFFFF60);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        t.setBackgroundColor(0x80000000);
        t.setPadding(10, 4, 10, 4);
        final boolean[] hide = { getSharedPreferences(StartActivity.PREFS, MODE_PRIVATE).getBoolean(StartActivity.HIDE_FPS, false) };
        t.setOnClickListener(v -> hide[0] = !hide[0]);
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP | android.view.Gravity.START);
        lp.setMargins(24, 24, 0, 0);
        addContentView(t, lp);
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.post(new Runnable() {
            @Override public void run() {
                float f = 0;
                boolean turbo = false;
                try { f = nativeFps(); turbo = nativeTurbo(); } catch (UnsatisfiedLinkError e) { /* the game library not loaded yet */ }
                behind(f);
                String fps = f > 0 ? String.format(java.util.Locale.US, "%.0f fps", f) : "-- fps";
                t.setText(hide[0] ? (turbo ? "TURBO" : "") : fps + (turbo ? "   TURBO" : ""));
                t.setAlpha(hide[0] && !turbo ? 0.02f : 1f);   /* nearly clear, still tappable */
                showEarned();
                h.postDelayed(this, 500);
            }
        });
    }

    /** The device's Back key (never the controller's B) asks before quitting: the game cannot
     *  be left and picked up again, so quitting ends its process. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && (e.getSource() & android.view.InputDevice.SOURCE_GAMEPAD) != android.view.InputDevice.SOURCE_GAMEPAD) {
            if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) askQuit();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    /** The running game's archive in the picked folder, opened for the game (ffx_files.c), or -1. */
    public int openArchive(String name) {
        return BigFile.place instanceof Picked ? ((Picked) BigFile.place).descriptor(name) : -1;
    }

    /** The mods that are on, and a file of one in the picked folder; asked by the game's threads (ffx_files.c). */
    public String modList() { return Mods.tell(this); }
    public int openMod(String uri) { return Mods.open(this, uri); }

    private AlertDialog lost;

    /** The archive can't be read any more: the game waits, and goes on by itself once it can. */
    public void archiveLost(boolean gone) {
        runOnUiThread(() -> {
            if (lost != null) { lost.dismiss(); lost = null; }
            if (!gone || isFinishing()) return;
            lost = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("The game's files can't be read")
                    .setMessage("Is the SD card or drive still connected? The game waits, and goes on when the files are back.")
                    .setPositiveButton("Quit the game", (d, w) -> { finishAndRemoveTask(); Process.killProcess(Process.myPid()); })
                    .setCancelable(false).show();
        });
    }

    private void askQuit() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage("Quit " + game().title + "? Progress since your last save is lost.")
                .setPositiveButton("Quit", (d, w) -> { finishAndRemoveTask(); Process.killProcess(Process.myPid()); })
                .setNegativeButton("Keep playing", null)
                .show();
    }
}
