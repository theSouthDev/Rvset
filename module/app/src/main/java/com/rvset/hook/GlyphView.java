package com.rvset.hook;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Small self-drawn icon view backed by Glyphs. */
final class GlyphView extends View {

    private Glyphs.Kind kind;
    private int color;
    private float strokeDp = 1.7f;

    GlyphView(Context context, Glyphs.Kind kind, int color) {
        super(context);
        this.kind = kind;
        this.color = color;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void setKind(Glyphs.Kind k) {
        kind = k;
        invalidate();
    }

    void setColor(int c) {
        color = c;
        invalidate();
    }

    void setStrokeDp(float dp) {
        strokeDp = dp;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        float size = Math.min(getWidth(), getHeight());
        if (size <= 0) return;
        Glyphs.draw(canvas, kind, getWidth() / 2f, getHeight() / 2f, size,
                color, Math.max(1f, strokeDp * d));
    }
}
