package com.gallery.app;

import android.content.Context;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import androidx.annotation.RequiresApi;

/**
 * A liquid glass surface: it replays the {@link GlassSource} behind itself, frosted, saturated and refracted at its
 * edges, then adds a tint, a soft sheen, a specular rim and a hairline. It is a normal FrameLayout, so its children
 * (icons, labels, sliders) sit on top of the glass.
 */
final class GlassPanel extends FrameLayout {
    private GlassSource source;
    private int tint = 0x66121212;
    private float corner;
    private float blurDp = 5f;
    private boolean liquid = true;
    private boolean dark = true;

    private final float density;
    private final RenderNode node;
    private final Paint tintPaint = new Paint();
    private final Paint sheenPaint = new Paint();
    private final Paint hairPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rimRect = new RectF();
    private final int[] loc = new int[2];
    private final int[] srcLoc = new int[2];
    private int lastX = Integer.MIN_VALUE;
    private int lastY;
    private int lastSrcX;
    private int lastSrcY;
    private boolean effectDirty = true;
    private int effectEpoch = -1;
    private Object lens;
    private int lensQuality = -1;
    private int flatAlpha = 0xE0;
    private float backdropAlpha = 1f;
    private float lensBoost = 1f;
    private boolean clipOutline = true;
    private final android.graphics.Path clipPath = new android.graphics.Path();

    private final ViewTreeObserver.OnPreDrawListener preDraw = new ViewTreeObserver.OnPreDrawListener() {
        @Override
        public boolean onPreDraw() {
            if (source != null && isShown()) {
                getLocationOnScreen(loc);
                source.getLocationOnScreen(srcLoc);
                if (loc[0] != lastX || loc[1] != lastY || srcLoc[0] != lastSrcX || srcLoc[1] != lastSrcY) {
                    lastX = loc[0];
                    lastY = loc[1];
                    lastSrcX = srcLoc[0];
                    lastSrcY = srcLoc[1];
                    invalidate();
                }
            }
            return true;
        }
    };

    GlassPanel(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        corner = 24f * density;
        node = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? new RenderNode("glass") : null;
        setWillNotDraw(false);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(density);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) rimPaint.setBlendMode(BlendMode.PLUS);
        hairPaint.setStyle(Paint.Style.STROKE);
        hairPaint.setStrokeWidth(Math.max(1f, density * 0.5f));
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(Math.max(1f, density * 0.75f));
        setElevation(3f * density);        // a soft contact shadow so the glass keeps its shape over white pictures
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            setOutlineAmbientShadowColor(0x33000000);
            setOutlineSpotShadowColor(0x59000000);
        }
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius(view.getWidth(), view.getHeight()));
            }
        });
        setClipToOutline(true);
    }

    GlassPanel source(GlassSource s) {
        if (source != s) {
            source = s;
            lastX = Integer.MIN_VALUE;
            invalidate();
        }
        return this;
    }

    GlassSource source() {
        return source;
    }

    GlassPanel tint(int argb) {
        if (tint != argb) {
            tint = argb;
            invalidate();
        }
        return this;
    }

    /** Radius in px; a negative value or a huge one makes a capsule / circle. */
    GlassPanel corner(float px) {
        float v = px < 0f ? 10000f : px;
        if (corner != v) {
            corner = v;
            effectDirty = true;
            rebuildRim();
            invalidateOutline();
            invalidate();
        }
        return this;
    }

    GlassPanel blurDp(float dp) {
        if (blurDp != dp) {
            blurDp = dp;
            effectDirty = true;
            invalidate();
        }
        return this;
    }

    GlassPanel liquid(boolean on) {
        if (liquid != on) {
            liquid = on;
            effectDirty = true;
            invalidate();
        }
        return this;
    }

    GlassPanel dark(boolean on) {
        if (dark != on) {
            dark = on;
            rebuildRim();
            invalidate();
        }
        return this;
    }

    /** How much of the backdrop (the lens) shows: 0 = only tint, sheen and rim; 1 = the full glass. */
    GlassPanel backdropAlpha(float a) {
        float v = Math.max(0f, Math.min(1f, a));
        if (backdropAlpha != v) {
            backdropAlpha = v;
            invalidate();
        }
        return this;
    }

    /** Strength of the edge refraction (1 = normal). */
    GlassPanel lensBoost(float v) {
        if (lensBoost != v) {
            lensBoost = v;
            effectDirty = true;
            invalidate();
        }
        return this;
    }

    /**
     * false lets the content (and a scaled-up copy of this panel) overflow the rounded shape: the glass then clips
     * itself while drawing instead of clipping its children to the outline.
     */
    GlassPanel clipContent(boolean on) {
        clipOutline = on;
        setClipToOutline(on);
        setClipChildren(on);
        invalidate();
        return this;
    }

    GlassPanel flatAlpha(int a) {
        flatAlpha = a;
        invalidate();
        return this;
    }

    private float radius(int w, int h) {
        return Math.min(corner, Math.min(w, h) / 2f);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(preDraw);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (getViewTreeObserver().isAlive()) getViewTreeObserver().removeOnPreDrawListener(preDraw);
        super.onDetachedFromWindow();
    }

    private boolean mirror;

    /** The panel takes the visibility of its (only) child: an encased button that is hidden or gone takes its glass with it. */
    GlassPanel mirrorChild(boolean on) {
        mirror = on;
        return this;
    }

    @Override
    public void requestLayout() {
        super.requestLayout();
        if (mirror && getChildCount() > 0) {
            int v = getChildAt(0).getVisibility();
            if (v != getVisibility()) setVisibility(v);
        }
    }

    /** True when every child is hidden: the glass then disappears with its content (an encased button that was hidden). */
    private boolean hollow() {
        int n = getChildCount();
        if (n == 0) return false;
        for (int i = 0; i < n; i++) if (getChildAt(i).getVisibility() == View.VISIBLE) return false;
        return true;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        boolean gone = getChildCount() > 0;
        for (int i = 0; i < getChildCount() && gone; i++) gone = getChildAt(i).getVisibility() == View.GONE;
        if (gone && source == null) {
            setMeasuredDimension(0, 0);
            return;
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        effectDirty = true;
        rebuildRim();
    }

    private void rebuildRim() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        rimRect.set(0f, 0f, w, h);
        float r = radius(w, h);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            rimPaint.setShader(Fx33.highlight(w, h, r, dark));
        } else {
            rimPaint.setShader(new LinearGradient(0f, 0f, 0f, h,
                    new int[]{dark ? 0x66FFFFFF : 0xB3FFFFFF, 0x14FFFFFF, 0x0AFFFFFF, dark ? 0x2EFFFFFF : 0x66FFFFFF},
                    new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP));
        }
        sheenPaint.setShader(new LinearGradient(0f, 0f, 0f, h * 0.6f,
                dark ? 0x24FFFFFF : 0x59FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        hairPaint.setColor(dark ? 0x1AFFFFFF : 0x12000000);
        edgePaint.setColor(dark ? 0x38000000 : 0x24000000);
        shadePaint.setColor(dark ? 0x30000000 : 0x00000000);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || hollow()) return;
        float r = radius(w, h);
        if (!clipOutline) {
            canvas.save();
            clipPath.reset();
            clipPath.addRoundRect(0f, 0f, w, h, r, r, android.graphics.Path.Direction.CW);
            canvas.clipPath(clipPath);
        }
        GlassSource src = source;
        RenderNode srcNode = src != null ? src.node : null;
        boolean live = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && node != null && srcNode != null
                && LiquidGlass.liveBlur() && canvas.isHardwareAccelerated();
        int baseAlpha = tint >>> 24;
        if (live) {
            if (backdropAlpha > 0.01f) drawBackdrop(canvas, src, srcNode, w, h);
            int a = Math.min(0xF7, Math.round(baseAlpha * LiquidGlass.tintScale()));
            tintPaint.setColor((tint & 0x00FFFFFF) | (a << 24));
        } else {
            // no live backdrop: a little stronger so labels stay readable, never the old near-opaque black
            int a = Math.min(flatAlpha, Math.round(baseAlpha * LiquidGlass.tintScale() * 1.5f) + 0x20);
            tintPaint.setColor((tint & 0x00FFFFFF) | (a << 24));
        }
        if (shadePaint.getColor() != 0) canvas.drawRect(0f, 0f, w, h, shadePaint);     // keeps white icons readable over a white photo
        canvas.drawRect(0f, 0f, w, h, tintPaint);
        if (liquid && LiquidGlass.quality() != LiquidGlass.QUALITY_FLAT) {
            canvas.drawRect(0f, 0f, w, h * 0.6f, sheenPaint);
            canvas.drawRoundRect(rimRect, r, r, rimPaint);
            canvas.drawRoundRect(rimRect, r, r, hairPaint);
        }
        canvas.drawRoundRect(rimRect, r, r, edgePaint);                                  // a thin dark edge that survives any backdrop
        if (!clipOutline) canvas.restore();
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private void drawBackdrop(Canvas canvas, GlassSource src, RenderNode srcNode, int w, int h) {
        RenderNode n = node;
        getLocationOnScreen(loc);
        src.getLocationOnScreen(srcLoc);
        lastX = loc[0];
        lastY = loc[1];
        lastSrcX = srcLoc[0];
        lastSrcY = srcLoc[1];
        n.setPosition(0, 0, w, h);
        n.setAlpha(backdropAlpha);
        if (effectDirty || effectEpoch != LiquidGlass.epoch()) {
            effectDirty = false;
            effectEpoch = LiquidGlass.epoch();
            n.setRenderEffect(buildEffect(w, h));
        }
        Canvas recording = n.beginRecording();
        try {
            int ground = src.ground();
            if (ground != 0) recording.drawColor(ground);
            recording.translate(srcLoc[0] - loc[0], srcLoc[1] - loc[1]);
            recording.drawRenderNode(srcNode);
        } finally {
            n.endRecording();
        }
        canvas.drawRenderNode(n);
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private RenderEffect buildEffect(int w, int h) {
        boolean full = LiquidGlass.quality() == LiquidGlass.QUALITY_FULL;
        float blur = Math.max(1f, blurDp * density * LiquidGlass.blurScale() * (full ? 1f : 0.75f));
        ColorMatrix saturate = new ColorMatrix();
        saturate.setSaturation(1.5f);
        RenderEffect frost = RenderEffect.createBlurEffect(blur, blur,
                RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(saturate)), Shader.TileMode.CLAMP);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !liquid || !lensAllowed(w, h)) return frost;
        return Fx33.chain(this, frost, w, h, full);
    }

    private boolean lensAllowed(int w, int h) {
        if (LiquidGlass.quality() == LiquidGlass.QUALITY_FLAT) return false;
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        return (long) w * h <= 0.4f * m.widthPixels * m.heightPixels;
    }

    /** Everything that needs RuntimeShader (API 33) lives here so older devices never load it. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static final class Fx33 {
        static RuntimeShader highlight(int w, int h, float r, boolean dark) {
            RuntimeShader s = new RuntimeShader(GlassShaders.highlight());
            s.setColorUniform("color", dark ? 0x80FFFFFF : 0xCCFFFFFF);
            s.setFloatUniform("angle", (float) Math.toRadians(45.0));
            s.setFloatUniform("falloff", 1f);
            s.setFloatUniform("size", (float) w, (float) h);
            s.setFloatUniform("radius", r);
            return s;
        }

        static RenderEffect chain(GlassPanel p, RenderEffect frost, int w, int h, boolean full) {
            if (p.lens == null || p.lensQuality != LiquidGlass.quality()) {
                p.lens = new RuntimeShader(full ? GlassShaders.refraction() : GlassShaders.lite());
                p.lensQuality = LiquidGlass.quality();
            }
            RuntimeShader shader = (RuntimeShader) p.lens;
            shader.setFloatUniform("size", (float) w, (float) h);
            shader.setFloatUniform("radius", p.radius(w, h));
            shader.setFloatUniform("refractionHeight", 24f * p.density);
            shader.setFloatUniform("refractionAmount", -24f * p.density * p.lensBoost);
            shader.setFloatUniform("depthEffect", 1f);
            if (full) shader.setFloatUniform("chromaticAberration", 1f);
            return RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"), frost);
        }
    }
}
