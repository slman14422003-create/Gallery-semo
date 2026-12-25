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
    private static volatile float clarity = 0.5f;   // 0 = ultra clear, 1 = fully tinted, 0.5 = the default look

    private LiquidGlass() {
    }

    static void init(Context c) {
        Context app = c.getApplicationContext();
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        powerSave = pm != null && pm.isPowerSaveMode();
        highContrast = Settings.Secure.getInt(app.getContentResolver(), "high_text_contrast_enabled", 0) == 1;
        userOn = Perf.blur(app);
        try {
            clarity = Math.max(0f, Math.min(1f, Float.parseFloat(Store.str(app, "glass_clarity", "0.5"))));
        } catch (NumberFormatException e) {
            clarity = 0.5f;
        }
        epoch++;
    }

    static float clarity() {
        return clarity;
    }

    static void setClarity(Context c, float v) {
        clarity = Math.max(0f, Math.min(1f, v));
        Store.setStr(c.getApplicationContext(), "glass_clarity", Float.toString(clarity));
        epoch++;
    }

    /** How strongly the glass tint is applied: almost none when ultra clear, about double when fully tinted. */
    static float tintScale() {
        return 0.1f + 1.8f * clarity;
    }

    /** Tinted glass also diffuses more (iOS 27 improved the material diffusion for readability). */
    static float blurScale() {
        return 0.7f + 0.8f * clarity;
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
