package com.gallery.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.Toast;

import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The Hidden vault: photos and videos taken out of the library, opened only after the phone's fingerprint, PIN, pattern or password. */
final class Hidden {
    private static final String PREF = "hidden_media";
    private static final String KEY = "keys";
    private static Set<String> cache;

    private Hidden() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    private static synchronized Set<String> keys(Context c) {
        if (cache == null) cache = new HashSet<>(sp(c).getStringSet(KEY, new HashSet<String>()));
        return cache;
    }

    static boolean is(Context c, Media m) {
        return keys(c).contains(m.key());
    }

    static synchronized void set(Context c, List<Media> items, boolean hide) {
        Set<String> k = keys(c);
        for (Media m : items) {
            if (hide) k.add(m.key());
            else k.remove(m.key());
        }
        sp(c).edit().putStringSet(KEY, new HashSet<>(k)).apply();
    }

    static List<Media> visible(Context c, List<Media> all) {
        Set<String> k = keys(c);
        if (k.isEmpty()) return all;
        List<Media> out = new ArrayList<>(all.size());
        for (Media m : all) if (!k.contains(m.key())) out.add(m);
        return out;
    }

    static List<Media> only(Context c, List<Media> all) {
        Set<String> k = keys(c);
        List<Media> out = new ArrayList<>();
        if (k.isEmpty()) return out;
        for (Media m : all) if (k.contains(m.key())) out.add(m);
        return out;
    }

    /** Asks for the fingerprint, or the screen lock when there is no fingerprint, then runs {@code ok}. */
    static void auth(final BaseActivity a, final Runnable ok) {
        final int allowed = BiometricManager.Authenticators.BIOMETRIC_WEAK | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
        if (BiometricManager.from(a).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(a, R.string.vault_need_lock, Toast.LENGTH_LONG).show();
            return;
        }
        BiometricPrompt prompt = new BiometricPrompt(a, ContextCompat.getMainExecutor(a), new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                ok.run();
            }
        });
        prompt.authenticate(new BiometricPrompt.PromptInfo.Builder()
                .setTitle(a.getString(R.string.vault_unlock))
                .setAllowedAuthenticators(allowed)
                .build());
    }

    static void openVault(final BaseActivity a) {
        auth(a, () -> a.startActivity(new Intent(a, AlbumActivity.class)
                .putExtra("kind", Album.HIDDEN)
                .putExtra("name", a.getString(R.string.vault_title))));
    }
}
