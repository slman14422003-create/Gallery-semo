package com.gallery.app;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * iPhone-style "lift the subject": long-press a photo, the subject under the finger separates from its background
 * with a soft glow, and it can be copied, shared, saved as a sticker, edited by hand (lasso / brush / box) or dragged
 * straight into another app. The cut-out comes from the U2-Netp model (SegModel); its soft mask is kept per photo
 * (prepare() runs it in the background while a photo is on screen, so the long press is instant), then sharpened with a
 * guided filter on the photo itself. Without the model a plain edge-based background removal is used.
 */
final class StickerLift {
    private StickerLift() {
    }

    static final class Result {
        Bitmap src;      // decoded picture, opaque
        Bitmap mask;     // ALPHA_8, same size as src: what is kept
        Bitmap full;     // src with the mask applied
        Rect bounds;     // tight box around the visible subject inside full; null while nothing is selected
        boolean auto;    // false when no subject was found and the mask starts empty (the user cuts by hand)

        void rebuild() {
            full = compose(src, mask);
            bounds = alphaBounds(full);
        }
    }

    // ---------------------------------------------------------------- cutting

    private static final LruCache<String, float[]> RAW = new LruCache<>(6);
    private static final ExecutorService PREP = Executors.newSingleThreadExecutor();
    private static final ExecutorService EXPORT = Executors.newSingleThreadExecutor();
    private static volatile String wanted = "";

    private static String rawKey(Media m) {
        return m.key() + ":" + m.modified;
    }

    /** Runs the model for this photo in the background (no download), so a later long press only has to refine it. */
    static void prepare(Context c, final Media m) {
        if (m == null || m.video) return;
        final Context app = c.getApplicationContext();
        final String key = rawKey(m);
        wanted = key;
        if (RAW.get(key) != null) return;
        PREP.execute(() -> {
            if (!key.equals(wanted) || RAW.get(key) != null) return;
            try {
                if (!SegModel.ready(app) && !SegModel.installBundled(app)) return;
                float[] raw = SegModel.predict(app, MediaSaver.load(app, m.uri, 640));
                if (raw != null) RAW.put(key, raw);
            } catch (Throwable ignored) {
            }
        });
    }

    /**
     * Blocking: call from a background thread. (tx, ty) is where the finger is on the photo, 0..1, or -1 when unknown;
     * the subject under it is the one that gets lifted. Never returns null: when nothing clear is found the result has
     * an empty mask ({@link Result#auto} false) and the caller opens the manual editor.
     */
    static Result cut(Context c, Media m, float tx, float ty) throws Exception {
        Bitmap src = MediaSaver.load(c, m.uri, 1024);
        String key = rawKey(m);
        float[] raw = RAW.get(key);
        // the model ships inside the APK or is downloaded by the app itself (only when downloads are allowed)
        if (raw == null && (SegModel.ready(c) || SegModel.installBundled(c) || (Downloads.allowed(c) && tryDownload(c)))) {
            try {
                raw = SegModel.predict(c, src);
                if (raw != null) RAW.put(key, raw);
            } catch (Throwable ignored) {
                raw = null;
            }
        }
        Result r = new Result();
        r.src = src;
        Bitmap mask = raw == null ? null : refine(src, raw, tx, ty);
        if (mask != null) {
            r.mask = mask;
            r.full = compose(src, mask);
            r.bounds = alphaBounds(r.full);
        }
        if (r.bounds == null || !plausible(r.bounds, r.full)) {
            Bitmap edge = edgeCut(src);
            Rect eb = edge == null ? null : alphaBounds(edge);
            if (edge != null && eb != null && plausible(eb, edge)) {
                r.mask = edge.extractAlpha();
                r.full = edge;
                r.bounds = eb;
            } else {
                r.mask = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ALPHA_8);
                r.full = compose(src, r.mask);
                r.bounds = null;
                r.auto = false;
                return r;
            }
        }
        if (tx >= 0f && ty >= 0f && !nearSubject(r.mask, tx, ty)) {
            r.auto = false;
            return r;
        }
        r.auto = true;
        return r;
    }

    /** True when the touch landed on the subject or very close to its edge, so pressing on empty background lifts nothing. */
    private static boolean nearSubject(Bitmap mask, float tx, float ty) {
        int w = mask.getWidth(), h = mask.getHeight();
        int cx = Math.round(tx * w), cy = Math.round(ty * h);
        int rad = Math.max(8, Math.round(Math.max(w, h) * 0.04f));
        int x0 = Math.max(0, cx - rad), y0 = Math.max(0, cy - rad);
        int x1 = Math.min(w, cx + rad + 1), y1 = Math.min(h, cy + rad + 1);
        if (x1 <= x0 || y1 <= y0) return false;
        int[] px = new int[(x1 - x0) * (y1 - y0)];
        mask.getPixels(px, 0, x1 - x0, x0, y0, x1 - x0, y1 - y0);
        for (int p : px) if (Color.alpha(p) > 128) return true;
        return false;
    }

    private static boolean tryDownload(Context c) {
        try {
            SegModel.download(c, null);
            return SegModel.ready(c);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Soft network mask -> sharp alpha at the photo's size: contrast curve, keep the subject under the finger (or the
     * main one), fill small gaps, then a guided filter so the edge follows the real edge in the photo.
     */
    private static Bitmap refine(Bitmap src, float[] raw, float tx, float ty) {
        final int n = SegModel.SIZE;
        int w = src.getWidth(), h = src.getHeight();
        float[] m = new float[n * n];
        for (int i = 0; i < m.length; i++) {
            float t = Math.max(0f, Math.min(1f, (raw[i] - 0.3f) / 0.4f));
            m[i] = t * t * (3f - 2f * t);
        }
        MaskOps.Components cc = MaskOps.components(m, n, n, 0.5f);
        if (cc.count == 0) return null;
        MaskOps.keepOnly(m, cc, MaskOps.pick(cc, n, n, tx, ty), n, n, 3);
        MaskOps.fillHoles(m, n, n, 0.5f, 1f, n * n / 250);

        int long0 = Math.max(w, h);
        int work = Math.min(640, long0);
        float k = work / (float) long0;
        int gw = Math.max(1, Math.round(w * k)), gh = Math.max(1, Math.round(h * k));
        float[] up = MaskOps.resize(m, n, n, gw, gh);
        Bitmap g = Bitmap.createScaledBitmap(src, gw, gh, true);
        int[] px = new int[gw * gh];
        g.getPixels(px, 0, gw, 0, 0, gw, gh);
        if (g != src) g.recycle();
        float[] guide = new float[gw * gh];
        for (int i = 0; i < guide.length; i++) {
            int p = px[i];
            guide[i] = (0.299f * ((p >> 16) & 255) + 0.587f * ((p >> 8) & 255) + 0.114f * (p & 255)) / 255f;
        }
        float[] q = MaskOps.guided(guide, up, gw, gh, Math.max(4, work / 80), 2e-3f);
        for (int i = 0; i < q.length; i++) {
            float t = Math.max(0f, Math.min(1f, (q[i] - 0.35f) / 0.3f));
            q[i] = t * t * (3f - 2f * t);
        }
        float[] big = gw == w && gh == h ? q : MaskOps.resize(q, gw, gh, w, h);
        byte[] bytes = new byte[w * h];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Math.round(Math.max(0f, Math.min(1f, big[i])) * 255f);
        Bitmap mask = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8);
        mask.copyPixelsFromBuffer(ByteBuffer.wrap(bytes));
        return mask;
    }

    static Bitmap compose(Bitmap src, Bitmap mask) {
        Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        cv.drawBitmap(src, 0, 0, null);
        Paint p = new Paint();
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        cv.drawBitmap(mask, 0, 0, p);
        return out;
    }

    private static boolean plausible(Rect b, Bitmap bmp) {
        float frac = (float) b.width() * b.height() / ((float) bmp.getWidth() * bmp.getHeight());
        return frac > 0.015f && b.width() > 24 && b.height() > 24;
    }

    /** Background = what touches the picture's border and looks like the border colour. */
    private static Bitmap edgeCut(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int sc = Math.max(1, Math.max(w, h) / 320);
        int sw = w / sc, sh = h / sc;
        if (sw < 8 || sh < 8) return null;
        Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
        int[] px = new int[sw * sh];
        small.getPixels(px, 0, sw, 0, 0, sw, sh);
        long r = 0, g = 0, b = 0;
        int n = 0;
        for (int x = 0; x < sw; x++) {
            for (int y : new int[]{0, sh - 1}) {
                int p = px[y * sw + x];
                r += Color.red(p);
                g += Color.green(p);
                b += Color.blue(p);
                n++;
            }
        }
        for (int y = 1; y < sh - 1; y++) {
            for (int x : new int[]{0, sw - 1}) {
                int p = px[y * sw + x];
                r += Color.red(p);
                g += Color.green(p);
                b += Color.blue(p);
                n++;
            }
        }
        final int br = (int) (r / n), bg = (int) (g / n), bb = (int) (b / n);
        final int tol2 = 52 * 52;
        boolean[] back = new boolean[sw * sh];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int x = 0; x < sw; x++) {
            seed(px, back, q, x, 0, sw, br, bg, bb, tol2);
            seed(px, back, q, x, sh - 1, sw, br, bg, bb, tol2);
        }
        for (int y = 0; y < sh; y++) {
            seed(px, back, q, 0, y, sw, br, bg, bb, tol2);
            seed(px, back, q, sw - 1, y, sw, br, bg, bb, tol2);
        }
        int backCount = 0;
        while (!q.isEmpty()) {
            int i = q.poll();
            backCount++;
            int x = i % sw, y = i / sw;
            if (x > 0) seed(px, back, q, x - 1, y, sw, br, bg, bb, tol2);
            if (x < sw - 1) seed(px, back, q, x + 1, y, sw, br, bg, bb, tol2);
            if (y > 0) seed(px, back, q, x, y - 1, sw, br, bg, bb, tol2);
            if (y < sh - 1) seed(px, back, q, x, y + 1, sw, br, bg, bb, tol2);
        }
        float fgFrac = 1f - (float) backCount / (sw * sh);
        if (fgFrac < 0.03f || fgFrac > 0.92f) return null;
        int[] mask = new int[sw * sh];
        for (int i = 0; i < mask.length; i++) mask[i] = back[i] ? 0 : 0xFF000000;
        Bitmap mb = Bitmap.createBitmap(mask, sw, sh, Bitmap.Config.ARGB_8888);
        Bitmap big = Bitmap.createScaledBitmap(mb, w, h, true);      // the scaling also softens the edge
        Bitmap out = src.copy(Bitmap.Config.ARGB_8888, true);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        new Canvas(out).drawBitmap(big, 0, 0, p);
        return out;
    }

    private static void seed(int[] px, boolean[] back, ArrayDeque<Integer> q, int x, int y, int sw, int br, int bg, int bb, int tol2) {
        int i = y * sw + x;
        if (back[i]) return;
        int p = px[i];
        int dr = Color.red(p) - br, dg = Color.green(p) - bg, db = Color.blue(p) - bb;
        if (dr * dr + dg * dg + db * db > tol2) return;
        back[i] = true;
        q.add(i);
    }

    static Rect alphaBounds(Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] row = new int[w];
        int minX = w, minY = h, maxX = -1, maxY = -1;
        for (int y = 0; y < h; y++) {
            bmp.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                if ((row[x] >>> 24) > 24) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    maxY = y;
                }
            }
        }
        return maxX < 0 ? null : new Rect(minX, minY, maxX + 1, maxY + 1);
    }

    /** The finished sticker: cropped to the subject with a small margin, at most 1024px on the long side; null when empty. */
    static Bitmap sticker(Result r) {
        if (r.bounds == null) return null;
        int pad = 8;
        Rect b = new Rect(Math.max(0, r.bounds.left - pad), Math.max(0, r.bounds.top - pad),
                Math.min(r.full.getWidth(), r.bounds.right + pad), Math.min(r.full.getHeight(), r.bounds.bottom + pad));
        Bitmap crop = Bitmap.createBitmap(r.full, b.left, b.top, b.width(), b.height());
        int longSide = Math.max(crop.getWidth(), crop.getHeight());
        if (longSide > 1024) {
            float s = 1024f / longSide;
            crop = Bitmap.createScaledBitmap(crop, Math.round(crop.getWidth() * s), Math.round(crop.getHeight() * s), true);
        }
        return crop;
    }

    private static Uri tempPng(Context c, Bitmap bmp) throws Exception {
        File dir = new File(c.getCacheDir(), "stickers");
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) if (System.currentTimeMillis() - f.lastModified() > 3_600_000L) f.delete();
        File f = new File(dir, "sticker_" + MediaSaver.stamp() + "_" + System.nanoTime() % 100000 + ".png");
        try (FileOutputStream out = new FileOutputStream(f)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        return FileProvider.getUriForFile(c, c.getPackageName() + ".files", f);
    }

    // ---------------------------------------------------------------- the lifted subject + menu

    /** Full-screen layer; {@link #dismiss()} fades it out. */
    static final class Layer extends FrameLayout {
        private final Activity act;
        private final Result res;
        private final Runnable onClose;
        private final CutView cutView;
        private final View dim;
        private final LinearLayout menu;
        private boolean gone;
        private StickerEditor editor;

        private volatile Uri dragUri;
        private volatile Bitmap shadowBmp;
        private volatile int exportGen;
        private boolean dragging, moved, downOnSubject;
        private float downX, downY;
        private final float slop;
        private final Runnable holdDrag = new Runnable() {
            @Override
            public void run() {
                if (downOnSubject && !dragging) startDrag();
            }
        };

        Layer(Activity a, Result r, RectF dest, Runnable onClose) {
            super(a);
            act = a;
            res = r;
            this.onClose = onClose;
            slop = ViewConfiguration.get(a).getScaledTouchSlop();
            setClickable(true);
            dim = new View(a);
            dim.setBackgroundColor(0xCC000000);
            dim.setAlpha(0f);
            addView(dim, new LayoutParams(-1, -1));
            cutView = new CutView(a, r.full, dest);
            addView(cutView, new LayoutParams(-1, -1));
            cutView.setOnDragListener((v, ev) -> {
                switch (ev.getAction()) {
                    case DragEvent.ACTION_DRAG_STARTED:
                        return true;
                    case DragEvent.ACTION_DRAG_ENDED:
                        onDragEnded(ev.getResult());
                        return true;
                    default:
                        return false;
                }
            });

            menu = new LinearLayout(a);
            menu.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Ui.dp(a, 22));
            g.setColor(0xE62A2A2D);
            g.setStroke(Math.max(1, Ui.dp(a, 1) / 2), 0x26FFFFFF);
            menu.setBackground(g);
            menu.setClipToOutline(true);
            menu.setElevation(Ui.dp(a, 8));
            menu.addView(item(R.string.sticker_copy, R.drawable.ic_copy, () -> export(0), false));
            menu.addView(item(R.string.sticker_share, R.drawable.ic_share, () -> export(1), true));
            menu.addView(item(R.string.sticker_save, R.drawable.ic_download, () -> export(2), true));
            LayoutParams mp = new LayoutParams(Ui.dp(a, 232), -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            mp.bottomMargin = Ui.dp(a, 56);
            menu.setAlpha(0f);
            menu.setTranslationY(Ui.dp(a, 10));
            addView(menu, mp);

            dim.animate().alpha(1f).setDuration(120).start();
            menu.animate().alpha(1f).translationY(0f).setDuration(150)
                    .setInterpolator(new DecelerateInterpolator(1.5f)).start();
            ValueAnimator pop = ValueAnimator.ofFloat(0f, 1f);
            pop.setDuration(320);
            pop.setInterpolator(new android.view.animation.OvershootInterpolator(1.8f));
            pop.addUpdateListener(x -> cutView.setPop((float) x.getAnimatedValue()));
            pop.start();
            ValueAnimator sweep = ValueAnimator.ofFloat(0f, 1f);
            sweep.setStartDelay(60);
            sweep.setDuration(620);
            sweep.setInterpolator(new DecelerateInterpolator(1.2f));
            sweep.addUpdateListener(x -> cutView.setSweep((float) x.getAnimatedValue()));
            sweep.start();
            prepareExport();
            if (!Store.flag(a, "sticker_hint")) {
                Store.setFlag(a, "sticker_hint", true);
                Toast.makeText(a, R.string.sticker_hint, Toast.LENGTH_LONG).show();
            }
        }

        private View item(int label, int icon, Runnable r, boolean divider) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(act, 18), 0, Ui.dp(act, 18), 0);
            TextView t = new TextView(act);
            t.setText(label);
            t.setTextColor(Color.WHITE);
            t.setTextSize(17);
            t.setSingleLine(true);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            android.widget.ImageView iv = new android.widget.ImageView(act);
            iv.setImageResource(icon);
            iv.setColorFilter(Color.WHITE);
            row.addView(iv, new LinearLayout.LayoutParams(Ui.dp(act, 22), Ui.dp(act, 22)));
            Ui.press(act, row);
            row.setOnClickListener(v -> r.run());
            LinearLayout box = new LinearLayout(act);
            box.setOrientation(LinearLayout.VERTICAL);
            if (divider) {
                View d = new View(act);
                d.setBackgroundColor(0x24FFFFFF);
                box.addView(d, new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(act, 1) / 2)));
            }
            box.addView(row, new LinearLayout.LayoutParams(-1, Ui.dp(act, 50)));
            return box;
        }

        /** Builds the PNG that copy / share / drag hand out, off the main thread, so a drag can start the moment it is needed. */
        private void prepareExport() {
            dragUri = null;
            shadowBmp = null;
            final int gen = ++exportGen;
            final Context app = act.getApplicationContext();
            EXPORT.execute(() -> {
                try {
                    Bitmap st = sticker(res);
                    if (st == null || gen != exportGen) return;
                    Uri u = tempPng(app, st);
                    float k = Math.min(1f, Ui.dp(app, 160) / (float) Math.max(st.getWidth(), st.getHeight()));
                    Bitmap sh = k < 1f ? Bitmap.createScaledBitmap(st, Math.max(1, Math.round(st.getWidth() * k)),
                            Math.max(1, Math.round(st.getHeight() * k)), true) : st;
                    if (gen == exportGen) {
                        shadowBmp = sh;
                        dragUri = u;
                    }
                } catch (Throwable ignored) {
                }
            });
        }

        /** Hands the sticker to the system drag and drop: it can be dropped into any app that accepts images, even after leaving this one. */
        boolean startDrag() {
            Uri u = dragUri;
            Bitmap sh = shadowBmp;
            if (dragging || gone || editor != null || u == null || sh == null) return false;
            ClipData clip = ClipData.newUri(act.getContentResolver(), "sticker", u);
            int flags = View.DRAG_FLAG_GLOBAL | View.DRAG_FLAG_GLOBAL_URI_READ;
            boolean ok;
            try {
                ok = cutView.startDragAndDrop(clip, new Shadow(cutView, sh), null, flags);
            } catch (RuntimeException e) {
                ok = false;
            }
            if (!ok) return false;
            dragging = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            cutView.animate().alpha(0.25f).setDuration(100).start();
            menu.animate().alpha(0f).setDuration(100).start();
            return true;
        }

        private void onDragEnded(boolean accepted) {
            dragging = false;
            if (gone) return;
            if (accepted) {
                dismiss();
                return;
            }
            cutView.animate().alpha(1f).setDuration(110).start();
            menu.animate().alpha(1f).setDuration(110).start();
        }

        private void edit() {
            if (editor != null || gone || !(getParent() instanceof ViewGroup)) return;
            cutView.animate().alpha(0f).setDuration(90).start();
            menu.animate().alpha(0f).setDuration(90).start();
            editor = StickerEditor.show(act, (ViewGroup) getParent(), res, false, changed -> {
                editor = null;
                if (gone) return;
                if (changed) {
                    cutView.setCut(res.full);
                    prepareExport();
                }
                cutView.animate().alpha(1f).setDuration(120).start();
                menu.animate().alpha(1f).setDuration(120).start();
            });
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    moved = false;
                    downOnSubject = cutView.hits(downX, downY);
                    if (downOnSubject) postDelayed(holdDrag, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!moved && Math.hypot(e.getX() - downX, e.getY() - downY) > slop) {
                        moved = true;
                        removeCallbacks(holdDrag);
                    }
                    if (moved && downOnSubject && !dragging) startDrag();
                    return true;
                case MotionEvent.ACTION_UP:
                    removeCallbacks(holdDrag);
                    if (!moved && !dragging && !downOnSubject) dismiss();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(holdDrag);
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        /** mode 0 copy, 1 share, 2 save. */
        private void export(final int mode) {
            final Context app = act.getApplicationContext();
            final Handler ui = new Handler(Looper.getMainLooper());
            final Uri ready = dragUri;
            new Thread(() -> {
                int msg = 0;
                Intent chooser = null;
                try {
                    if (mode == 2) {
                        Bitmap st = sticker(res);
                        if (st == null) throw new IllegalStateException("empty");
                        MediaSaver.savePicture(app, st, MediaSaver.PNG, 100, "Stickers", "STICKER_");
                        Library.reloadSoon(app);
                        msg = R.string.sticker_saved;
                    } else {
                        Uri u = ready;
                        if (u == null) {
                            Bitmap st = sticker(res);
                            if (st == null) throw new IllegalStateException("empty");
                            u = tempPng(app, st);
                        }
                        if (mode == 0) {
                            ClipboardManager cm = (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
                            final Uri uu = u;
                            ui.post(() -> {
                                if (cm != null) cm.setPrimaryClip(ClipData.newUri(app.getContentResolver(), "sticker", uu));
                            });
                            msg = R.string.sticker_copied;
                        } else {
                            Intent i = new Intent(Intent.ACTION_SEND);
                            i.setType("image/png");
                            i.putExtra(Intent.EXTRA_STREAM, u);
                            i.setClipData(ClipData.newRawUri("", u));
                            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            chooser = Intent.createChooser(i, null);
                        }
                    }
                } catch (Throwable t) {
                    msg = R.string.sticker_none;
                    chooser = null;
                }
                final int m = msg;
                final Intent ch = chooser;
                ui.post(() -> {
                    if (m != 0) Toast.makeText(app, m, Toast.LENGTH_SHORT).show();
                    if (ch != null && !act.isFinishing()) act.startActivity(ch);
                    dismiss();
                });
            }).start();
        }

        /** True while the manual editor is open on top of this layer (back closes the editor first). */
        boolean closeEditor() {
            if (editor == null) return false;
            editor.cancel();
            return true;
        }

        void dismiss() {
            if (gone) return;
            gone = true;
            removeCallbacks(holdDrag);
            exportGen++;
            if (editor != null) editor.cancel();
            animate().alpha(0f).setDuration(110).withEndAction(() -> {
                if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
                if (onClose != null) onClose.run();
            }).start();
        }
    }

    /** The picture of the dragged sticker. */
    private static final class Shadow extends View.DragShadowBuilder {
        private final Bitmap bmp;

        Shadow(View v, Bitmap b) {
            super(v);
            bmp = b;
        }

        @Override
        public void onProvideShadowMetrics(Point size, Point touch) {
            size.set(bmp.getWidth(), bmp.getHeight());
            touch.set(size.x / 2, size.y / 2);
        }

        @Override
        public void onDrawShadow(Canvas canvas) {
            canvas.drawBitmap(bmp, 0, 0, null);
        }
    }

    /** The subject drawn exactly over its place in the photo, with a soft white glow behind it. */
    private static final class CutView extends View {
        private Bitmap cut;
        private Bitmap glow;
        private int glowX, glowY;
        private final RectF dest;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float pop, glowA = 0.85f, sweep = 1f;
        private final Paint sweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Matrix sweepMatrix = new android.graphics.Matrix();
        private android.graphics.LinearGradient sweepShader;
        private float sweepBand;

        CutView(Context c, Bitmap cut, RectF dest) {
            super(c);
            this.dest = dest;
            glowPaint.setColor(Color.WHITE);
            setCut(cut);
        }

        void setCut(Bitmap b) {
            cut = b;
            Paint blur = new Paint();
            blur.setMaskFilter(new BlurMaskFilter(Math.max(6f, b.getWidth() / 70f), BlurMaskFilter.Blur.NORMAL));
            int[] off = new int[2];
            glow = b.extractAlpha(blur, off);
            glowX = off[0];
            glowY = off[1];
            invalidate();
        }

        /** Is there visible picture under this point (a forgiving finger-sized check)? */
        boolean hits(float x, float y) {
            if (dest.width() <= 0 || dest.height() <= 0) return false;
            float px = (x - dest.left) / dest.width() * cut.getWidth();
            float py = (y - dest.top) / dest.height() * cut.getHeight();
            int reach = Math.max(6, cut.getWidth() / 60);
            for (int dy = -reach; dy <= reach; dy += reach) {
                for (int dx = -reach; dx <= reach; dx += reach) {
                    int xx = Math.round(px) + dx, yy = Math.round(py) + dy;
                    if (xx < 0 || yy < 0 || xx >= cut.getWidth() || yy >= cut.getHeight()) continue;
                    if ((cut.getPixel(xx, yy) >>> 24) > 32) return true;
                }
            }
            return false;
        }

        void setPop(float p) {
            pop = p;
            invalidate();
        }

        void setSweep(float v) {
            sweep = v;
            invalidate();
        }

        void setGlow(float a) {
            glowA = a;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float s = 1f + 0.045f * pop;
            canvas.save();
            canvas.scale(s, s, dest.centerX(), dest.centerY());
            canvas.translate(dest.left, dest.top);
            canvas.scale(dest.width() / cut.getWidth(), dest.height() / cut.getHeight());
            glowPaint.setAlpha((int) (255 * glowA * Math.max(0f, Math.min(1f, pop))));
            canvas.drawBitmap(glow, glowX, glowY, glowPaint);
            float cw = cut.getWidth(), ch = cut.getHeight();
            if (sweep > 0f && sweep < 1f) {
                if (sweepShader == null || sweepBand != cw * 0.3f) {
                    sweepBand = cw * 0.3f;
                    sweepShader = new android.graphics.LinearGradient(-sweepBand, 0, sweepBand, ch * 0.25f,
                            new int[]{0x00FFFFFF, 0x99FFFFFF, 0x00FFFFFF}, null, android.graphics.Shader.TileMode.CLAMP);
                    sweepPaint.setShader(sweepShader);
                    sweepPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
                }
                int sc = canvas.saveLayer(0, 0, cw, ch, null);
                canvas.drawBitmap(cut, 0, 0, paint);
                sweepMatrix.setTranslate(-sweepBand + (cw + sweepBand * 2f) * sweep, 0f);
                sweepShader.setLocalMatrix(sweepMatrix);
                canvas.drawRect(0, 0, cw, ch, sweepPaint);
                canvas.restoreToCount(sc);
            } else {
                canvas.drawBitmap(cut, 0, 0, paint);
            }
            canvas.restore();
        }
    }

    static Layer show(Activity a, ViewGroup root, Result r, RectF dest, Runnable onClose) {
        Layer l = new Layer(a, r, dest, onClose);
        root.addView(l, new ViewGroup.LayoutParams(-1, -1));
        l.performHapticFeedback(android.os.Build.VERSION.SDK_INT >= 30 ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.LONG_PRESS);
        return l;
    }
}
