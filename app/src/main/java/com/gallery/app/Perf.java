package com.gallery.app;

import android.content.Context;

import eightbitlab.com.blurview.BlurTarget;

/** Performance switches. Live glass blur re-renders behind the bars every frame, so it is off unless the user turns it on. */
final class Perf {
    private static Boolean lowRam;

    private Perf() {
    }

    static boolean blur(Context c) {
        if (lowRam == null) {
            android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            lowRam = am != null && (am.isLowRamDevice() || am.getMemoryClass() <= 192);
        }
        return !lowRam && Store.bool(c, "glass_blur", false);
    }

    static void apply(Context c) {
        BlurTarget.globalRecording = blur(c);
    }
}
