package com.gallery.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.FloatBuffer;
import java.security.MessageDigest;
import java.util.Collections;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * Subject cut-out model that the app downloads and installs by itself (no Google Play services involved).
 * Model: U2-Netp (ONNX, about 4.5 MB). It is bundled into the APK at build time when possible
 * (assets/seg/u2netp.onnx); otherwise it is downloaded once from GitHub and verified with SHA-256.
 */
final class SegModel {
    private SegModel() {
    }

    private static final String URL = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2netp.onnx";
    private static final String SHA256 = "309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8";
    private static final String NAME = "u2netp.onnx";
    private static final long EXPECTED = 4_574_861L;
    private static final long MAX_BYTES = 12L << 20;
    private static final int SIZE = 320;

    private static final Object LOCK = new Object();
    private static OrtSession session;

    /** Frees the model's memory (low-memory callback, or before the model file is deleted). */
    static void release() {
        synchronized (LOCK) {
            if (session != null) {
                try {
                    session.close();
                } catch (Exception ignored) {
                }
                session = null;
            }
        }
    }

    static File root(Context c) {
        return new File(c.getFilesDir(), "seg");
    }

    private static File file(Context c) {
        return new File(root(c), NAME);
    }

    static boolean ready(Context c) {
        return file(c).length() == EXPECTED;
    }

    /** Copies the model that ships inside the APK to app storage. No network. */
    static boolean installBundled(Context c) {
        if (ready(c)) return true;
        File dir = root(c);
        if (!dir.isDirectory() && !dir.mkdirs()) return false;
        File tmp = new File(dir, NAME + ".part");
        try (InputStream in = c.getAssets().open("seg/" + NAME); OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (IOException e) {
            tmp.delete();
            return false;
        }
        return commit(tmp, file(c));
    }

    interface Progress {
        void on(int percent);
    }

    /** Blocking: downloads the model by itself, checks it and installs it. */
    static void download(Context c, final Progress cb) throws IOException {
        File dir = root(c);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("dir");
        File tmp = new File(dir, NAME + ".part");
        if (cb != null) cb.on(0);
        Net.download(URL, tmp, MAX_BYTES, (done, total) -> {
            long all = total > 0 ? total : EXPECTED;
            if (cb != null) cb.on((int) Math.min(99, 100 * done / all));
        });
        if (!commit(tmp, file(c))) throw new IOException("bad file");
        if (cb != null) cb.on(100);
    }

    /** Installs the model the user placed by hand (any path / picked file). */
    static boolean installFrom(Context c, InputStream in) {
        File dir = root(c);
        if (!dir.isDirectory() && !dir.mkdirs()) return false;
        File tmp = new File(dir, NAME + ".part");
        try (InputStream i = in; OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            int n;
            while ((n = i.read(buf)) > 0) {
                total += n;
                if (total > MAX_BYTES) throw new IOException("size");
                out.write(buf, 0, n);
            }
        } catch (IOException e) {
            tmp.delete();
            return false;
        }
        return commit(tmp, file(c));
    }

    private static boolean commit(File tmp, File dest) {
        try {
            if (tmp.length() != EXPECTED || !SHA256.equals(sha256(tmp))) {
                tmp.delete();
                return false;
            }
            if (dest.exists()) dest.delete();
            if (!tmp.renameTo(dest)) {
                tmp.delete();
                return false;
            }
            return true;
        } catch (Exception e) {
            tmp.delete();
            return false;
        }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /**
     * Blocking. Returns the picture with everything except the main subject made transparent (same size as src),
     * or null when the model is not installed.
     */
    static Bitmap cut(Context c, Bitmap src) throws Exception {
        if (!ready(c) && !installBundled(c)) return null;
        int w = src.getWidth(), h = src.getHeight();
        Bitmap small = Bitmap.createScaledBitmap(src, SIZE, SIZE, true);
        int[] px = new int[SIZE * SIZE];
        small.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
        if (small != src) small.recycle();

        int max = 1;
        for (int p : px) {
            max = Math.max(max, Math.max((p >> 16) & 255, Math.max((p >> 8) & 255, p & 255)));
        }
        final float[] mean = {0.485f, 0.456f, 0.406f};
        final float[] std = {0.229f, 0.224f, 0.225f};
        final int plane = SIZE * SIZE;
        float[] data = new float[3 * plane];
        for (int i = 0; i < plane; i++) {
            int p = px[i];
            float r = ((p >> 16) & 255) / (float) max;
            float g = ((p >> 8) & 255) / (float) max;
            float b = (p & 255) / (float) max;
            data[i] = (r - mean[0]) / std[0];
            data[plane + i] = (g - mean[1]) / std[1];
            data[2 * plane + i] = (b - mean[2]) / std[2];
        }

        float[] mask = new float[plane];
        synchronized (LOCK) {
            OrtEnvironment env = OrtEnvironment.getEnvironment();
            if (session == null) {
                try (OrtSession.SessionOptions opt = new OrtSession.SessionOptions()) {
                    opt.setIntraOpNumThreads(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
                    session = env.createSession(file(c).getAbsolutePath(), opt);
                }
            }
            try (OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), new long[]{1, 3, SIZE, SIZE});
                 OrtSession.Result res = session.run(Collections.singletonMap(session.getInputNames().iterator().next(), in))) {
                float[][][][] out = (float[][][][]) res.get(0).getValue();
                for (int y = 0; y < SIZE; y++) System.arraycopy(out[0][0][y], 0, mask, y * SIZE, SIZE);
            } catch (Exception e) {
                release();                                           // a broken session is rebuilt next time
                throw e;
            }
        }

        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float v : mask) {
            if (v < lo) lo = v;
            if (v > hi) hi = v;
        }
        float span = Math.max(1e-6f, hi - lo);
        int[] alpha = new int[plane];
        for (int i = 0; i < plane; i++) {
            float t = (mask[i] - lo) / span;
            t = Math.max(0f, Math.min(1f, (t - 0.3f) / 0.4f));   // smoothstep: crisp edge, soft transition
            t = t * t * (3f - 2f * t);
            alpha[i] = ((int) (t * 255f)) << 24;
        }
        Bitmap mb = Bitmap.createBitmap(alpha, SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Bitmap big = Bitmap.createScaledBitmap(mb, w, h, true);
        mb.recycle();
        Bitmap out = src.copy(Bitmap.Config.ARGB_8888, true);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        new Canvas(out).drawBitmap(big, 0, 0, p);
        big.recycle();
        return out;
    }
}
