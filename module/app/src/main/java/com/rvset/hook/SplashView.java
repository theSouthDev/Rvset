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
import android.view.animation.AccelerateDecelerateInterpolator;

/** iOS-style launch animation: brand mark pops in, title/subtitle fade, two pills split. */
final class SplashView extends View {

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private final float scaled;
    private ValueAnimator anim;
    private Runnable done;
    private boolean finished;
    private float progress;

    SplashView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        scaled = c.getResources().getDisplayMetrics().scaledDensity;
        setClickable(true);
        setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                skip();
            }
        });
    }

    void start(final Runnable onDone) {
        done = onDone;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(1150);
        anim.setInterpolator(new AccelerateDecelerateInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                progress = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                fadeOut();
            }
        });
        anim.start();
    }

    private void skip() {
        if (anim != null && anim.isRunning()) anim.cancel();
        fadeOut();
    }

    private void fadeOut() {
        if (finished) return;
        finished = true;
        animate().alpha(0f).setDuration(260).setListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (done != null) done.run();
            }
        }).start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        canvas.drawColor(UiPalette.BG);

        float cx = w / 2f;
        float cy = h * 0.38f;

        float p1 = clamp(progress / 0.45f);
        float e1 = 1f - (1f - p1) * (1f - p1);
        int alpha1 = (int) (255 * e1);
        float scale = 0.82f + 0.18f * e1;
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(scale, scale);
        canvas.saveLayerAlpha(-90 * density, -90 * density, 90 * density, 90 * density, alpha1);
        Glyphs.brandMark(canvas, 0f, 0f, 92f * density);
        canvas.restore();
        canvas.restore();

        float p2 = clamp((progress - 0.22f) / 0.38f);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        textPaint.setTextSize(34f * scaled);
        textPaint.setColor(UiPalette.LABEL);
        textPaint.setAlpha((int) (255 * p2));
        float ty = cy + 94f * density + (1f - p2) * 8f * density;
        canvas.drawText("Rvset", cx, ty, textPaint);

        float p3 = clamp((progress - 0.40f) / 0.38f);
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        textPaint.setTextSize(14.5f * scaled);
        textPaint.setColor(UiPalette.SECONDARY);
        textPaint.setAlpha((int) (255 * p3));
        canvas.drawText("实时注入调试 · LSPosed", cx, ty + 26f * density, textPaint);

        float p4 = clamp((progress - 0.50f) / 0.40f);
        float gap = (4f + 14f * p4) * density;
        float pw = 34f * density;
        float ph = 9f * density;
        float py = ty + 56f * density;
        int pa = (int) (255 * p4);
        pillPaint.setStyle(Paint.Style.FILL);
        pillPaint.setColor(UiPalette.BLUE);
        pillPaint.setAlpha(pa);
        rect.set(cx - gap - pw, py, cx - gap, py + ph);
        canvas.drawRoundRect(rect, ph / 2f, ph / 2f, pillPaint);
        pillPaint.setColor(0xFF64D2FF);
        rect.set(cx + gap, py, cx + gap + pw, py + ph);
        canvas.drawRoundRect(rect, ph / 2f, ph / 2f, pillPaint);

        textPaint.setTextAlign(Paint.Align.RIGHT);
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        textPaint.setTextSize(12f * scaled);
        textPaint.setColor(UiPalette.TERTIARY);
        textPaint.setAlpha((int) (255 * p3));
        canvas.drawText("0.7.0", w - 24f * density, h - 26f * density, textPaint);
        textPaint.setAlpha(255);
        pillPaint.setAlpha(255);
    }

    private static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        super.onDetachedFromWindow();
    }
}
