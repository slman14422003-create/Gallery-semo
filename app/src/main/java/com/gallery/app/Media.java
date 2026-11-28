package com.gallery.app;

import android.net.Uri;

/** One photo or video from the device library. */
public final class Media {
    public long id;
    public boolean video;
    public Uri uri;
    public String name = "";
    public String mime = "";
    public String bucket = "";
    public String path = "";
    public long bucketId;
    public long taken;      // ms, 0 when unknown
    public long added;      // seconds
    public long modified;   // seconds
    public long size;
    public long duration;   // ms (video)
    public int w, h;
    public int orientation; // degrees (images)

    private String keyCache;
    private long keyId = Long.MIN_VALUE;
    private boolean keyVideo;

    public String key() {
        if (keyCache == null || keyId != id || keyVideo != video) {
            keyId = id;
            keyVideo = video;
            keyCache = (video ? "v" : "i") + id;
        }
        return keyCache;
    }

    /** Stable key for the saved playback position (files opened from other apps have no MediaStore id). */
    public String resumeKey() {
        return id > 0 ? key() + modified : "u" + uri;
    }

    public boolean isGif() {
        return "image/gif".equals(mime) || name.toLowerCase(java.util.Locale.ROOT).endsWith(".gif");
    }

    /** Best date for sorting and grouping, in ms. */
    public long date() {
        if (taken > 0) return taken;
        if (modified > 0) return modified * 1000L;
        return added * 1000L;
    }
}
