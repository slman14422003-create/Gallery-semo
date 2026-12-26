package com.gallery.app;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * Star ratings (1 to 5) and keywords of photos and videos, as in the iOS 27 Photos app. They live in the app's own
 * preferences (one small JSON object keyed by the media key), never inside the media files.
 */
final class Meta {
    private static final String PREF = "meta_v1";
    private static final Map<String, int[]> RATING = new HashMap<>();
    private static final Map<String, String> WORDS = new HashMap<>();
    private static boolean loaded;

    private Meta() {
    }

    static synchronized void ensure(Context c) {
        if (loaded) return;
        loaded = true;
        try {
            JSONObject o = new JSONObject(Store.str(c.getApplicationContext(), PREF, "{}"));
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONObject e = o.optJSONObject(k);
                if (e == null) continue;
                int r = e.optInt("r", 0);
                String w = e.optString("k", "");
                if (r > 0) RATING.put(k, new int[]{r});
                if (!w.isEmpty()) WORDS.put(k, w);
            }
        } catch (JSONException ignored) {
        }
    }

    static synchronized int rating(Media m) {
        int[] r = RATING.get(m.key());
        return r == null ? 0 : r[0];
    }

    static synchronized String keywords(Media m) {
        String w = WORDS.get(m.key());
        return w == null ? "" : w;
    }

    static synchronized void setRating(Context c, Media m, int stars) {
        if (stars <= 0) RATING.remove(m.key());
        else RATING.put(m.key(), new int[]{Math.min(5, stars)});
        save(c);
    }

    static synchronized void setKeywords(Context c, Media m, String words) {
        String w = words == null ? "" : words.trim();
        if (w.isEmpty()) WORDS.remove(m.key());
        else WORDS.put(m.key(), w);
        save(c);
    }

    private static void save(Context c) {
        try {
            JSONObject o = new JSONObject();
            java.util.Set<String> keys = new java.util.HashSet<>(RATING.keySet());
            keys.addAll(WORDS.keySet());
            for (String k : keys) {
                JSONObject e = new JSONObject();
                int[] r = RATING.get(k);
                if (r != null) e.put("r", r[0]);
                String w = WORDS.get(k);
                if (w != null) e.put("k", w);
                o.put(k, e);
            }
            Store.setStr(c.getApplicationContext(), PREF, o.toString());
        } catch (JSONException ignored) {
        }
    }
}
