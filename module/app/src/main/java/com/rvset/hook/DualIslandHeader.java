package com.rvset.hook;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

/**
 * Two iOS-style capsules. Tapping one expands it while the other folds down to
 * an icon-only pill ("开"); tapping the active one folds both back ("合").
 */
final class DualIslandHeader extends ViewGroup {

    interface Listener {
        void onOpened(int index);

        void onClosed();
    }

    private final Island[] islands = new Island[2];
    private final float density;
    private final int gapPx;
    private final int heightPx;
    private final int minIslandPx;
    private int active = -1;
    private float open = 0f;
    private ValueAnimator anim;
    private Listener listener;
    private int w0;
    private int w1;

    DualIslandHeader(Context c, String label0, Glyphs.Kind kind0,
                     String label1, Glyphs.Kind kind1) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        gapPx = dp(8);
        heightPx = dp(56);
        minIslandPx = dp(56);
        setWillNotDraw(true);
        setClipChildren(false);
        setClipToPadding(false);
        String[] labels = {label0, label1};
        Glyphs.Kind[] kinds = {kind0, kind1};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            Island isl = new Island(c);
            isl.setLabel(labels[i]);
            isl.setGlyph(kinds[i]);
            isl.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    toggle(idx);
                }
            });
            isl.setActive(false);
            islands[i] = isl;
            addView(isl);
        }
    }

    void setListener(Listener l) {
        listener = l;
    }

    int activeIndex() {
        return active;
    }

    void open(int index) {
        if (index < 0 || index > 1 || active != -1) return;
        active = index;
        islands[active].setActive(true);
        animateTo(1f, null);
        if (listener != null) listener.onOpened(index);
    }

    private void toggle(int index) {
        if (active == -1) {
            active = index;
            islands[index].setActive(true);
            animateTo(1f, null);
            if (listener != null) listener.onOpened(index);
        } else if (active == index) {
            animateTo(0f, new Runnable() {
                @Override
                public void run() {
                    active = -1;
                    islands[0].setActive(false);
                    islands[1].setActive(false);
                    requestLayout();
                    if (listener != null) listener.onClosed();
                }
            });
        } else {
            final int next = index;
            animateTo(0f, new Runnable() {
                @Override
                public void run() {
                    active = next;
                    islands[0].setActive(next == 0);
                    islands[1].setActive(next == 1);
                    animateTo(1f, null);
                    if (listener != null) listener.onOpened(next);
                }
            });
        }
    }

    private void animateTo(float target, final Runnable end) {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        anim = ValueAnimator.ofFloat(open, target);
        anim.setDuration(280);
        anim.setInterpolator(new DecelerateInterpolator(1.6f));
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                open = (Float) a.getAnimatedValue();
                requestLayout();
            }
        });
        final ValueAnimator thisAnim = anim;
        anim.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (!cancelled && thisAnim == anim && end != null) end.run();
            }
        });
        anim.start();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int avail = Math.max(0, width - getPaddingLeft() - getPaddingRight() - gapPx);
        int half = avail / 2;
        if (active == -1) {
            w0 = half;
            w1 = avail - half;
        } else {
            int inactiveHalf = Math.min(half, minIslandPx);
            int inactiveW = (int) (half + (inactiveHalf - half) * open);
            int activeW = avail - inactiveW;
            if (active == 0) {
                w0 = activeW;
                w1 = inactiveW;
            } else {
                w0 = inactiveW;
                w1 = activeW;
            }
        }
        int childSpec = MeasureSpec.makeMeasureSpec(heightPx, MeasureSpec.EXACTLY);
        islands[0].measure(MeasureSpec.makeMeasureSpec(Math.max(0, w0), MeasureSpec.EXACTLY), childSpec);
        islands[1].measure(MeasureSpec.makeMeasureSpec(Math.max(0, w1), MeasureSpec.EXACTLY), childSpec);
        setMeasuredDimension(width, heightPx + getPaddingTop() + getPaddingBottom());
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int left = getPaddingLeft();
        int top = getPaddingTop();
        islands[0].layout(left, top, left + w0, top + heightPx);
        islands[1].layout(left + w0 + gapPx, top, left + w0 + gapPx + w1, top + heightPx);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        super.onDetachedFromWindow();
    }

    private int dp(float v) {
        return (int) (v * density + 0.5f);
    }

    static final class Island extends View {
        private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float density;
        private String label = "";
        private Glyphs.Kind glyph = Glyphs.Kind.LINK;
        private boolean active;

        Island(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            text.setTextSize(15f * c.getResources().getDisplayMetrics().scaledDensity);
        }

        void setLabel(String s) {
            label = s;
        }

        void setGlyph(Glyphs.Kind k) {
            glyph = k;
        }

        void setActive(boolean a) {
            active = a;
            float d = getResources().getDisplayMetrics().density;
            setElevation((a ? 4f : 2f) * d);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 1 || h <= 1) return;
            float radius = h / 2f;
            float d = density;
            pill.setStyle(Paint.Style.FILL);
            pill.setColor(active ? UiPalette.BLUE : UiPalette.CARD);
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, radius, radius, pill);

            boolean compact = w < 104f * d;
            float glyphSize = Math.min(19f * d, h - 24f * d);
            float gx = compact ? w / 2f : 24f * d;
            int fg = active ? UiPalette.WHITE : UiPalette.BLUE;
            Glyphs.draw(canvas, glyph, gx, h / 2f, glyphSize, fg, 1.9f * d);

            float tx = 42f * d;
            if (!compact && w > tx + 24f * d) {
                text.setColor(active ? UiPalette.WHITE : UiPalette.LABEL);
                Paint.FontMetrics fm = text.getFontMetrics();
                float baseline = h / 2f - (fm.ascent + fm.descent) / 2f;
                canvas.drawText(label, tx, baseline, text);
            }
        }
    }
}
