package com.ffxthor.game;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

import java.io.File;

/** Which graphics driver the game draws with: the device's own, or Turnip, an open one for
 *  Snapdragon's Adreno chips that the app can carry (runtime/host/d3d11/vk.c opens it). */
final class Driver {
    static final String KEY = "graphics_driver";      /* 0 Automatic, 1 the device's own, 2 Turnip */
    private static final int VULKAN_1_3 = 0x403000;

    private Driver() {}

    private static File file(Context c) { return new File(c.getApplicationInfo().nativeLibraryDir, "libturnipz.so"); }

    /** The app has it, and this device has the kind of chip it is for. */
    static boolean here(Context c) {
        return adreno() && file(c).isFile() && new File(c.getApplicationInfo().nativeLibraryDir, "libffxdriver.so").isFile();
    }

    /** Adreno 600 and 700: TurnipZ has nothing for the 800s (Snapdragon 8 Elite) or for other makers' chips. */
    private static boolean adreno() {
        if (!new File("/dev/kgsl-3d0").exists()) return false;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/sys/class/kgsl/kgsl-3d0/gpu_model"))) {
            return works(r.readLine());
        } catch (java.io.IOException e) { return true; }      /* not told: the player can choose it */
    }

    /** By the name the chip gives: "Adreno740v2", "Adreno650". */
    static boolean works(String name) { return name == null || !name.matches("(?i).*adreno\\D*\\d.*") || name.matches("(?i).*adreno\\D*[67]\\d\\d(\\D.*)?"); }

    /** The device's own driver has what the game needs. */
    static boolean own(Context c) { return c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, VULKAN_1_3); }

    private static int chosen(Context c) { return prefs(c).getInt(KEY, 0); }
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(StartActivity.PREFS, Context.MODE_PRIVATE); }
    private static File bad(Context c) { return new File(Games.folder(c), "driver.bad"); }

    /** Before the game starts. */
    static void set(Context c) throws android.system.ErrnoException {
        int k = chosen(c);
        boolean on = k != 1 && here(c);
        android.system.Os.setenv("FFX_DRIVER", on ? file(c).getPath() : "", true);
        android.system.Os.setenv("FFX_DRIVER_MODE", k == 2 ? "first" : "needed", true);
    }

    static OptionsMenu.Row row(Context c) {
        OptionsMenu.Row r = new OptionsMenu.Row("Graphics driver", OptionsMenu.BOTH).picks(0, () -> Math.max(0, Math.min(2, chosen(c))), i -> {
            prefs(c).edit().putInt(KEY, i).apply();
            bad(c).delete();                          /* chosen again: another try */
        }, "Automatic", "Device's own", "Turnip").starts()
                .says("The part that tells the graphics chip what to draw. Automatic uses the device's own, and Turnip only where that one can't run the game.",
                        "The picture and speed in both games. Nothing on the device itself is changed.", "Automatic.",
                        "Turnip is an open driver (TurnipZ by Charlie Sanz). Little tested: the picture may have errors.");
        r.say = () -> chosen(c) == 2 && bad(c).exists() ? "Turnip stopped the game last time, so the device's own driver is used. Choose Turnip again for another try." : "";
        return r;
    }

    /** What to know before a long build; empty when all is well. */
    static String warning(Context c) {
        if (own(c)) return "";
        if (here(c) && chosen(c) != 1)
            return "This device's own graphics driver is too old for the game (it needs Vulkan 1.3), so the app's Turnip driver is used. That has had little testing: the game may not start.\n\n";
        if (here(c))
            return "This device's own graphics driver is too old for the game (it needs Vulkan 1.3). Set Options > Graphics > Graphics driver to Automatic first, or the game won't start.\n\n";
        return "This device's graphics don't have Vulkan 1.3, which the game needs. You can build it, but it will most likely not start.\n\n";
    }
}
