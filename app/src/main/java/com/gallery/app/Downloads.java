package com.gallery.app;

import android.content.Context;
import android.net.ConnectivityManager;

import java.io.File;
import java.util.Locale;

/**
 * One place for the rules about everything the app downloads (OCR language data, translation models, the subject
 * cut-out model, updates). The two switches live in Settings > Downloads and engines.
 */
final class Downloads {
    private Downloads() {
    }

    /** Features may start a download by themselves when they need one. */
    static boolean auto(Context c) {
        return Store.bool(c, "dl_auto", true);
    }

    /** Only download on an unmetered connection (Wi-Fi). */
    static boolean wifiOnly(Context c) {
        return Store.bool(c, "dl_wifi", false);
    }

    static boolean metered(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            return cm == null || cm.isActiveNetworkMetered();
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** True when a feature may download something right now without asking. */
    static boolean allowed(Context c) {
        return auto(c) && (!wifiOnly(c) || !metered(c));
    }

    static boolean segReady(Context c) {
        return Store.bool(c, "seg_ready", false);
    }

    static void setSegReady(Context c, boolean ready) {
        Store.setBool(c, "seg_ready", ready);
    }

    static long size(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long total = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) total += size(k);
        return total;
    }

    static void delete(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) delete(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    static String fmt(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024) return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    static File thumbCache(Context c) {
        return new File(c.getCacheDir(), "image_manager_disk_cache");
    }

    /** Stickers waiting to be shared and the downloaded update APK. */
    static long tempSize(Context c) {
        return size(new File(c.getCacheDir(), "stickers")) + size(new File(c.getCacheDir(), "apk"));
    }

    static void clearTemp(Context c) {
        delete(new File(c.getCacheDir(), "stickers"));
        delete(new File(c.getCacheDir(), "apk"));
    }
}
