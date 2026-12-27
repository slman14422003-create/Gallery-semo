package com.gallery.app;

import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Touch and hold a video tile: a muted, looping preview of that video lifts out of the tile (the way an iPhone
 * context menu preview does) without opening the player. One spring (response 0.35 s, damping 0.8) drives the card
 * growing out of the tile and the backdrop blur together; the card stays sharp while everything behind it blurs and
 * dims. Let go and it settles back into the tile without a bounce.
 */
final class VideoPeek {
    private final BaseActivity act;
    private final FrameLayout overlay;
    private final View backdrop;
    private final FrameLayout card;
    private final TextureView tv;
    private final ImageView poster;
    private final View progress;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaPlayer mp;
    private Surface surface;
    private boolean ended;
    private boolean laidOut;

    // tile and card geometry in overlay coordinates
    private final float tileCx, tileCy, tileW, tileH;
    private final float tileRadius;
    private final float cardRadius;
    private float cardW, cardH;
    private float p;                         // 0 = card is the tile, 1 = card at its final place (may overshoot)
    private ValueAnimator anim;
    private float rx, ry, rw, rh, rr;        // the visible window, in card coordinates (for the rounded outline)

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (ended) return;
            try {
                if (mp != null && mp.getDuration() > 0) {
                    float f = mp.getCurrentPosition() / (float) mp.getDuration();
                    progress.setScaleX(Math.max(0f, Math.min(1f, f)));
                }
            } catch (IllegalStateException ignored) {
            }
            ui.postDelayed(this, 60);
        }
    };

    private VideoPeek(BaseActivity act, Media m, Tile tile) {
        this.act = act;
        float d = act.getResources().getDisplayMetrics().density;
        tileRadius = 6f * d;
        cardRadius = 24f * d;
        overlay = new FrameLayout(act);
        overlay.setClickable(true);

        // everything behind the card blurs and dims (real backdrop blur when the glass engine is live)
        GlassPanel glass = Glass.panel(act, Glass.find((android.app.Activity) act), 0f, 0x40000000);
        glass.liquid(false).blurDp(16f).flatAlpha(0x8C);
        backdrop = glass;
        backdrop.setAlpha(0f);
        overlay.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));

        card = new FrameLayout(act);
        card.setBackgroundColor(Color.BLACK);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                if (rw <= 0f) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), cardRadius);
                } else {
                    o.setRoundRect(Math.round(rx), Math.round(ry), Math.round(rx + rw), Math.round(ry + rh), rr);
                }
            }
        });
        card.setClipToOutline(true);
        card.setElevation(24f * d);
        card.setAlpha(0f);

        tv = new TextureView(act);
        card.addView(tv, new FrameLayout.LayoutParams(-1, -1));
        poster = new ImageView(act);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setImageDrawable(tile.thumb.getDrawable());
        card.addView(poster, new FrameLayout.LayoutParams(-1, -1));

        TextView label = new TextView(act);
        label.setText(m.name);
        label.setTextColor(Color.WHITE);
        label.setTextSize(14);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        label.setPadding(Ui.dp(act, 16), Ui.dp(act, 28), Ui.dp(act, 16), Ui.dp(act, 14));
        label.setShadowLayer(Ui.dp(act, 3), 0f, 1f, 0x99000000);
        label.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0x99000000, 0x00000000}));
        card.addView(label, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        progress = new View(act);
        progress.setBackgroundColor(0xE6FFFFFF);
        progress.setPivotX(0f);
        progress.setScaleX(0f);
        card.addView(progress, new FrameLayout.LayoutParams(-1, Ui.dp(act, 3), Gravity.BOTTOM));

        int[] loc = new int[2];
        tile.getLocationOnScreen(loc);
        tileW = tile.getWidth();
        tileH = tile.getHeight();
        tileCx = loc[0] + tileW / 2f;
        tileCy = loc[1] + tileH / 2f;
        int sw = act.getResources().getDisplayMetrics().widthPixels;
        int w = Math.round(sw * 0.86f);
        int h = (m.w > 0 && m.h > 0) ? Math.round(w * m.h / (float) m.w) : w;
        overlay.addView(card, new FrameLayout.LayoutParams(w, fit(h), Gravity.CENTER));

        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int sw0, int sh0) {
                surface = new Surface(st);
                start(m.uri);
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w0, int h0) {
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {
            }
        });
    }

    /** Tall videos are limited to 72% of the screen height. */
    private int fit(int h) {
        int max = Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.72f);
        return Math.max(Ui.dp(act, 120), Math.min(h, max));
    }

    static VideoPeek show(BaseActivity act, Media m, Tile tile) {
        VideoPeek v = new VideoPeek(act, m, tile);
        ViewGroup decor = (ViewGroup) act.getWindow().getDecorView();
        decor.addView(v.overlay, new FrameLayout.LayoutParams(-1, -1));
        v.overlay.post(v::animateIn);
        return v;
    }

    /**
     * Places the card for spring progress {@code q}: it is the card at full size, scaled and cropped so that at 0 it
     * exactly covers the tile (same centre crop as the thumbnail) and at 1 it is the whole card.
     */
    private void apply(float q) {
        p = q;
        if (!laidOut) return;
        cardW = card.getWidth();
        cardH = card.getHeight();
        if (cardW <= 0f || cardH <= 0f) return;
        int[] o = new int[2];
        overlay.getLocationOnScreen(o);
        float s0 = Math.max(tileW / cardW, tileH / cardH);
        float k = Math.max(0f, Math.min(1.12f, q));
        float s = s0 + (1f - s0) * k;
        float winW = tileW + (cardW - tileW) * k;
        float winH = tileH + (cardH - tileH) * k;
        float cx = tileCx - o[0] + ((overlay.getWidth() / 2f) - (tileCx - o[0])) * k;
        float cy = tileCy - o[1] + ((overlay.getHeight() / 2f) - (tileCy - o[1])) * k;
        card.setPivotX(cardW / 2f);
        card.setPivotY(cardH / 2f);
        card.setScaleX(s);
        card.setScaleY(s);
        card.setTranslationX(cx - (card.getLeft() + cardW / 2f));
        card.setTranslationY(cy - (card.getTop() + cardH / 2f));
        // the rounded window that is visible, in the card's own (unscaled) coordinates
        float lw = winW / s;
        float lh = winH / s;
        rx = (cardW - lw) / 2f;
        ry = (cardH - lh) / 2f;
        rw = lw;
        rh = lh;
        float c = Math.max(0f, Math.min(1f, q));
        rr = (tileRadius + (cardRadius - tileRadius) * c) / s;
        card.invalidateOutline();
        card.setAlpha(1f);
        backdrop.setAlpha(c);
    }

    private void animateIn() {
        if (ended) return;
        laidOut = true;
        apply(0f);
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(550);
        anim.setInterpolator(Springs.open());
        anim.addUpdateListener(a -> apply((Float) a.getAnimatedValue()));
        anim.start();
    }

    private void start(Uri uri) {
        if (ended || surface == null) return;
        try {
            mp = new MediaPlayer();
            mp.setDataSource(act, uri);
            mp.setSurface(surface);
            mp.setVolume(0f, 0f);
            mp.setLooping(true);
            mp.setOnVideoSizeChangedListener((pl, w, h) -> {
                if (w > 0 && h > 0) {
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) card.getLayoutParams();
                    int cw = lp.width;
                    int ch = fit(Math.round(cw * h / (float) w));
                    if (lp.height != ch) {
                        lp.height = ch;
                        card.setLayoutParams(lp);
                        card.post(() -> apply(p));
                    }
                    int tw = cw;
                    int th = Math.round(cw * h / (float) w);
                    if (th > ch) {                                    // tall video: keep its ratio, crop nothing
                        tw = Math.round(ch * w / (float) h);
                        th = ch;
                    }
                    tv.setLayoutParams(new FrameLayout.LayoutParams(tw, th, Gravity.CENTER));
                }
            });
            mp.setOnInfoListener((pl, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    poster.animate().alpha(0f).setDuration(160).start();
                    return true;
                }
                return false;
            });
            mp.setOnPreparedListener(pl -> {
                if (!ended) {
                    pl.start();
                    ui.post(tick);
                }
            });
            mp.setOnErrorListener((pl, what, extra) -> true);
            mp.prepareAsync();
        } catch (Exception e) {
            // the preview just stays on the poster frame
        }
    }

    /** Finger lifted: the card settles back into the tile (no bounce) and the player is released. */
    void dismiss() {
        if (ended) return;
        ended = true;
        ui.removeCallbacksAndMessages(null);
        if (anim != null) anim.cancel();
        try {
            if (mp != null) {
                mp.stop();
                mp.release();
            }
        } catch (Exception ignored) {
        }
        mp = null;
        if (surface != null) surface.release();
        final float from = p;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(420);
        anim.setInterpolator(Springs.close());
        anim.addUpdateListener(a -> apply(from * (1f - (Float) a.getAnimatedValue())));
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                ViewGroup parent = (ViewGroup) overlay.getParent();
                if (parent != null) parent.removeView(overlay);
            }
        });
        anim.start();
    }
}
