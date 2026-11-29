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
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation;
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter;
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions;
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentationResult;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;

/**
 * iPhone-style "lift the subject": long-press a photo, the main subject separates from its background with a soft
 * glow, and a small menu offers copy / share / save as sticker. The cut-out comes from ML Kit subject segmentation
 * (on device, through Google Play services); when that is not available a plain edge-based background removal is used,
 * which works well on photos with a clean background.
 */
final class StickerLift {
    private StickerLift() {
    }

    static final class Result {
        Bitmap full;     // same size as the decoded picture, transparent everywhere except the subject
        Rect bounds;     // tight box around the subject inside {@link #full}
    }

    // ---------------------------------------------------------------- cutting

    /** Blocking: call from a background thread. Returns null when there is no clear subject. */
    static Result cut(Context c, Uri uri) throws Exception {
        Bitmap src = MediaSaver.load(c, uri, 1280);
        Bitmap fg = null;
        // the model is fetched by Google Play services the first time: only when downloads are allowed (or it is already there)
        if (Downloads.segReady(c) || Downloads.allowed(c)) {
            try {
                fg = mlKit(src);
                if (fg != null) Downloads.setSegReady(c, true);
            } catch (Throwable ignored) {
                fg = null;                                // module not downloaded yet / no Play services
            }
        }
        Rect b = fg == null ? null : alphaBounds(fg);
        if (b == null || !plausible(b, fg)) {
            fg = edgeCut(src);
            b = fg == null ? null : alphaBounds(fg);
            if (b == null || !plausible(b, fg)) return null;
        }
        Result r = new Result();
        r.full = fg;
        r.bounds = b;
        return r;
    }

    /**
     * Runs the segmenter on a tiny picture so Google Play services downloads its model. The first calls fail with
     * "waiting for the module to be downloaded" until it is there, so keep trying (up to 4 minutes) and only give up
     * on an error that is not a wait. Blocking.
     */
    static void warmUp(Context c) throws Exception {
        Bitmap b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawColor(0xFF808080);
        long end = android.os.SystemClock.elapsedRealtime() + 4 * 60_000L;
        while (android.os.SystemClock.elapsedRealtime() < end) {
            try {
                mlKit(b);
                return;
            } catch (Exception e) {
                if (!waitingForModel(e)) throw e;
                Thread.sleep(4000);
            }
        }
        throw new java.util.concurrent.TimeoutException("still downloading");
    }

    static boolean waitingForModel(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.util.concurrent.TimeoutException) return true;
            if (t instanceof com.google.mlkit.common.MlKitException
                    && ((com.google.mlkit.common.MlKitException) t).getErrorCode() == com.google.mlkit.common.MlKitException.UNAVAILABLE) return true;
            String m = t.getMessage();
            if (m != null) {
                m = m.toLowerCase(java.util.Locale.ROOT);
                if (m.contains("waiting for") || m.contains("to be downloaded") || m.contains("downloading")) return true;
            }
        }
        return false;
    }

    private static boolean plausible(Rect b, Bitmap bmp) {
        float frac = (float) b.width() * b.height() / ((float) bmp.getWidth() * bmp.getHeight());
        return frac > 0.015f && b.width() > 24 && b.height() > 24;
    }

    private static Bitmap mlKit(Bitmap src) throws Exception {
        SubjectSegmenter seg = SubjectSegmentation.getClient(new SubjectSegmenterOptions.Builder().enableForegroundBitmap().build());
        try {
            SubjectSegmentationResult r = Tasks.await(seg.process(InputImage.fromBitmap(src, 0)), 25, TimeUnit.SECONDS);
            return r.getForegroundBitmap();
        } finally {
            seg.close();
        }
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

    private static Rect alphaBounds(Bitmap bmp) {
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

    /** The finished sticker: cropped to the subject with a small margin, at most 1024px on the long side. */
    private static Bitmap sticker(Result r) {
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
        File f = new File(dir, "sticker_" + MediaSaver.stamp() + ".png");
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
        private ValueAnimator pulse;

        Layer(Activity a, Result r, RectF dest, Runnable onClose) {
            super(a);
            act = a;
            res = r;
            this.onClose = onClose;
            setClickable(true);
            dim = new View(a);
            dim.setBackgroundColor(0xCC000000);
            dim.setAlpha(0f);
            addView(dim, new LayoutParams(-1, -1));
            cutView = new CutView(a, r.full, dest);
            addView(cutView, new LayoutParams(-1, -1));

            menu = new LinearLayout(a);
            menu.setOrientation(LinearLayout.HORIZONTAL);
            menu.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Ui.dp(a, 26));
            g.setColor(0xF21C1C1E);
            g.setStroke(Math.max(1, Ui.dp(a, 1) / 2), 0x33FFFFFF);
            menu.setBackground(g);
            menu.setPadding(Ui.dp(a, 6), 0, Ui.dp(a, 6), 0);
            menu.addView(item(R.string.sticker_copy, () -> export(0)));
            menu.addView(item(R.string.sticker_share, () -> export(1)));
            menu.addView(item(R.string.sticker_save, () -> export(2)));
            LayoutParams mp = new LayoutParams(-2, Ui.dp(a, 52), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            mp.bottomMargin = Ui.dp(a, 96);
            menu.setAlpha(0f);
            menu.setTranslationY(Ui.dp(a, 24));
            addView(menu, mp);

            setOnClickListener(v -> dismiss());
            dim.animate().alpha(1f).setDuration(200).start();
            menu.animate().alpha(1f).translationY(0f).setStartDelay(160).setDuration(240).start();
            ValueAnimator pop = ValueAnimator.ofFloat(0f, 1f);
            pop.setDuration(460);
            pop.setInterpolator(new OvershootInterpolator(2.2f));
            pop.addUpdateListener(x -> cutView.setPop((float) x.getAnimatedValue()));
            pop.start();
            pulse = ValueAnimator.ofFloat(0.55f, 1f);
            pulse.setDuration(900);
            pulse.setRepeatMode(ValueAnimator.REVERSE);
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            pulse.addUpdateListener(x -> cutView.setGlow((float) x.getAnimatedValue()));
            pulse.start();
        }

        private TextView item(int label, Runnable r) {
            TextView t = new TextView(act);
            t.setText(label);
            t.setTextColor(Color.WHITE);
            t.setTextSize(15);
            t.setSingleLine(true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(act, 16), 0, Ui.dp(act, 16), 0);
            Ui.press(act, t);
            t.setOnClickListener(v -> r.run());
            t.setLayoutParams(new LinearLayout.LayoutParams(-2, -1));
            return t;
        }

        /** mode 0 copy, 1 share, 2 save. */
        private void export(final int mode) {
            final Context app = act.getApplicationContext();
            final Handler ui = new Handler(Looper.getMainLooper());
            new Thread(() -> {
                int msg = 0;
                Intent chooser = null;
                try {
                    Bitmap st = sticker(res);
                    if (mode == 2) {
                        MediaSaver.savePicture(app, st, MediaSaver.PNG, 100, "Stickers", "STICKER_");
                        Library.reloadSoon(app);
                        msg = R.string.sticker_saved;
                    } else {
                        Uri u = tempPng(app, st);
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

        void dismiss() {
            if (gone) return;
            gone = true;
            if (pulse != null) pulse.cancel();
            animate().alpha(0f).setDuration(160).withEndAction(() -> {
                if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
                if (onClose != null) onClose.run();
            }).start();
        }
    }

    /** The subject drawn exactly over its place in the photo, with a soft white glow behind it. */
    private static final class CutView extends View {
        private final Bitmap cut;
        private final Bitmap glow;
        private final int glowX, glowY;
        private final RectF dest;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float pop, glowA = 0.55f;

        CutView(Context c, Bitmap cut, RectF dest) {
            super(c);
            this.cut = cut;
            this.dest = dest;
            Paint blur = new Paint();
            blur.setMaskFilter(new BlurMaskFilter(Math.max(6f, cut.getWidth() / 70f), BlurMaskFilter.Blur.NORMAL));
            int[] off = new int[2];
            glow = cut.extractAlpha(blur, off);
            glowX = off[0];
            glowY = off[1];
            glowPaint.setColor(Color.WHITE);
        }

        void setPop(float p) {
            pop = p;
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
            glowPaint.setAlpha((int) (255 * glowA * Math.min(1f, pop)));
            canvas.drawBitmap(glow, glowX, glowY, glowPaint);
            canvas.drawBitmap(cut, 0, 0, paint);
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
