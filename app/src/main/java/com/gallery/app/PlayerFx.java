package com.gallery.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.ColorFilter;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.WeakHashMap;

/** Visual building blocks of the video player: glass material, press feedback, skip ripple, level and text pills. */
final class PlayerFx {
    static final PathInterpolator EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    static final PathInterpolator EASE_IN = new PathInterpolator(0.32f, 0f, 0.67f, 0f);
    static final PathInterpolator EASE_IOS = new PathInterpolator(0.32f, 0.72f, 0f, 1f);

    private static final WeakHashMap<View, ValueAnimator> RUNNING = new WeakHashMap<>();

    private PlayerFx() {
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : Math.min(v, hi);
    }

    // ------------------------------------------------------------------ glass

    /** Translucent dark glass: tinted body, soft top sheen, a light bloom in the corner and a bright hairline rim. */
    static final class GlassDrawable extends Drawable {
        private final float radius;
        private final float stroke;
        private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path clip = new Path();
        private float rad;

        /** radiusPx below 0 draws a capsule / circle. */
        GlassDrawable(Context c, float radiusPx, int baseColor) {
            radius = radiusPx;
            stroke = Math.max(1f, Ui.dpf(c, 0.8f));
            base.setColor(baseColor);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(stroke);
        }

        @Override
        protected void onBoundsChange(Rect b) {
            r.set(b);
            r.inset(stroke / 2f, stroke / 2f);
            rad = radius < 0 ? Math.min(r.width(), r.height()) / 2f : radius;
            clip.reset();
            clip.addRoundRect(r, rad, rad, Path.Direction.CW);
            sheen.setShader(new LinearGradient(0, r.top, 0, r.bottom, 0x3DFFFFFF, 0x08FFFFFF, Shader.TileMode.CLAMP));
            rim.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                    new int[]{0xB3FFFFFF, 0x14FFFFFF, 0x66FFFFFF}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            float gr = Math.max(1f, Math.max(r.width(), r.height()) * 0.75f);
            glow.setShader(new RadialGradient(r.left + r.width() * 0.18f, r.top, gr, 0x30FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas c) {
            if (r.width() <= 0 || r.height() <= 0) return;
            c.drawRoundRect(r, rad, rad, base);
            c.save();
            c.clipPath(clip);
            c.drawRect(r, sheen);
            c.drawRect(r, glow);
            c.restore();
            c.drawRoundRect(r, rad, rad, rim);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    static Drawable glass(Context c, float radiusPx) {
        return new GlassDrawable(c, radiusPx, 0x59000000);
    }

    // ------------------------------------------------------------------ press feedback

    /** iOS highlight: the control shrinks and dims under the finger and springs back when released. */
    static void press(View v, float pressedScale, float pressedAlpha) {
        v.setTag(R.id.tag_elastic, Boolean.TRUE);   // liquid press: Elastic (fed by the window) swells, stretches and springs back
    }

    private static final class PressTouch implements View.OnTouchListener {
        private final float sc, al;
        private ValueAnimator va;
        private float p;

        PressTouch(float sc, float al) {
            this.sc = sc;
            this.al = al;
        }

        @Override
        public boolean onTouch(View v, MotionEvent ev) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) go(v, 1f, 90, EASE_OUT);
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) go(v, 0f, IosSpring.SNAPPY.duration(), IosSpring.SNAPPY);
            return false;
        }

        private void go(final View v, float target, long dur, android.animation.TimeInterpolator ip) {
            if (va != null) va.cancel();
            va = ValueAnimator.ofFloat(p, target);
            va.setDuration(dur);
            va.setInterpolator(ip);
            va.addUpdateListener(an -> {
                p = (float) an.getAnimatedValue();
                float s = 1f + (sc - 1f) * p;
                v.setScaleX(s);
                v.setScaleY(s);
                v.setAlpha(Math.min(1f, 1f + (al - 1f) * p));
            });
            va.start();
        }
    }

    // ------------------------------------------------------------------ pop in / out

    /** Spring pop-in (scale from {@code fromScale} plus fade) or a quick shrink-fade out that ends GONE. */
    static void pop(final View v, final boolean on, final float fromScale) {
        ValueAnimator old = RUNNING.remove(v);
        if (old != null) old.cancel();
        if (on && v.getVisibility() != View.VISIBLE) {
            v.setAlpha(0f);
            v.setScaleX(fromScale);
            v.setScaleY(fromScale);
            v.setVisibility(View.VISIBLE);
        } else if (!on && v.getVisibility() != View.VISIBLE) {
            return;
        }
        final float a0 = v.getAlpha(), s0 = v.getScaleX();
        final float a1 = on ? 1f : 0f, s1 = on ? 1f : fromScale;
        ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(on ? IosSpring.SNAPPY.duration() : 170);
        va.setInterpolator(on ? IosSpring.SNAPPY : EASE_IN);
        va.addUpdateListener(an -> {
            float t = (float) an.getAnimatedValue();
            float at = on ? Math.min(1f, t * 1.7f) : t;
            v.setAlpha(clamp(a0 + (a1 - a0) * at, 0f, 1f));
            float s = s0 + (s1 - s0) * t;
            v.setScaleX(s);
            v.setScaleY(s);
        });
        va.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (cancelled) return;
                RUNNING.remove(v);
                v.setAlpha(a1);
                v.setScaleX(s1);
                v.setScaleY(s1);
                if (!on) v.setVisibility(View.GONE);
            }
        });
        RUNNING.put(v, va);
        va.start();
    }

    static void cancelPop(View v) {
        ValueAnimator old = RUNNING.remove(v);
        if (old != null) old.cancel();
    }

    // ------------------------------------------------------------------ double-tap skip ripple

    /** Half-screen ripple with travelling chevrons and the accumulated seconds (rapid taps add up). */
    static final class SkipRipple extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path chev = new Path();
        private boolean right;
        private int seconds;
        private float p = 1f;
        private long lastAt;
        private ValueAnimator anim;

        SkipRipple(Context c) {
            super(c);
            fill.setColor(Color.WHITE);
            line.setColor(Color.WHITE);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeWidth(Ui.dpf(c, 3.2f));
            text.setColor(Color.WHITE);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(Ui.dpf(c, 15f));
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            setVisibility(GONE);
        }

        void trigger(boolean toRight, int add) {
            long now = SystemClock.uptimeMillis();
            boolean chain = getVisibility() == VISIBLE && toRight == right && now - lastAt < 900 && p < 1f;
            seconds = chain ? seconds + add : add;
            right = toRight;
            lastAt = now;
            if (anim != null) anim.cancel();
            setVisibility(VISIBLE);
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(780);
            anim.setInterpolator(new LinearInterpolator());
            anim.addUpdateListener(an -> {
                p = (float) an.getAnimatedValue();
                invalidate();
            });
            anim.addListener(new AnimatorListenerAdapter() {
                private boolean cancelled;

                @Override
                public void onAnimationCancel(Animator animation) {
                    cancelled = true;
                }

                @Override
                public void onAnimationEnd(Animator animation) {
                    if (!cancelled) setVisibility(GONE);
                }
            });
            anim.start();
        }

        void stop() {
            if (anim != null) anim.cancel();
            setVisibility(GONE);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float grow = 1f - (float) Math.pow(1f - Math.min(1f, p / 0.5f), 3);
            float a = p < 0.12f ? p / 0.12f : 1f - (p - 0.12f) / 0.88f;
            a = clamp(a, 0f, 1f);
            c.save();
            c.clipRect(right ? w / 2f : 0f, 0f, right ? w : w / 2f, h);
            fill.setAlpha(Math.round(a * 0x38));
            c.drawCircle(right ? w : 0f, h / 2f, (0.35f + 0.65f * grow) * Math.max(w * 0.62f, h * 0.8f), fill);
            c.restore();

            float dir = right ? 1f : -1f;
            float gx = right ? w * 0.76f : w * 0.24f;
            float s = Ui.dpf(getContext(), 8f);
            float gy = h / 2f - s * 1.2f;
            for (int i = 0; i < 3; i++) {
                float x = gx + dir * (i - 1) * s * 1.7f;
                float pulse = (float) Math.sin(Math.PI * clamp(p * 2.4f - i * 0.3f, 0f, 1f));
                line.setAlpha(Math.round(255 * a * (0.35f + 0.65f * pulse)));
                chev.reset();
                chev.moveTo(x - dir * s * 0.5f, gy - s);
                chev.lineTo(x + dir * s * 0.5f, gy);
                chev.lineTo(x - dir * s * 0.5f, gy + s);
                c.drawPath(chev, line);
            }
            text.setAlpha(Math.round(255 * a));
            c.drawText(getResources().getString(R.string.skip_seconds, seconds), gx, gy + s * 2.9f, text);
        }
    }

    // ------------------------------------------------------------------ brightness / volume pill

    /** Vertical glass capsule that fills from the bottom (iOS volume HUD); the icon flips colour as the fill passes it. */
    static final class LevelPill extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF rect = new RectF();
        private final int iconSize;
        private Drawable iconLight, iconDark;
        private int iconRes;
        private float frac;

        LevelPill(Context c) {
            super(c);
            fill.setColor(0xEBFFFFFF);
            iconSize = Ui.dp(c, 24);
            setBackground(new GlassDrawable(c, -1, 0x66000000));
            setVisibility(GONE);
        }

        void set(int res, float f) {
            if (res != iconRes) {
                iconRes = res;
                iconLight = getContext().getDrawable(res).mutate();
                iconLight.setTint(Color.WHITE);
                iconDark = getContext().getDrawable(res).mutate();
                iconDark.setTint(0xFF1C1C1E);
            }
            frac = clamp(f, 0f, 1f);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || iconLight == null) return;
            float rad = w / 2f;
            float top = h - h * frac;
            rect.set(0, 0, w, h);
            clip.reset();
            clip.addRoundRect(rect, rad, rad, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            c.drawRect(0, top, w, h, fill);
            c.restore();
            int l = (int) ((w - iconSize) / 2f);
            int t = (int) (h - iconSize - Ui.dpf(getContext(), 14f));
            iconLight.setBounds(l, t, l + iconSize, t + iconSize);
            iconLight.draw(c);
            c.save();
            c.clipRect(0f, top, w, h);
            iconDark.setBounds(l, t, l + iconSize, t + iconSize);
            iconDark.draw(c);
            c.restore();
        }
    }

    // ------------------------------------------------------------------ text pill

    /** Small glass capsule with one line of text; shows with a spring pop and hides on its own. */
    static final class Pill extends TextView {
        private final Runnable hide = () -> pop(this, false, 0.92f);

        Pill(Context c) {
            super(c);
            setTextColor(Color.WHITE);
            setTextSize(15f);
            setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            setGravity(Gravity.CENTER);
            setSingleLine(true);
            setBackground(new GlassDrawable(c, -1, 0x73000000));
            setPadding(Ui.dp(c, 18), Ui.dp(c, 10), Ui.dp(c, 18), Ui.dp(c, 10));
            setVisibility(GONE);
        }

        void flash(CharSequence s, long ms) {
            if (!s.toString().contentEquals(getText())) setText(s);
            pop(this, true, 0.9f);
            removeCallbacks(hide);
            postDelayed(hide, ms);
        }

        void dismiss() {
            removeCallbacks(hide);
            pop(this, false, 0.92f);
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(hide);
            super.onDetachedFromWindow();
        }
    }

    // ------------------------------------------------------------------ hold-for-2x pill

    /** Two pulsing chevrons. */
    static final class Chevrons extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float t;
        private ValueAnimator anim;

        Chevrons(Context c) {
            super(c);
            line.setColor(Color.WHITE);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeWidth(Ui.dpf(c, 2.6f));
        }

        private void start() {
            if (anim != null || getVisibility() != VISIBLE || !isAttachedToWindow()) return;
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(900);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setInterpolator(new LinearInterpolator());
            anim.addUpdateListener(an -> {
                t = (float) an.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        private void stop() {
            if (anim != null) {
                anim.cancel();
                anim = null;
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            start();
        }

        @Override
        protected void onDetachedFromWindow() {
            stop();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onVisibilityChanged(View changed, int visibility) {
            super.onVisibilityChanged(changed, visibility);
            if (visibility == VISIBLE) start();
            else stop();
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight();
            float s = h * 0.36f;
            float cy = h / 2f;
            for (int i = 0; i < 2; i++) {
                float x = Ui.dpf(getContext(), 5f) + i * s * 1.7f;
                float pulse = (float) Math.sin(Math.PI * ((t + 1f - i * 0.22f) % 1f));
                line.setAlpha(Math.round(255 * (0.3f + 0.7f * pulse)));
                path.reset();
                path.moveTo(x - s * 0.5f, cy - s);
                path.lineTo(x + s * 0.5f, cy);
                path.lineTo(x - s * 0.5f, cy + s);
                c.drawPath(path, line);
            }
        }
    }

    /** "2x" with pulsing chevrons, kept on screen for as long as the finger holds. */
    static final class SpeedPill extends LinearLayout {
        private final TextView label;

        SpeedPill(Context c) {
            super(c);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setLayoutDirection(LAYOUT_DIRECTION_LTR);
            setBackground(new GlassDrawable(c, -1, 0x73000000));
            setPadding(Ui.dp(c, 14), Ui.dp(c, 9), Ui.dp(c, 18), Ui.dp(c, 9));
            Chevrons ch = new Chevrons(c);
            addView(ch, new LayoutParams(Ui.dp(c, 26), Ui.dp(c, 18)));
            label = new TextView(c);
            label.setTextColor(Color.WHITE);
            label.setTextSize(15f);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            LayoutParams lp = new LayoutParams(-2, -2);
            lp.setMarginStart(Ui.dp(c, 6));
            addView(label, lp);
            setVisibility(GONE);
        }

        void setHolding(boolean on, CharSequence text) {
            if (text != null) label.setText(text);
            pop(this, on, 0.9f);
        }
    }
}
