package com.rvset.hook;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** Draws a bitmap background (cover / fit / stretch) with optional opacity + scrim. */
final class ImageBackgroundDrawable extends Drawable {

    private final Bitmap bitmap;
    private final int mode; // 0 cover, 1 fit, 2 stretch
    private final int scrimColor;
    private int imageAlpha;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Rect src = new Rect();
    private final Rect dst = new Rect();

    ImageBackgroundDrawable(Bitmap bitmap, int mode, int imageAlpha, int scrimColor) {
        this.bitmap = bitmap;
        this.mode = mode;
        this.imageAlpha = imageAlpha;
        this.scrimColor = scrimColor;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        int vw = bounds.width();
        int vh = bounds.height();
        int bw = bitmap.getWidth();
        int bh = bitmap.getHeight();
        if (vw <= 0 || vh <= 0 || bw <= 0 || bh <= 0) {
            src.set(0, 0, bw, bh);
            dst.set(bounds);
            return;
        }
        if (mode == 2) {
            src.set(0, 0, bw, bh);
            dst.set(bounds);
        } else if (mode == 1) {
            src.set(0, 0, bw, bh);
            float scale = Math.min(vw / (float) bw, vh / (float) bh);
            int dw = Math.max(1, (int) (bw * scale));
            int dh = Math.max(1, (int) (bh * scale));
            int left = bounds.left + (vw - dw) / 2;
            int top = bounds.top + (vh - dh) / 2;
            dst.set(left, top, left + dw, top + dh);
        } else {
            float scale = Math.max(vw / (float) bw, vh / (float) bh);
            int sw = Math.min(bw, Math.max(1, (int) (vw / scale + 0.5f)));
            int sh = Math.min(bh, Math.max(1, (int) (vh / scale + 0.5f)));
            int sl = (bw - sw) / 2;
            int st = (bh - sh) / 2;
            src.set(sl, st, sl + sw, st + sh);
            dst.set(bounds);
        }
    }

    @Override
    public void draw(Canvas canvas) {
        if (dst.isEmpty()) {
            dst.set(getBounds());
            if (src.isEmpty()) src.set(0, 0, bitmap.getWidth(), bitmap.getHeight());
        }
        paint.setAlpha(imageAlpha);
        canvas.drawBitmap(bitmap, src, dst, paint);
        if ((scrimColor >>> 24) != 0) {
            paint.setAlpha(255);
            canvas.drawColor(scrimColor);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        imageAlpha = alpha;
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
