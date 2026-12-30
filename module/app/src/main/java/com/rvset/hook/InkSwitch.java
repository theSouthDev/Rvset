package com.rvset.hook;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** iOS-style switch: 51x31dp, green when on, white thumb. */
final class InkSwitch extends View {

    interface Listener {
        void onChanged(boolean checked);
    }

    private boolean checked;
    private float fraction;
    private Listener listener;
    private ValueAnimator anim;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    InkSwitch(Context context) {
        super(context);
        setClickable(true);
        setFocusable(true);
    }

    void setChecked(boolean v) {
        setChecked(v, false);
    }

    void setChecked(boolean v, boolean animate) {
        checked = v;
        float target = v ? 1f : 0f;
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        if (!animate) {
            fraction = target;
            invalidate();
            return;
        }
        anim = ValueAnimator.ofFloat(fraction, target);
        anim.setDuration(190);
        anim.setInterpolator(new DecelerateInterpolator(1.4f));
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                fraction = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.start();
    }

    boolean isChecked() {
        return checked;
    }

    void setListener(Listener l) {
        listener = l;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        float d = getResources().getDisplayMetrics().density;
        setMeasuredDimension(resolveSize((int) (51 * d + 0.5f), wSpec),
                resolveSize((int) (31 * d + 0.5f), hSpec));
    }

    @Override
    public boolean performClick() {
        checked = !checked;
        setChecked(checked, true);
        if (listener != null) listener.onChanged(checked);
        return super.performClick();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float d = getResources().getDisplayMetrics().density;
        if (w <= 2 * d || h <= 2 * d) return;
        float r = (h - 2 * d) / 2f;
        rect.set(d, d, w - d, h - d);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(blend(0xFFE9E9EA, 0xFF34C759, fraction));
        canvas.drawRoundRect(rect, r, r, paint);
        // faint outline on the off state
        if (fraction < 1f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.6f * d);
            paint.setColor(0x14000000);
            canvas.drawRoundRect(rect, r, r, paint);
        }

        float thumbR = r - 0.8f * d;
        float left = d + 1.4f * d + thumbR;
        float right = w - d - 1.4f * d - thumbR;
        float tx = left + (right - left) * fraction;
        float ty = h / 2f;

        shadow.setColor(0x26000000);
        canvas.drawCircle(tx, ty + 0.8f * d, thumbR + 0.3f * d, shadow);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF);
        canvas.drawCircle(tx, ty, thumbR, paint);
    }

    private static int blend(int a, int b, float f) {
        int ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff;
        int br = (b >> 16) & 0xff, bg = (b >> 8) & 0xff, bb = b & 0xff;
        int r = (int) (ar + (br - ar) * f);
        int g = (int) (ag + (bg - ag) * f);
        int bl = (int) (ab + (bb - ab) * f);
        return 0xff000000 | (r << 16) | (g << 8) | bl;
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        super.onDetachedFromWindow();
    }
}
