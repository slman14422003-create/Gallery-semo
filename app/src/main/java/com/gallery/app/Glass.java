package com.gallery.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/** Builders for liquid glass surfaces ({@link GlassPanel} over a {@link GlassSource}). */
final class Glass {
    private Glass() {
    }

    /** Tint over media (viewer, player): always dark, whatever the app theme. */
    static final int OVER_MEDIA = 0x4D101012;
    static final float BLUR_DP = 5f;

    /** Tint for bars over app content: white glass by day, dark glass by night. */
    static int overlay(Context c) {
        return Appearance.isNight(c) ? 0x4D1C1C1E : 0x59FFFFFF;
    }

    /** Stronger tint for surfaces that carry a lot of text and controls (menus, dialogs, tool panels). */
    static int sheet(Context c) {
        return Appearance.isNight(c) ? 0x992C2C2E : 0xB8FFFFFF;
    }

    /**
     * The selection lens of the tab bar. At rest it is only a faint tint with a rim; pressed, it fills with a
     * magnifying, refracting view of what is behind it and swells out of the bar (see NavBar).
     */
    static GlassPanel thumb(Context c, GlassSource source) {
        boolean night = Appearance.isNight(c);
        GlassPanel g = panel(c, source, -1, night ? 0x2EFFFFFF : 0x1A000000);
        g.blurDp(1.2f).lensBoost(1.6f).backdropAlpha(0f).flatAlpha(night ? 0x2E : 0x1A);
        return g;
    }

    /** Redraws every glass source and panel below {@code root} (after a quality or on/off change). */
    static void refresh(View root) {
        if (root instanceof GlassSource || root instanceof GlassPanel) root.invalidate();
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) refresh(g.getChildAt(i));
        }
    }

    /** The first {@link GlassSource} below {@code root} (popups and dialogs borrow the screen's source). */
    static GlassSource find(View root) {
        if (root instanceof GlassSource) return (GlassSource) root;
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                GlassSource s = find(g.getChildAt(i));
                if (s != null) return s;
            }
        }
        return null;
    }

    static GlassSource find(android.app.Activity a) {
        return a == null ? null : find(a.getWindow().getDecorView());
    }

    static boolean dark(Context c, int overlay) {
        return overlay == OVER_MEDIA || Appearance.isNight(c);
    }

    /** cornerPx &lt; 0 means a full capsule / circle. */
    static void apply(GlassPanel p, GlassSource source, float cornerPx, int overlay) {
        Context c = p.getContext();
        p.source(source).corner(cornerPx).tint(overlay).blurDp(BLUR_DP).dark(dark(c, overlay));
        p.flatAlpha(overlay == OVER_MEDIA ? 0x99 : 0xB8);
    }

    /**
     * Replaces a button that already sits in a layout by the same button on a glass capsule (same slot, same layout
     * params). Used where the button lives inside the scrolling content itself, so there is no separate source to look
     * through: the capsule is then drawn as plain liquid glass (tint, sheen, rim) and still swells under the finger.
     */
    static GlassPanel encase(View v) {
        Context c = v.getContext();
        android.view.ViewParent pp = v.getParent();
        if (!(pp instanceof android.view.ViewGroup)) return null;
        android.view.ViewGroup p = (android.view.ViewGroup) pp;
        int idx = p.indexOfChild(v);
        android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
        p.removeViewAt(idx);
        v.setBackground(null);
        int fill = Appearance.isNight(c) ? 0x40787880 : 0x1F767680;   // iOS neutral fill
        GlassPanel g = panel(c, null, -1, fill);
        g.flatAlpha(fill >>> 24);
        g.mirrorChild(true);
        g.setVisibility(v.getVisibility());
        g.addView(v, new FrameLayout.LayoutParams(-1, -1));
        p.addView(g, idx, lp);
        g.setTag(R.id.tag_elastic, Boolean.TRUE);
        v.setTag(R.id.tag_no_elastic, Boolean.TRUE);
        return g;
    }

    static GlassPanel panel(Context c, GlassSource source, float cornerPx, int overlay) {
        GlassPanel p = new GlassPanel(c);
        apply(p, source, cornerPx, overlay);
        return p;
    }

    /** Puts {@code child} on a glass panel (the child's own background is dropped). */
    static GlassPanel wrap(Context c, GlassSource t, View child, float cornerPx, int overlay, FrameLayout.LayoutParams clp) {
        GlassPanel g = panel(c, t, cornerPx, overlay);
        child.setBackground(null);
        g.addView(child, clp);
        return g;
    }

    static GlassPanel wrap(Context c, GlassSource t, View child, float cornerPx, int overlay) {
        return wrap(c, t, child, cornerPx, overlay, new FrameLayout.LayoutParams(-1, -1));
    }

    /** A round glass button with an icon: press it and it swells, stretches toward the finger and springs back. */
    static GlassPanel icon(Context c, GlassSource source, int iconRes, int descRes, int sizeDp, int iconTint, int overlay,
                           View.OnClickListener click) {
        GlassPanel g = panel(c, source, -1, overlay);
        ImageView iv = new ImageView(c);
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(iconTint));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = Ui.dp(c, Math.round(sizeDp * 0.27f));
        iv.setPadding(pad, pad, pad, pad);
        g.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        if (descRes != 0) g.setContentDescription(c.getString(descRes));
        g.setClickable(true);
        g.setFocusable(true);
        g.setTag(R.id.tag_elastic, Boolean.TRUE);
        if (click != null) g.setOnClickListener(click);
        g.setLayoutParams(new FrameLayout.LayoutParams(Ui.dp(c, sizeDp), Ui.dp(c, sizeDp)));
        return g;
    }

    /** A glass capsule with a text label (Cancel, Done, chips). {@code fill} 0 keeps the plain glass tint. */
    static GlassPanel label(Context c, GlassSource source, CharSequence text, int textColor, int fill, int overlay,
                            View.OnClickListener click) {
        GlassPanel g = panel(c, source, -1, fill != 0 ? fill : overlay);
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(16);
        t.setTextColor(textColor);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(Ui.dp(c, 18), 0, Ui.dp(c, 18), 0);
        g.addView(t, new FrameLayout.LayoutParams(-2, -1, Gravity.CENTER));
        g.setClickable(true);
        g.setFocusable(true);
        g.setTag(R.id.tag_elastic, Boolean.TRUE);
        if (click != null) g.setOnClickListener(click);
        g.setMinimumHeight(Ui.dp(c, 40));
        return g;
    }

    /** The text view inside a {@link #label} panel (to change the text later). */
    static TextView labelView(GlassPanel g) {
        return (TextView) g.getChildAt(0);
    }
}
