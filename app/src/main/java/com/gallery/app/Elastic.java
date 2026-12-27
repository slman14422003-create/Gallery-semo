package com.gallery.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Matrix;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AbsSeekBar;
import android.widget.AdapterView;
import android.widget.EditText;

import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

/**
 * Liquid press feedback for every button of a window: the control swells under the finger, stretches and shifts
 * toward it, and springs back with a small overshoot. It only observes touches (the window feeds it from
 * dispatchTouchEvent), never consumes them, so it works with any click listener and needs no per-view code.
 * Views opt in with {@link Ui#press}, or out with the tag_no_elastic id.
 */
final class Elastic {
    private static final float SWELL = 0.07f;
    private static final float STRETCH = 0.06f;
    private static final float REACH_DP = 4f;

    private static Press active;

    private Elastic() {
    }

    static void feed(Activity a, MotionEvent e) {
        Window w = a.getWindow();
        if (w != null) feed(w.getDecorView(), e);
    }

    static void feed(View root, MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (active != null) active.release();
            active = null;
            View t = hit(root, e.getX(), e.getY());
            if (t != null) {
                Press p = Press.of(t);
                p.begin(e.getRawX(), e.getRawY());
                active = p;
            }
        } else if (active != null) {
            if (action == MotionEvent.ACTION_MOVE) {
                active.move(e.getRawX(), e.getRawY());
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                active.release();
                active = null;
            }
        }
    }

    // ------------------------------------------------------------------ hit test

    private static View hit(View root, float x, float y) {
        if (!(root instanceof ViewGroup)) return null;
        return hitIn((ViewGroup) root, x, y, new float[2], new Matrix());
    }

    private static View hitIn(ViewGroup g, float x, float y, float[] pt, Matrix inv) {
        if (g instanceof RecyclerView || g instanceof ViewPager2) return null;
        float sx = x + g.getScrollX();
        float sy = y + g.getScrollY();
        for (int i = g.getChildCount() - 1; i >= 0; i--) {
            View c = g.getChildAt(i);
            if (c.getVisibility() != View.VISIBLE || c.getAlpha() <= 0.01f) continue;
            float px = sx - c.getLeft();
            float py = sy - c.getTop();
            Matrix m = c.getMatrix();
            if (!m.isIdentity()) {
                if (!m.invert(inv)) continue;
                pt[0] = px;
                pt[1] = py;
                inv.mapPoints(pt);
                px = pt[0];
                py = pt[1];
            }
            if (px < 0f || py < 0f || px >= c.getWidth() || py >= c.getHeight()) continue;
            if (Boolean.TRUE.equals(c.getTag(R.id.tag_no_elastic))) return null;
            if (c instanceof ViewGroup) {
                View inner = hitIn((ViewGroup) c, px, py, pt, inv);
                if (inner != null) return inner;
            }
            if (eligible(c)) return c;
            if (c.isClickable() || c.isLongClickable()) return null;   // a clickable surface owns the touch: nothing under it stretches
        }
        return null;
    }

    private static boolean eligible(View c) {
        if (!c.isEnabled()) return false;
        if (c instanceof AbsSeekBar || c instanceof EditText || c instanceof AdapterView) return false;
        if (c.getTag(R.id.tag_elastic) != null) return true;
        if (!c.isClickable()) return false;
        float d = c.getResources().getDisplayMetrics().density;
        int w = c.getWidth();
        int h = c.getHeight();
        return Math.min(w, h) <= 76f * d && Math.max(w, h) <= c.getResources().getDisplayMetrics().widthPixels * 0.86f;
    }

    // ------------------------------------------------------------------ spring

    private static final class Spring {
        float x;
        float v;
        float target;
        float k;
        float c;

        void to(float t, float response, float damping) {
            target = t;
            float w = (float) (2.0 * Math.PI / response);
            k = w * w;
            c = 2f * damping * w;
        }

        void snap(float value) {
            x = value;
            target = value;
            v = 0f;
        }

        void step(float dt) {
            int n = Math.max(1, (int) Math.ceil(dt / 0.004f));
            float h = dt / n;
            for (int i = 0; i < n; i++) {
                float acc = -k * (x - target) - c * v;
                v += acc * h;
                x += v * h;
            }
        }

        boolean rest() {
            return Math.abs(x - target) < 0.0008f && Math.abs(v) < 0.01f;
        }
    }

    // ------------------------------------------------------------------ one pressed view

    private static final class Press implements Choreographer.FrameCallback {
        final View view;
        final Spring press = new Spring();
        final Spring dx = new Spring();
        final Spring dy = new Spring();
        final float reach;
        final float slop;
        float baseSx = 1f;
        float baseSy = 1f;
        float baseTx;
        float baseTy;
        float lastSx = Float.NaN;
        float lastSy = Float.NaN;
        float lastTx = Float.NaN;
        float lastTy = Float.NaN;
        float originX;
        float originY;
        float swell;
        boolean held;
        boolean running;
        long lastNanos;

        private Press(View v) {
            view = v;
            Context c = v.getContext();
            reach = REACH_DP * c.getResources().getDisplayMetrics().density;
            slop = 28f * c.getResources().getDisplayMetrics().density + ViewConfiguration.get(c).getScaledTouchSlop();
        }

        static Press of(View v) {
            Object o = v.getTag(R.id.tag_elastic_press);
            if (o instanceof Press) return (Press) o;
            Press p = new Press(v);
            v.setTag(R.id.tag_elastic_press, p);
            return p;
        }

        void begin(float rawX, float rawY) {
            if (!running) {
                baseSx = view.getScaleX();
                baseSy = view.getScaleY();
                baseTx = view.getTranslationX();
                baseTy = view.getTranslationY();
                press.snap(0f);
                dx.snap(0f);
                dy.snap(0f);
            }
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            originX = loc[0] - (view.getTranslationX() - baseTx);
            originY = loc[1] - (view.getTranslationY() - baseTy);
            float big = Math.max(view.getWidth(), view.getHeight());
            float ref = 56f * view.getResources().getDisplayMetrics().density;
            swell = SWELL * Math.min(1f, (float) Math.sqrt(ref / Math.max(1f, big)));
            held = true;
            track(rawX, rawY);
            press.to(1f, 0.22f, 0.6f);
            kick();
        }

        void move(float rawX, float rawY) {
            if (!held) return;
            float lx = rawX - originX;
            float ly = rawY - originY;
            if (lx < -slop || ly < -slop || lx > view.getWidth() + slop || ly > view.getHeight() + slop) {
                release();
                return;
            }
            track(rawX, rawY);
        }

        private void track(float rawX, float rawY) {
            float halfW = Math.max(1f, view.getWidth() / 2f);
            float halfH = Math.max(1f, view.getHeight() / 2f);
            float nx = Math.max(-1.4f, Math.min(1.4f, ((rawX - originX) - halfW) / halfW));
            float ny = Math.max(-1.4f, Math.min(1.4f, ((rawY - originY) - halfH) / halfH));
            dx.snap(nx);
            dy.snap(ny);
        }

        void release() {
            if (!held) return;
            held = false;
            press.to(0f, 0.42f, 0.5f);
            dx.to(0f, 0.3f, 1f);
            dy.to(0f, 0.3f, 1f);
            kick();
        }

        private void kick() {
            if (!running) {
                running = true;
                lastNanos = 0L;
                Choreographer.getInstance().postFrameCallback(this);
            }
        }

        @Override
        public void doFrame(long nanos) {
            if (!view.isAttachedToWindow()) {
                running = false;
                return;
            }
            float dt = lastNanos == 0L ? 1f / 60f : Math.min(0.05f, (nanos - lastNanos) / 1e9f);
            lastNanos = nanos;
            if (held) {
                press.step(dt);
            } else {
                press.step(dt);
                dx.step(dt);
                dy.step(dt);
            }
            apply();
            if (!held && press.rest() && dx.rest() && dy.rest()) {
                running = false;
                restore();
                return;
            }
            Choreographer.getInstance().postFrameCallback(this);
        }

        private void apply() {
            float p = press.x;
            float x = dx.x;
            float y = dy.x;
            float sxs = STRETCH * p * Math.abs(x);
            float sys = STRETCH * p * Math.abs(y);
            float g = 1f + swell * p;
            lastSx = baseSx * (g + sxs - 0.4f * sys);
            lastSy = baseSy * (g + sys - 0.4f * sxs);
            lastTx = baseTx + x * reach * p;
            lastTy = baseTy + y * reach * p;
            view.setScaleX(lastSx);
            view.setScaleY(lastSy);
            view.setTranslationX(lastTx);
            view.setTranslationY(lastTy);
        }

        /** Back to the exact starting transform, unless some other animation has taken the view over meanwhile. */
        private void restore() {
            if (view.getScaleX() == lastSx) view.setScaleX(baseSx);
            if (view.getScaleY() == lastSy) view.setScaleY(baseSy);
            if (view.getTranslationX() == lastTx) view.setTranslationX(baseTx);
            if (view.getTranslationY() == lastTy) view.setTranslationY(baseTy);
        }
    }
}
