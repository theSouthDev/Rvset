package com.rvset.hook;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * iOS-style segmented control with a sliding, stretching indicator.
 * The white thumb moves between segments and bulges horizontally mid-flight,
 * then settles back to the segment width.
 */
final class SegmentedControl extends View {

    interface Listener {
        void onChanged(int index);
    }

    private final String[] labels;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbShadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unselText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private final float scaled;
    private int selected = 0;
    private float tabW;
    private float baseW;
    private float thumbX;
    private float thumbW;
    private ValueAnimator anim;
    private Listener listener;

    SegmentedControl(Context c, String[] labels) {
        super(c);
        this.labels = labels;
        density = c.getResources().getDisplayMetrics().density;
        scaled = c.getResources().getDisplayMetrics().scaledDensity;
        track.setColor(0x1F767680);
        thumb.setColor(UiPalette.WHITE);
        thumbShadow.setColor(0x1A000000);
        Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        selText.setTypeface(medium);
        unselText.setTypeface(medium);
        selText.setColor(UiPalette.LABEL);
        unselText.setColor(UiPalette.LABEL2);
        selText.setTextAlign(Paint.Align.CENTER);
        unselText.setTextAlign(Paint.Align.CENTER);
        selText.setTextSize(13f * scaled);
        unselText.setTextSize(13f * scaled);
        setClickable(true);
        setFocusable(true);
    }

    void setListener(Listener l) {
        listener = l;
    }

    int getSelected() {
        return selected;
    }

    void setSelected(int index, boolean animate) {
        index = Math.max(0, Math.min(labels.length - 1, index));
        if (tabW <= 0) {
            selected = index;
            return;
        }
        if (animate) {
            animateTo(index);
        } else {
            if (anim != null) {
                anim.cancel();
                anim = null;
            }
            selected = index;
            thumbW = baseW;
            thumbX = xFor(index);
            invalidate();
        }
    }

    private float xFor(int index) {
        float inset = 2f * density;
        return index * tabW + inset;
    }

    private void animateTo(int target) {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        final int from = selected;
        selected = target;
        final float startCenter = thumbX + thumbW / 2f;
        final float endCenter = (target + 0.5f) * tabW;
        final float startW = thumbW;
        final float bulge = baseW * (Math.abs(target - from) >= 2 ? 0.42f : 0.30f);
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(320);
        anim.setInterpolator(new DecelerateInterpolator(1.5f));
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                float p = (Float) a.getAnimatedValue();
                float center = startCenter + (endCenter - startCenter) * p;
                float stretch = 4f * p * (1f - p) * bulge;
                float width = startW + (baseW - startW) * p + stretch;
                float inset = 2f * density;
                float lo = inset;
                float hi = getWidth() - inset - width;
                float x = center - width / 2f;
                if (x < lo) x = lo;
                if (x > hi) x = hi;
                thumbX = x;
                thumbW = width;
                invalidate();
            }
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                thumbW = baseW;
                thumbX = xFor(selected);
                invalidate();
            }
        });
        anim.start();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        setMeasuredDimension(w, (int) (34f * density + 0.5f));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        tabW = w / (float) labels.length;
        baseW = tabW - 4f * density;
        if (baseW < 0) baseW = tabW;
        if (anim == null || !anim.isRunning()) {
            thumbW = baseW;
            thumbX = xFor(selected);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_UP) {
            if (tabW > 0) {
                int idx = (int) (e.getX() / tabW);
                idx = Math.max(0, Math.min(labels.length - 1, idx));
                if (idx != selected) {
                    animateTo(idx);
                    if (listener != null) listener.onChanged(idx);
                }
            }
            performClick();
            return true;
        }
        if (e.getAction() == MotionEvent.ACTION_DOWN) return true;
        return super.onTouchEvent(e);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float d = density;
        float trackR = 9f * d;
        rect.set(0, 0, w, h);
        canvas.drawRoundRect(rect, trackR, trackR, track);

        float inset = 2f * d;
        float thumbH = h - 2f * inset;
        float thumbR = 7f * d;
        rect.set(thumbX, inset + 0.8f * d, thumbX + thumbW, h - inset + 0.8f * d);
        canvas.drawRoundRect(rect, thumbR, thumbR, thumbShadow);
        rect.set(thumbX, inset, thumbX + thumbW, h - inset);
        canvas.drawRoundRect(rect, thumbR, thumbR, thumb);

        Paint.FontMetrics fm = selText.getFontMetrics();
        float baseline = h / 2f - (fm.ascent + fm.descent) / 2f;
        for (int i = 0; i < labels.length; i++) {
            float cx = (i + 0.5f) * tabW;
            canvas.drawText(labels[i], cx, baseline, i == selected ? selText : unselText);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        super.onDetachedFromWindow();
    }
}
