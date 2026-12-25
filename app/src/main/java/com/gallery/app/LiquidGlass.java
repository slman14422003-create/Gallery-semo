package com.gallery.app;

import android.content.Context;
import android.os.PowerManager;
import android.provider.Settings;

/** Global switches of the liquid glass engine: quality level, power saving, high contrast and the user toggle. */
final class LiquidGlass {
    static final int QUALITY_FULL = 0;
    static final int QUALITY_LIGHT = 1;
    static final int QUALITY_FLAT = 2;

    private static volatile int quality = QUALITY_LIGHT;
    private static volatile int epoch;
    private static volatile boolean powerSave;
    private static volatile boolean highContrast;
    private static volatile boolean userOn = true;

    private LiquidGlass() {
    }

    static void init(Context c) {
        Context app = c.getApplicationContext();
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        powerSave = pm != null && pm.isPowerSaveMode();
        highContrast = Settings.Secure.getInt(app.getContentResolver(), "high_text_contrast_enabled", 0) == 1;
        userOn = Perf.blur(app);
        epoch++;
    }

    static void setQuality(int value) {
        if (quality != value) {
            quality = value;
            epoch++;
        }
    }

    static int quality() {
        return quality;
    }

    static int epoch() {
        return epoch;
    }

    static boolean liveBlur() {
        return userOn && quality != QUALITY_FLAT && !powerSave && !highContrast;
    }
}
