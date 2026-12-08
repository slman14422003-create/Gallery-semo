package com.gallery.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy;
import com.bumptech.glide.request.FutureTarget;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Ocr {
    private Ocr() {
    }

    static final String AUTO = "auto";
    static final String MLKIT = "mlkit";
    static final String TESS = "tess";
    static final String VISION = "vision";

    private static final int MAX_SIDE = 3200;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();
    private static final ExecutorService TESS_POOL = Executors.newSingleThreadExecutor();
    private static final LruCache<String, OcrResult> CACHE = new LruCache<>(12);

    interface Callback {
        void onDownload(int percent);

        void onDone(OcrResult r);

        void onError(int msg);
    }

    static String mode(Context c) {
        return Store.str(c, "ocr_engine", AUTO);
    }

    static void setMode(Context c, String m) {
        Store.setStr(c, "ocr_engine", m);
    }

    static String resolve(Context c) {
        String m = mode(c);
        if (AUTO.equals(m)) return Lang.isAr() ? TESS : MLKIT;
        return m;
    }

    static boolean needsKey(Context c) {
        return VISION.equals(resolve(c)) && VisionEngine.key(c).isEmpty();
    }

    private static String tag(Context app) {
        return mode(app) + (TessEngine.ready(app) ? "+t" : "");
    }

    /** Full reading, started by the user: every pass, may download the Arabic data, may use the cloud engine if chosen. */
    static void run(Context ctx, final Media m, final Callback cb) {
        run(ctx, m, false, null, cb);
    }

    /**
     * quiet: the background reading of a photo that was just opened. Local engines only (never the cloud one, never a
     * download), a single quick Tesseract pass, and it gives up silently when stale says the photo is no longer wanted.
     * Both kinds of result are kept on disk (also "no text"), so a photo is read once.
     */
    static void run(Context ctx, final Media m, final boolean quiet, final java.util.function.BooleanSupplier stale, final Callback cb) {
        final Context app = ctx.getApplicationContext();
        final String mode = mode(app);
        final String base = m.key() + ":" + m.modified + ":";
        final String full = base + tag(app);
        final String light = full + ":q";
        OcrResult hit = CACHE.get(full);
        if (hit == null && quiet) hit = CACHE.get(light);
        if (hit != null) {
            cb.onDone(hit);
            return;
        }
        POOL.execute(() -> {
            FutureTarget<Bitmap> ft = null;
            try {
                if (stale != null && stale.getAsBoolean()) return;
                String diskKey = full;
                OcrResult disk = readDisk(app, full);
                if (disk == null && quiet) {
                    disk = readDisk(app, light);
                    diskKey = light;
                }
                if (disk != null) {
                    final OcrResult d = disk;
                    CACHE.put(diskKey, d);
                    MAIN.post(() -> cb.onDone(d));
                    return;
                }
                final boolean auto = AUTO.equals(mode);
                TessEngine.installBundled(app);                       // offline: the Arabic/English data is inside the APK
                boolean useTess;
                if (quiet) {
                    useTess = TessEngine.ready(app) && !MLKIT.equals(mode);
                } else {
                    useTess = TESS.equals(mode) || (auto && (Lang.isAr() || TessEngine.ready(app)));
                }
                final boolean useMl = quiet || MLKIT.equals(mode) || auto;
                if (!quiet && useTess && !TessEngine.ready(app) && !Downloads.allowed(app)) {
                    if (!auto) {
                        MAIN.post(() -> cb.onError(R.string.dl_blocked));
                        return;
                    }
                    useTess = false;                                  // downloads are switched off: use ML Kit only
                }
                if (!quiet && useTess && !TessEngine.ready(app)) {
                    MAIN.post(() -> cb.onDownload(0));
                    final int[] last = {-1};
                    try {
                        TessEngine.download(app, pct -> {
                            if (pct == last[0]) return;
                            last[0] = pct;
                            MAIN.post(() -> cb.onDownload(pct));
                        });
                    } catch (IOException e) {
                        if (!auto) {
                            MAIN.post(() -> cb.onError(R.string.ocr_download_failed));
                            return;
                        }
                        useTess = false;
                    }
                }
                if (!quiet) MAIN.post(() -> cb.onDownload(-1));
                int side = quiet ? 2000 : MAX_SIDE;
                ft = Glide.with(app).asBitmap().load(m.uri).override(side, side)
                        .downsample(DownsampleStrategy.AT_MOST).submit();
                Bitmap bmp = ft.get();
                if (stale != null && stale.getAsBoolean()) return;
                List<OcrResult> parts = new ArrayList<>();
                Throwable failure = null;
                final Bitmap shot = bmp;
                java.util.concurrent.Future<OcrResult> tessJob = null;
                if (useTess) {                                        // Arabic + English engine runs beside ML Kit
                    tessJob = TESS_POOL.submit(() -> {
                        if (stale != null && stale.getAsBoolean()) return new OcrResult();
                        TessEngine t = new TessEngine();
                        return quiet ? t.runLight(app, shot) : t.run(app, shot);
                    });
                }
                if (useMl) {
                    try {
                        parts.add(new MlKitEngine().run(app, bmp));
                    } catch (Throwable t) {
                        failure = t;
                    }
                }
                if (tessJob != null) {
                    try {
                        parts.add(tessJob.get());
                    } catch (Throwable t) {
                        failure = t;
                    }
                }
                if (!quiet && VISION.equals(mode)) parts.add(new VisionEngine().run(app, bmp));
                if (stale != null && stale.getAsBoolean()) return;
                if (parts.isEmpty()) throw new IOException("ocr", failure);
                final OcrResult r = parts.size() == 1 ? parts.get(0) : OcrResult.merge(parts);
                String key = quiet ? light : full;
                CACHE.put(key, r);
                writeDisk(app, key, r);
                MAIN.post(() -> cb.onDone(r));
            } catch (Throwable t) {
                MAIN.post(() -> cb.onError(R.string.ocr_failed));
            } finally {
                if (ft != null) Glide.with(app).clear(ft);
            }
        });
    }

    private static java.io.File diskFile(Context app, String key) {
        java.io.File dir = new java.io.File(app.getCacheDir(), "ocr");
        return new java.io.File(dir, java.util.UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString() + ".json");
    }

    private static OcrResult readDisk(Context app, String key) {
        java.io.File f = diskFile(app, key);
        if (!f.isFile() || f.length() > (4 << 20)) return null;
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            return OcrResult.fromJson(new String(buf, 0, off, java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeDisk(Context app, String key, OcrResult r) {
        String json = r.toJson();
        if (json == null) return;
        java.io.File f = diskFile(app, key);
        java.io.File dir = f.getParentFile();
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) return;
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
            out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            f.delete();
            return;
        }
        java.io.File[] all = dir.listFiles();
        if (all != null && all.length > 400) {                        // keep the newest 300
            java.util.Arrays.sort(all, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));
            for (int i = 0; i < all.length - 300; i++) all[i].delete();
        }
    }
}
