package com.gallery.app;

import android.content.Context;

/** Performance switches. The liquid glass is on by default and turns itself off on low-memory devices or when the user switches it off. */
final class Perf {
    private static Boolean lowRam;

    private Perf() {
    }

    static boolean blur(Context c) {
        if (lowRam == null) {
            android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            lowRam = am != null && (am.isLowRamDevice() || am.getMemoryClass() <= 128);
        }
        return !lowRam && Store.bool(c, "glass_blur", true);
    }

    static void apply(Context c) {
        LiquidGlass.init(c);
    }
}
