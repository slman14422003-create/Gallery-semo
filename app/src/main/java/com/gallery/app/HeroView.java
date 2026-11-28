package com.gallery.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * Picture used by the open / close zoom transition. It never goes through a layout pass: the rectangle is only a
 * clip, and the picture is always drawn "cover" inside it. The grid tile shows the centre of the photo, so the
 * transition starts from exactly what the tile shows and ends on the whole photo, with no cut and no jump.
 */
final class HeroView extends View {
    private Drawable image;
    private final RectF rect = new RectF();

    HeroView(Context c) {
        super(c);
        setWillNotDraw(false);
    }

    void setImage(Drawable d) {
        image = d;
        invalidate();
    }

    boolean hasImage() {
        return image != null;
    }

    int imageWidth() {
        return image == null ? 0 : image.getIntrinsicWidth();
    }

    int imageHeight() {
        return image == null ? 0 : image.getIntrinsicHeight();
    }

    void setRect(RectF r) {
        rect.set(r);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Drawable d = image;
        if (d == null || rect.width() < 1f || rect.height() < 1f) return;
        int iw = d.getIntrinsicWidth(), ih = d.getIntrinsicHeight();
        if (iw <= 0 || ih <= 0) {
            iw = Math.round(rect.width());
            ih = Math.round(rect.height());
        }
        float s = Math.max(rect.width() / iw, rect.height() / ih);
        float dw = iw * s, dh = ih * s;
        float l = rect.left + (rect.width() - dw) / 2f, t = rect.top + (rect.height() - dh) / 2f;
        canvas.save();
        canvas.clipRect(rect);
        d.setBounds(Math.round(l), Math.round(t), Math.round(l + dw), Math.round(t + dh));
        d.draw(canvas);
        canvas.restore();
    }
}
