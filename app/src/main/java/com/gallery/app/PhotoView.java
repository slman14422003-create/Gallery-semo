package com.gallery.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;

import androidx.appcompat.widget.AppCompatImageView;

/** Image view with pinch zoom, drag, double-tap zoom and a single-tap callback; plays nicely inside a pager. */
public class PhotoView extends AppCompatImageView {
    public interface TapListener {
        void onTap();
    }

    /** Long press on the picture; (nx, ny) is the finger position on the picture, 0..1 (-1 when outside it). */
    public interface LongListener {
        void onLong(float nx, float ny);
    }

    /** Called while a finger that is still down after a long press moves away: start a system drag. Returns true once started. */
    public interface DragOut {
        boolean start();
    }

    private static final float MAX_ZOOM = 8f;

    private final Matrix matrix = new Matrix();
    private final float[] vals = new float[9];
    private float baseScale = 1f;
    private float insTop, insBottom;
    private ValueAnimator zoomAnim;
    private ValueAnimator insAnim;
    private TapListener tap;
    private LongListener longListener;
    private DragOut dragOut;
    private boolean fingerDown;
    private float lastX, lastY, armX, armY, downX, downY;
    private OcrLayer layer;
    private boolean layerActive;
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;

    public PhotoView(Context c) {
        this(c, null);
    }

    public PhotoView(Context c, AttributeSet a) {
        super(c, a);
        setScaleType(ScaleType.MATRIX);
        scaleDetector = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float cur = currentScale();
                float target = Math.max(baseScale * 0.9f, Math.min(baseScale * MAX_ZOOM, cur * d.getScaleFactor()));
                float f = target / cur;
                matrix.postScale(f, f, d.getFocusX(), d.getFocusY());
                fixTranslation();
                setImageMatrix(matrix);
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                if (currentScale() < baseScale) animateScale(baseScale, getWidth() / 2f, getHeight() / 2f);
            }
        });
        gestureDetector = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (liftFired) return;
                triggerLong(e.getX(), e.getY());
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (liftFired) return true;
                if (layer != null && layer.onBackgroundTap()) return true;
                if (tap != null) tap.onTap();
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (!isZoomed()) return false;
                matrix.getValues(vals);
                float s = vals[Matrix.MSCALE_X];
                Drawable d = getDrawable();
                float w = d == null ? 0 : d.getIntrinsicWidth() * s;
                float tx = vals[Matrix.MTRANS_X];
                boolean atLeft = tx >= -1f && dx < 0;
                boolean atRight = tx + w <= getWidth() + 1f && dx > 0;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(!(atLeft || atRight));
                matrix.postTranslate(-dx, -dy);
                fixTranslation();
                setImageMatrix(matrix);
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (isZoomed()) animateScale(baseScale, getWidth() / 2f, getHeight() / 2f);
                else animateScale(baseScale * 2.6f, e.getX(), e.getY());
                return true;
            }
        });
    }

    private static final int LIFT_DELAY_MS = 280;
    private boolean liftFired, liftPending;
    private final Runnable fastLift = new Runnable() {
        @Override
        public void run() {
            liftPending = false;
            if (!fingerDown || liftFired || dragOut != null) return;
            liftFired = triggerLong(lastX, lastY);
        }
    };

    private boolean triggerLong(float x, float y) {
        if (longListener == null || layerActive || scaleDetector.isInProgress()) return false;
        if (layer != null && layer.isOverText(x, y)) return false;
        float[] f = toFraction(x, y);
        longListener.onLong(f == null ? -1f : f[0], f == null ? -1f : f[1]);
        return true;
    }

    /** Long press on the picture (lifting the subject as a sticker). */
    public void setLongListener(LongListener r) {
        longListener = r;
    }

    /** True while a finger is down on the picture. */
    public boolean isFingerDown() {
        return fingerDown;
    }

    /** After a long press: if the finger that is still down moves away, run this to start dragging the lifted subject out of the app. */
    public void armDragOut(DragOut d) {
        dragOut = d;
        armX = lastX;
        armY = lastY;
    }

    /** Point of the view as a fraction of the picture (0..1), or null when it is outside the picture. */
    float[] toFraction(float x, float y) {
        Drawable d = getDrawable();
        if (d == null || d.getIntrinsicWidth() <= 0 || d.getIntrinsicHeight() <= 0) return null;
        Matrix inv = new Matrix();
        if (!matrix.invert(inv)) return null;
        float[] pt = {x, y};
        inv.mapPoints(pt);
        float fx = pt[0] / d.getIntrinsicWidth(), fy = pt[1] / d.getIntrinsicHeight();
        if (fx < 0f || fx > 1f || fy < 0f || fy > 1f) return null;
        return new float[]{fx, fy};
    }

    public void setTapListener(TapListener l) {
        tap = l;
    }

    public void setLayer(OcrLayer l) {
        layer = l;
        layerActive = false;
        invalidate();
    }

    Matrix currentMatrix() {
        return matrix;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (layer != null) layer.draw(canvas);
    }

    @Override
    public void setImageDrawable(Drawable d) {
        super.setImageDrawable(d);
        fit();
    }

    /** Back to the fitted, unzoomed state. */
    public void reset() {
        if (zoomAnim != null) zoomAnim.cancel();
        if (insAnim != null) insAnim.cancel();
        fit();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        fit();
    }

    private float currentScale() {
        matrix.getValues(vals);
        return vals[Matrix.MSCALE_X];
    }

    public boolean isZoomed() {
        return currentScale() > baseScale * 1.02f;
    }

    private void animateScale(final float target, final float fx, final float fy) {
        if (zoomAnim != null) zoomAnim.cancel();
        final float start = currentScale();
        zoomAnim = ValueAnimator.ofFloat(0f, 1f);
        zoomAnim.setDuration(260);
        zoomAnim.setInterpolator(new DecelerateInterpolator(1.6f));
        zoomAnim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            float want = start + (target - start) * t;
            float f = want / currentScale();
            matrix.postScale(f, f, fx, fy);
            fixTranslation();
            setImageMatrix(matrix);
        });
        zoomAnim.start();
    }

    private void fit() {
        Drawable d = getDrawable();
        int vw = getWidth();
        int vh = getHeight();
        if (d == null || vw == 0 || vh == 0) return;
        int dw = d.getIntrinsicWidth();
        int dh = d.getIntrinsicHeight();
        if (dw <= 0 || dh <= 0) return;
        float rh = Math.max(1f, vh - insTop - insBottom);
        baseScale = Math.min((float) vw / dw, rh / dh);
        matrix.reset();
        matrix.postScale(baseScale, baseScale);
        matrix.postTranslate((vw - dw * baseScale) / 2f, insTop + (rh - dh * baseScale) / 2f);
        setImageMatrix(matrix);
    }

    /** Space kept free above and below the fitted picture (the viewer bars); animates while the picture is not zoomed. */
    public void setInsets(final float top, final float bottom, boolean animate) {
        if (insAnim != null) insAnim.cancel();
        final float fromTop = insTop, fromBottom = insBottom;
        if (fromTop == top && fromBottom == bottom) return;
        Drawable d = getDrawable();
        if (!animate || d == null || getHeight() == 0 || isZoomed()) {
            insTop = top;
            insBottom = bottom;
            if (isZoomed() && d != null && getHeight() > 0) {
                float rh = Math.max(1f, getHeight() - insTop - insBottom);
                baseScale = Math.min((float) getWidth() / d.getIntrinsicWidth(), rh / d.getIntrinsicHeight());
            } else {
                fit();
            }
            return;
        }
        insAnim = ValueAnimator.ofFloat(0f, 1f);
        insAnim.setDuration(260);
        insAnim.setInterpolator(new DecelerateInterpolator(1.8f));
        insAnim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            insTop = fromTop + (top - fromTop) * t;
            insBottom = fromBottom + (bottom - fromBottom) * t;
            if (!isZoomed()) fit();
        });
        insAnim.start();
    }

    /** Where the picture is drawn, in this view's own coordinates. */
    public boolean displayRect(RectF out) {
        Drawable d = getDrawable();
        if (d == null || d.getIntrinsicWidth() <= 0) return false;
        out.set(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
        matrix.mapRect(out);
        return true;
    }

    private void fixTranslation() {
        Drawable d = getDrawable();
        if (d == null) return;
        matrix.getValues(vals);
        float s = vals[Matrix.MSCALE_X];
        float w = d.getIntrinsicWidth() * s;
        float h = d.getIntrinsicHeight() * s;
        float tx = vals[Matrix.MTRANS_X];
        float ty = vals[Matrix.MTRANS_Y];
        float vw = getWidth();
        float vh = getHeight();
        float rh = Math.max(1f, vh - insTop - insBottom);
        float nx = w <= vw ? (vw - w) / 2f : Math.max(vw - w, Math.min(0f, tx));
        float ny;
        if (h <= rh) {
            ny = insTop + (rh - h) / 2f;
        } else if (h < vh) {
            float t = (vh - h) / Math.max(1f, vh - rh);
            float full = (vh - h) / 2f;
            float rect = insTop + (rh - h) / 2f;
            ny = full + (rect - full) * t;
        } else {
            ny = Math.max(vh - h, Math.min(0f, ty));
        }
        matrix.postTranslate(nx - tx, ny - ty);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int act = ev.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            fingerDown = true;
            dragOut = null;
            liftFired = false;
            downX = ev.getX();
            downY = ev.getY();
        }
        lastX = ev.getX();
        lastY = ev.getY();
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL || act == MotionEvent.ACTION_POINTER_DOWN
                || (act == MotionEvent.ACTION_MOVE && !liftFired
                && Math.hypot(lastX - downX, lastY - downY) > ViewConfiguration.get(getContext()).getScaledTouchSlop())) {
            if (liftPending) {
                liftPending = false;
                removeCallbacks(fastLift);
            }
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            fingerDown = false;
            dragOut = null;
        }
        if (dragOut != null && act == MotionEvent.ACTION_MOVE
                && Math.hypot(ev.getX() - armX, ev.getY() - armY) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
            if (dragOut.start()) dragOut = null;
            return true;
        }
        if (dragOut != null) return true;
        if (layer != null) {
            if (act == MotionEvent.ACTION_DOWN) layerActive = false;
            if (layer.onTouch(ev)) {
                if (!layerActive) {
                    layerActive = true;
                    MotionEvent cancel = MotionEvent.obtain(ev);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    scaleDetector.onTouchEvent(cancel);
                    gestureDetector.onTouchEvent(cancel);
                    cancel.recycle();
                }
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
        }
        if (act == MotionEvent.ACTION_DOWN) {
            liftPending = true;
            postDelayed(fastLift, LIFT_DELAY_MS);
            if (zoomAnim != null) zoomAnim.cancel();
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(isZoomed());
        } else if (act == MotionEvent.ACTION_POINTER_DOWN && getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        scaleDetector.onTouchEvent(ev);
        if (!scaleDetector.isInProgress()) gestureDetector.onTouchEvent(ev);
        return true;
    }
}
