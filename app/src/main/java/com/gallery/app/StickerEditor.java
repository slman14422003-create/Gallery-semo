package com.gallery.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.ArrayDeque;

/**
 * Full-screen editor that lets the user shape a sticker by hand: free lasso (cut exactly what you draw around), lasso
 * add / remove, brush add / erase, crop box. One finger draws, two fingers zoom and pan. What was removed stays visible as a
 * faint ghost so it is easy to bring back.
 */
final class StickerEditor extends FrameLayout {
    interface Done {
        void done(boolean changed);
    }

    private static final int LASSO_CUT = 0, LASSO_ADD = 1, LASSO_ERASE = 2, BRUSH_ADD = 3, BRUSH_ERASE = 4, BOX = 5;
    private static final int UNDO_LIMIT = 12;
    private static final int BLUE = 0xFF0A84FF;

    private final Activity act;
    private final StickerLift.Result res;
    private final Done cb;
    private final Board board;
    private final Bitmap src;
    private final Bitmap mask;
    private final Bitmap orig;
    private final Canvas maskCv;
    private final ArrayDeque<Bitmap> undo = new ArrayDeque<>();
    private final TextView[] chips = new TextView[6];
    private final TextView hint;
    private final LinearLayout sizeRow;
    private final SeekBar size;
    private final TextView undoBtn;
    private int tool;
    private boolean changed;
    private boolean closed;

    static StickerEditor show(Activity a, ViewGroup root, StickerLift.Result r, boolean blank, Done cb) {
        StickerEditor e = new StickerEditor(a, root, r, blank, cb);
        root.addView(e, new ViewGroup.LayoutParams(-1, -1));
        e.setAlpha(0f);
        e.animate().alpha(1f).setDuration(180).start();
        return e;
    }

    private StickerEditor(Activity a, ViewGroup root, StickerLift.Result r, boolean blank, Done cb) {
        super(a);
        act = a;
        res = r;
        this.cb = cb;
        src = r.src;
        mask = r.mask.copy(Bitmap.Config.ALPHA_8, true);
        orig = r.mask.copy(Bitmap.Config.ALPHA_8, false);
        maskCv = new Canvas(mask);
        tool = r.auto ? BRUSH_ADD : LASSO_CUT;
        setClickable(true);
        setBackgroundColor(0xFF1C1C1E);

        int top = 0, bottom = 0;
        WindowInsetsCompat wi = ViewCompat.getRootWindowInsets(root);
        if (wi != null) {
            Insets sb = wi.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            top = sb.top;
            bottom = sb.bottom;
        }
        final int topBarH = Ui.dp(a, 56), bottomH = Ui.dp(a, 150);
        board = new Board(a, top + topBarH, bottom + bottomH);
        addView(board, new LayoutParams(-1, -1));

        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(a, 8), top, Ui.dp(a, 8), 0);
        bar.addView(textButton(a.getString(R.string.cancel), 0xFFFFFFFF, v -> finish(false)));
        bar.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        undoBtn = textButton(a.getString(R.string.st_undo), 0xFFFFFFFF, v -> undoStep());
        bar.addView(undoBtn);
        bar.addView(textButton(a.getString(R.string.st_reset), 0xFFFFFFFF, v -> resetMask()));
        bar.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        bar.addView(textButton(a.getString(R.string.st_done), BLUE, v -> finish(true)));
        addView(bar, new LayoutParams(-1, top + topBarH, Gravity.TOP));

        hint = new TextView(a);
        hint.setText(blank ? R.string.st_hint_cut : R.string.st_hint_auto);
        hint.setTextColor(0xCCFFFFFF);
        hint.setTextSize(13);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(Ui.dp(a, 24), 0, Ui.dp(a, 24), 0);
        LayoutParams hp = new LayoutParams(-1, -2, Gravity.TOP);
        hp.topMargin = top + topBarH;
        addView(hint, hp);

        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(0, 0, 0, bottom + Ui.dp(a, 10));

        sizeRow = new LinearLayout(a);
        sizeRow.setOrientation(LinearLayout.HORIZONTAL);
        sizeRow.setGravity(Gravity.CENTER_VERTICAL);
        sizeRow.setPadding(Ui.dp(a, 24), 0, Ui.dp(a, 24), Ui.dp(a, 6));
        TextView sl = new TextView(a);
        sl.setText(R.string.st_size);
        sl.setTextColor(0xCCFFFFFF);
        sl.setTextSize(13);
        sizeRow.addView(sl);
        size = new SeekBar(a);
        size.setMax(100);
        size.setProgress(35);
        size.setProgressTintList(ColorStateList.valueOf(BLUE));
        size.setThumbTintList(ColorStateList.valueOf(0xFFFFFFFF));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, Ui.dp(a, 40), 1f);
        sp.setMarginStart(Ui.dp(a, 12));
        sizeRow.addView(size, sp);
        panel.addView(sizeRow, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Ui.dp(a, 12), 0, Ui.dp(a, 12), 0);
        final int[] labels = {R.string.st_lasso, R.string.st_lasso_add, R.string.st_lasso_erase, R.string.st_brush_add, R.string.st_brush_erase, R.string.st_box};
        for (int i = 0; i < labels.length; i++) {
            final int id = i;
            TextView c = new TextView(a);
            c.setText(labels[i]);
            c.setTextSize(14);
            c.setGravity(Gravity.CENTER);
            c.setSingleLine(true);
            c.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), 0);
            Ui.press(a, c);
            c.setOnClickListener(v -> pick(id));
            chips[i] = c;
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, Ui.dp(a, 42));
            cp.setMargins(Ui.dp(a, 4), 0, Ui.dp(a, 4), 0);
            row.addView(c, cp);
        }
        hs.addView(row);
        panel.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        addView(panel, new LayoutParams(-1, -2, Gravity.BOTTOM));
        pick(tool);
        refreshUndo();
    }

    private TextView textButton(String text, int color, OnClickListener l) {
        TextView t = new TextView(act);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(16);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(act, 12), 0, Ui.dp(act, 12), 0);
        Ui.press(act, t);
        t.setOnClickListener(l);
        t.setLayoutParams(new LinearLayout.LayoutParams(-2, Ui.dp(act, 44)));
        return t;
    }

    private void pick(int id) {
        tool = id;
        for (int i = 0; i < chips.length; i++) {
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Ui.dp(act, 21));
            g.setColor(i == id ? BLUE : 0x33FFFFFF);
            chips[i].setBackground(g);
            chips[i].setTextColor(0xFFFFFFFF);
        }
        sizeRow.setVisibility(id == BRUSH_ADD || id == BRUSH_ERASE ? VISIBLE : INVISIBLE);
        board.invalidate();
    }

    private void pushUndo() {
        undo.addFirst(mask.copy(Bitmap.Config.ALPHA_8, true));
        while (undo.size() > UNDO_LIMIT) {
            Bitmap old = undo.removeLast();
            old.recycle();
        }
        refreshUndo();
    }

    private void refreshUndo() {
        undoBtn.setAlpha(undo.isEmpty() ? 0.35f : 1f);
        undoBtn.setEnabled(!undo.isEmpty());
    }

    private void restore(Bitmap from) {
        maskCv.drawColor(0, PorterDuff.Mode.CLEAR);
        maskCv.drawBitmap(from, 0, 0, null);
        board.invalidate();
    }

    private void undoStep() {
        Bitmap prev = undo.pollFirst();
        if (prev == null) return;
        restore(prev);
        prev.recycle();
        refreshUndo();
    }

    private void resetMask() {
        pushUndo();
        restore(orig);
        changed = true;
    }

    /** Applies the finished stroke to the mask. */
    private void commit(Path path, RectF box, float brushImg) {
        RectF b = new RectF();
        if (tool == BOX) {
            if (box == null || box.width() < 8 || box.height() < 8) return;
            pushUndo();
            Path p = new Path();
            p.addRect(box, Path.Direction.CW);
            p.setFillType(Path.FillType.INVERSE_WINDING);
            maskCv.drawPath(p, maskPaint(true, true));
        } else if (tool == BRUSH_ADD || tool == BRUSH_ERASE) {
            pushUndo();
            Paint p = tool == BRUSH_ADD ? maskPaint(false, false) : maskPaint(false, true);
            p.setStrokeWidth(brushImg);
            p.setMaskFilter(new BlurMaskFilter(Math.max(1f, brushImg * 0.12f), BlurMaskFilter.Blur.NORMAL));
            maskCv.drawPath(path, p);
        } else {
            path.computeBounds(b, true);
            if (b.width() < 8 || b.height() < 8) return;
            pushUndo();
            path.close();
            if (tool == LASSO_CUT) maskCv.drawColor(0, PorterDuff.Mode.CLEAR);
            maskCv.drawPath(path, tool == LASSO_ERASE ? maskPaint(true, true) : maskPaint(true, false));
        }
        changed = true;
        if (hint.getVisibility() == VISIBLE) hint.animate().alpha(0f).setDuration(200).withEndAction(() -> hint.setVisibility(GONE)).start();
        board.invalidate();
    }

    /** Closes the editor; with ok the edited mask replaces the sticker's mask. */
    private void finish(boolean ok) {
        if (closed) return;
        boolean applied = false;
        if (ok && changed) {
            Bitmap oldMask = res.mask;
            res.mask = mask;
            res.rebuild();
            if (res.bounds == null) {
                res.mask = oldMask;
                res.rebuild();
                Toast.makeText(act, R.string.sticker_none, Toast.LENGTH_SHORT).show();
                return;
            }
            res.auto = true;
            applied = true;
        }
        closed = true;
        final boolean result = applied;
        for (Bitmap u : undo) u.recycle();
        undo.clear();
        animate().alpha(0f).setDuration(160).withEndAction(() -> {
            if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
            if (cb != null) cb.done(result);
        }).start();
    }

    void cancel() {
        finish(false);
    }

    /** Paints that draw into the ALPHA_8 mask: fill or round stroke, adding (opaque) or clearing. */
    private static Paint maskPaint(boolean fill, boolean clear) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(fill ? Paint.Style.FILL : Paint.Style.STROKE);
        p.setColor(0xFF000000);
        if (!fill) {
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }
        if (clear) p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        return p;
    }

    private float brushDp() {
        return 8f + size.getProgress() * 0.56f;
    }

    /** The picture with its cut-out, zoomable, with the drawing gestures. */
    private final class Board extends View {
        private final float topPad, bottomPad;
        private final Matrix vm = new Matrix();
        private final Matrix inv = new Matrix();
        private final float[] vals = new float[9];
        private final float[] pt = new float[2];
        private final Paint ghost = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint plain = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint keep = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint checker = new Paint();
        private final Paint overlay = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF box = new RectF();
        private final RectF imgRect = new RectF();
        private final ScaleGestureDetector scaler;
        private float fitScale = 1f;
        private boolean stroke, ignore;
        private float lastX, lastY, startX, startY, brushImg;
        private float panX = Float.NaN, panY = Float.NaN;

        Board(Activity a, float topPad, float bottomPad) {
            super(a);
            this.topPad = topPad;
            this.bottomPad = bottomPad;
            ghost.setAlpha(70);
            keep.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            Bitmap tile = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
            tile.setPixel(0, 0, 0xFF3A3A3C);
            tile.setPixel(1, 1, 0xFF3A3A3C);
            tile.setPixel(1, 0, 0xFF2C2C2E);
            tile.setPixel(0, 1, 0xFF2C2C2E);
            Shader sh = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            Matrix tm = new Matrix();
            tm.setScale(Ui.dp(a, 7), Ui.dp(a, 7));
            sh.setLocalMatrix(tm);
            checker.setShader(sh);
            dash.setStyle(Paint.Style.STROKE);
            dash.setColor(0xFFFFFFFF);
            dash.setStrokeWidth(Ui.dpf(a, 2f));
            dash.setStrokeCap(Paint.Cap.ROUND);
            overlay.setStyle(Paint.Style.FILL);
            scaler = new ScaleGestureDetector(a, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector d) {
                    float cur = scaleNow();
                    float target = Math.max(fitScale * 0.8f, Math.min(fitScale * 14f, cur * d.getScaleFactor()));
                    float f = target / cur;
                    vm.postScale(f, f, d.getFocusX(), d.getFocusY());
                    invalidate();
                    return true;
                }
            });
        }

        private float scaleNow() {
            vm.getValues(vals);
            return vals[Matrix.MSCALE_X];
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            float availH = Math.max(1f, h - topPad - bottomPad);
            fitScale = Math.min(w / (float) src.getWidth(), availH / src.getHeight());
            vm.reset();
            vm.postScale(fitScale, fitScale);
            vm.postTranslate((w - src.getWidth() * fitScale) / 2f, topPad + (availH - src.getHeight() * fitScale) / 2f);
        }

        private void toImage(float x, float y) {
            pt[0] = x;
            pt[1] = y;
            vm.invert(inv);
            inv.mapPoints(pt);
        }

        @Override
        protected void onDraw(Canvas c) {
            imgRect.set(0, 0, src.getWidth(), src.getHeight());
            vm.mapRect(imgRect);
            c.drawRect(imgRect, checker);
            c.save();
            c.concat(vm);
            c.drawBitmap(src, 0, 0, ghost);
            int sc = c.saveLayer(0, 0, src.getWidth(), src.getHeight(), null);
            c.drawBitmap(src, 0, 0, plain);
            c.drawBitmap(mask, 0, 0, keep);
            c.restoreToCount(sc);
            if (stroke) drawPreview(c);
            c.restore();
        }

        private void drawPreview(Canvas c) {
            float s = scaleNow();
            dash.setStrokeWidth(Ui.dpf(act, 2f) / s);
            if (tool == BOX) {
                overlay.setColor(0x330A84FF);
                c.drawRect(box, overlay);
                c.drawRect(box, dash);
            } else if (tool == BRUSH_ADD || tool == BRUSH_ERASE) {
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                p.setStrokeWidth(brushImg);
                p.setColor(tool == BRUSH_ADD ? 0x6634C759 : 0x66FF3B30);
                c.drawPath(path, p);
            } else {
                Path closed = new Path(path);
                closed.close();
                overlay.setColor(tool == LASSO_ERASE ? 0x44FF3B30 : 0x4434C759);
                c.drawPath(closed, overlay);
                c.drawPath(path, dash);
            }
        }

        private void begin(float x, float y) {
            toImage(x, y);
            stroke = true;
            path.reset();
            startX = lastX = pt[0];
            startY = lastY = pt[1];
            path.moveTo(lastX, lastY);
            brushImg = Ui.dpf(act, brushDp()) / scaleNow();
            if (tool == BRUSH_ADD || tool == BRUSH_ERASE) path.lineTo(lastX + 0.1f, lastY);
            box.set(startX, startY, startX, startY);
        }

        private void extend(float x, float y) {
            toImage(x, y);
            float ix = pt[0], iy = pt[1];
            if (tool == BOX) {
                box.set(Math.min(startX, ix), Math.min(startY, iy), Math.max(startX, ix), Math.max(startY, iy));
            } else {
                path.quadTo(lastX, lastY, (lastX + ix) / 2f, (lastY + iy) / 2f);
            }
            lastX = ix;
            lastY = iy;
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            scaler.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    ignore = false;
                    panX = panY = Float.NaN;
                    begin(e.getX(), e.getY());
                    invalidate();
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    stroke = false;
                    ignore = true;
                    panX = panY = Float.NaN;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (e.getPointerCount() >= 2) {
                        float fx = 0, fy = 0;
                        for (int i = 0; i < e.getPointerCount(); i++) {
                            fx += e.getX(i);
                            fy += e.getY(i);
                        }
                        fx /= e.getPointerCount();
                        fy /= e.getPointerCount();
                        if (!Float.isNaN(panX)) vm.postTranslate(fx - panX, fy - panY);
                        panX = fx;
                        panY = fy;
                        invalidate();
                    } else if (stroke && !ignore) {
                        for (int i = 0; i < e.getHistorySize(); i++) extend(e.getHistoricalX(i), e.getHistoricalY(i));
                        extend(e.getX(), e.getY());
                    }
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    panX = panY = Float.NaN;
                    return true;
                case MotionEvent.ACTION_UP:
                    if (stroke && !ignore) commit(path, tool == BOX ? box : null, brushImg);
                    stroke = false;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    stroke = false;
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }
    }
}
