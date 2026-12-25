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
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Hold a video thumbnail and a muted, looping preview of that video pops out of the tile (like the Samsung and
 * iPhone galleries) without opening the player. Let go and it shrinks back into the tile.
 */
final class VideoPeek {
    private final BaseActivity act;
    private final FrameLayout overlay;
    private final FrameLayout card;
    private final TextureView tv;
    private final ImageView poster;
    private final View progress;
    private final TextView label;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaPlayer mp;
    private Surface surface;
    private boolean ended;
    private int videoW, videoH;
    private final float fromX, fromY, fromScale;
    private final int pad;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (ended) return;
            try {
                if (mp != null && mp.getDuration() > 0) {
                    float p = mp.getCurrentPosition() / (float) mp.getDuration();
                    progress.setScaleX(Math.max(0f, Math.min(1f, p)));
                }
            } catch (IllegalStateException ignored) {
            }
            ui.postDelayed(this, 60);
        }
    };

    private VideoPeek(BaseActivity act, Media m, Tile tile) {
        this.act = act;
        pad = Ui.dp(act, 18);
        overlay = new FrameLayout(act);
        overlay.setBackgroundColor(0x00000000);
        overlay.setClickable(true);

        card = new FrameLayout(act);
        card.setBackgroundColor(Color.BLACK);
        final float radius = Ui.dp(act, 28);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        card.setClipToOutline(true);
        card.setElevation(Ui.dp(act, 24));
        card.setAlpha(0f);

        tv = new TextureView(act);
        card.addView(tv, new FrameLayout.LayoutParams(-1, -1));
        poster = new ImageView(act);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setImageDrawable(tile.thumb.getDrawable());
        card.addView(poster, new FrameLayout.LayoutParams(-1, -1));

        label = new TextView(act);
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
        fromX = loc[0] + tile.getWidth() / 2f;
        fromY = loc[1] + tile.getHeight() / 2f;
        int sw = act.getResources().getDisplayMetrics().widthPixels;
        fromScale = Math.max(0.1f, tile.getWidth() / (sw * 0.86f));

        // the card is as wide as 86% of the screen; its height follows the video once known (square until then)
        int w = Math.round(sw * 0.86f);
        int h = (m.w > 0 && m.h > 0) ? Math.round(w * m.h / (float) m.w) : w;
        overlay.addView(card, new FrameLayout.LayoutParams(w, fit(w, h), Gravity.CENTER));
        videoW = m.w;
        videoH = m.h;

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

    /** Keeps the card inside the screen (tall videos are limited to 72% of the height). */
    private int fit(int w, int h) {
        int max = Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.72f);
        return Math.max(Ui.dp(act, 120), Math.min(h, max));
    }

    static VideoPeek show(BaseActivity act, Media m, Tile tile) {
        VideoPeek p = new VideoPeek(act, m, tile);
        ViewGroup decor = (ViewGroup) act.getWindow().getDecorView();
        decor.addView(p.overlay, new FrameLayout.LayoutParams(-1, -1));
        p.card.setPivotX(p.card.getWidth() / 2f);
        p.overlay.post(p::animateIn);
        return p;
    }

    private void animateIn() {
        if (ended) return;
        int[] o = new int[2];
        overlay.getLocationOnScreen(o);
        float cx = card.getLeft() + card.getWidth() / 2f;
        float cy = card.getTop() + card.getHeight() / 2f;
        card.setTranslationX(fromX - o[0] - cx);
        card.setTranslationY(fromY - o[1] - cy);
        card.setScaleX(fromScale);
        card.setScaleY(fromScale);
        card.setAlpha(0f);
        card.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f).setDuration(380)
                .setInterpolator(new OvershootInterpolator(1.05f)).start();
        ValueAnimator dim = ValueAnimator.ofInt(0, 0x8C);
        dim.setDuration(240);
        dim.addUpdateListener(v -> overlay.setBackgroundColor((int) v.getAnimatedValue() << 24));
        dim.start();
    }

    private void start(Uri uri) {
        if (ended || surface == null) return;
        try {
            mp = new MediaPlayer();
            mp.setDataSource(act, uri);
            mp.setSurface(surface);
            mp.setVolume(0f, 0f);
            mp.setLooping(true);
            mp.setOnVideoSizeChangedListener((p, w, h) -> {
                if (w > 0 && h > 0) {
                    videoW = w;
                    videoH = h;
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) card.getLayoutParams();
                    int cw = lp.width;
                    int ch = fit(cw, Math.round(cw * h / (float) w));
                    if (lp.height != ch) {
                        lp.height = ch;
                        card.setLayoutParams(lp);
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
            mp.setOnInfoListener((p, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    poster.animate().alpha(0f).setDuration(160).start();
                    return true;
                }
                return false;
            });
            mp.setOnPreparedListener(p -> {
                if (!ended) {
                    p.start();
                    ui.post(tick);
                }
            });
            mp.setOnErrorListener((p, what, extra) -> true);
            mp.prepareAsync();
        } catch (Exception e) {
            // the preview just stays on the poster frame
        }
    }

    /** Finger lifted: shrink back into the tile and release the player. */
    void dismiss() {
        if (ended) return;
        ended = true;
        ui.removeCallbacksAndMessages(null);
        try {
            if (mp != null) {
                mp.stop();
                mp.release();
            }
        } catch (Exception ignored) {
        }
        mp = null;
        if (surface != null) surface.release();
        int[] o = new int[2];
        overlay.getLocationOnScreen(o);
        float cx = card.getLeft() + card.getWidth() / 2f;
        float cy = card.getTop() + card.getHeight() / 2f;
        card.animate().translationX(fromX - o[0] - cx).translationY(fromY - o[1] - cy).scaleX(fromScale).scaleY(fromScale)
                .alpha(0f).setDuration(240).setInterpolator(new DecelerateInterpolator(1.4f))
                .withEndAction(() -> {
                    ViewGroup p = (ViewGroup) overlay.getParent();
                    if (p != null) p.removeView(overlay);
                }).start();
        ValueAnimator dim = ValueAnimator.ofInt(0x8C, 0);
        dim.setDuration(220);
        dim.addUpdateListener(v -> overlay.setBackgroundColor((int) v.getAnimatedValue() << 24));
        dim.start();
    }
}
