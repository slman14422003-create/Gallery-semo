package com.gallery.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RenderNode;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

/**
 * The content that liquid glass panels look through. Its children are recorded once into a RenderNode that every
 * {@link GlassPanel} then replays (blurred and refracted) behind itself. Never put a panel inside its own source.
 */
final class GlassSource extends FrameLayout {
    final RenderNode node;

    private boolean dirty = true;
    private boolean frozen;
    private int recordedEpoch = -1;

    GlassSource(Context context) {
        this(context, null);
    }

    GlassSource(Context context, AttributeSet attrs) {
        super(context, attrs);
        node = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? new RenderNode("glass-source") : null;
    }

    int ground() {
        android.graphics.drawable.Drawable d = getBackground();
        return d instanceof android.graphics.drawable.ColorDrawable ? ((android.graphics.drawable.ColorDrawable) d).getColor() : 0;
    }

    /** While frozen the last recording is replayed (the screen is covered by another one, no point re-recording). */
    void setFrozen(boolean on) {
        if (frozen != on) {
            frozen = on;
            if (!on) {
                dirty = true;
                invalidate();
            }
        }
    }

    @Override
    public void onDescendantInvalidated(View child, View target) {
        dirty = true;
        super.onDescendantInvalidated(child, target);
    }

    @Override
    public void invalidate() {
        dirty = true;
        super.invalidate();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (changed) dirty = true;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        RenderNode n = node;
        if (n == null || getWidth() <= 0 || getHeight() <= 0 || !canvas.isHardwareAccelerated() || !LiquidGlass.liveBlur()) {
            super.dispatchDraw(canvas);
            return;
        }
        boolean resized = n.getWidth() != getWidth() || n.getHeight() != getHeight();
        boolean stale = dirty || resized || recordedEpoch != LiquidGlass.epoch();
        if (stale && (!frozen || resized)) {
            dirty = false;
            recordedEpoch = LiquidGlass.epoch();
            n.setPosition(0, 0, getWidth(), getHeight());
            Canvas recording = n.beginRecording();
            try {
                super.dispatchDraw(recording);
            } finally {
                n.endRecording();
            }
        }
        canvas.drawRenderNode(n);
    }
}
