package com.rvset.hook;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

/** The Rvset brand mark drawn by Glyphs.brandMark. */
final class BrandView extends View {
    BrandView(Context c) {
        super(c);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float size = Math.min(w, h);
        Glyphs.brandMark(canvas, w / 2f, h / 2f, size);
    }
}
