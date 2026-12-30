package com.rvset.hook;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * All UI icons are drawn with Canvas here (24x24 design grid, rounded caps).
 * The Rvset brand mark (gradient squircle + white R) lives in brandMark().
 */
final class Glyphs {

    enum Kind {
        POWER, LINK, STREAM, COPY, REFRESH, TRASH, SLIDERS, TARGET,
        TERMINAL, CHIP, SCAN, CLOSE, CHEVRON, PIN, INJECT, LOCK, IMAGE
    }

    private Glyphs() {
    }

    static void draw(Canvas c, Kind kind, float cx, float cy, float size, int color, float stroke) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(stroke * 24f / Math.max(size, 1f));
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        float s = size / 24f;
        c.save();
        c.translate(cx, cy);
        c.scale(s, s);
        Path path = new Path();
        switch (kind) {
            case POWER: {
                c.drawArc(new RectF(-7f, -7f, 7f, 7f), -55f, 290f, false, p);
                c.drawLine(0f, -11f, 0f, 0f, p);
                break;
            }
            case LINK: {
                c.drawRoundRect(new RectF(-11f, -5f, 1f, 5f), 5f, 5f, p);
                c.drawRoundRect(new RectF(-1f, -5f, 11f, 5f), 5f, 5f, p);
                c.drawLine(-4f, 0f, 4f, 0f, p);
                break;
            }
            case STREAM: {
                path.moveTo(-11f, 3f);
                path.lineTo(-6f, 3f);
                path.lineTo(-3.5f, -7f);
                path.lineTo(0f, 7f);
                path.lineTo(3f, -2f);
                path.lineTo(5f, 3f);
                path.lineTo(11f, 3f);
                c.drawPath(path, p);
                break;
            }
            case COPY: {
                c.drawRoundRect(new RectF(-9f, -9f, 3f, 3f), 3f, 3f, p);
                c.drawRoundRect(new RectF(-3f, -3f, 9f, 9f), 3f, 3f, p);
                break;
            }
            case REFRESH: {
                float r = 8.4f;
                float start = -52f;
                c.drawArc(new RectF(-r, -r, r, r), start, 288f, false, p);
                double th = Math.toRadians(start);
                float sx = (float) (r * Math.cos(th));
                float sy = (float) (r * Math.sin(th));
                float tx = (float) -Math.sin(th);
                float ty = (float) Math.cos(th);
                float tipX = sx + tx * 1.2f;
                float tipY = sy + ty * 1.2f;
                float bx = sx - tx * 3.2f;
                float by = sy - ty * 3.2f;
                float px = -ty;
                float py = tx;
                path.moveTo(tipX, tipY);
                path.lineTo(bx + px * 2.7f, by + py * 2.7f);
                path.lineTo(bx - px * 2.7f, by - py * 2.7f);
                path.close();
                Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
                f.setColor(color);
                f.setStyle(Paint.Style.FILL);
                c.drawPath(path, f);
                break;
            }
            case TRASH: {
                c.drawLine(-9f, -6f, 9f, -6f, p);
                c.drawRoundRect(new RectF(-6f, -6f, 6f, 9f), 2.5f, 2.5f, p);
                c.drawLine(-3f, -9f, -3f, -6f, p);
                c.drawLine(3f, -9f, 3f, -6f, p);
                c.drawLine(-2.4f, -1.5f, -2.4f, 5f, p);
                c.drawLine(2.4f, -1.5f, 2.4f, 5f, p);
                break;
            }
            case SLIDERS: {
                c.drawLine(-11f, -6f, 11f, -6f, p);
                c.drawLine(-11f, 0f, 11f, 0f, p);
                c.drawLine(-11f, 6f, 11f, 6f, p);
                Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
                f.setColor(color);
                c.drawCircle(-3f, -6f, 2.7f, f);
                c.drawCircle(4f, 0f, 2.7f, f);
                c.drawCircle(-5f, 6f, 2.7f, f);
                break;
            }
            case TARGET: {
                c.drawCircle(0f, 0f, 9f, p);
                c.drawCircle(0f, 0f, 4f, p);
                Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
                f.setColor(color);
                c.drawCircle(0f, 0f, 1.5f, f);
                break;
            }
            case TERMINAL: {
                c.drawRoundRect(new RectF(-10f, -8f, 10f, 8f), 3f, 3f, p);
                path.moveTo(-5f, -2.5f);
                path.lineTo(-2f, 0.5f);
                path.lineTo(-5f, 3.5f);
                c.drawPath(path, p);
                c.drawLine(0f, 4f, 5.5f, 4f, p);
                break;
            }
            case CHIP: {
                c.drawRoundRect(new RectF(-6f, -6f, 6f, 6f), 2.5f, 2.5f, p);
                c.drawRoundRect(new RectF(-2.2f, -2.2f, 2.2f, 2.2f), 1f, 1f, p);
                for (int i = -4; i <= 4; i += 4) {
                    c.drawLine(i, -10f, i, -6f, p);
                    c.drawLine(i, 6f, i, 10f, p);
                    c.drawLine(-10f, i, -6f, i, p);
                    c.drawLine(6f, i, 10f, i, p);
                }
                break;
            }
            case SCAN: {
                RectF r1 = new RectF(-11f, -11f, 11f, 11f);
                RectF r2 = new RectF(-7f, -7f, 7f, 7f);
                c.drawArc(r1, -160f, 130f, false, p);
                c.drawArc(r1, 20f, 130f, false, p);
                c.drawArc(r2, -120f, 60f, false, p);
                Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
                f.setColor(color);
                c.drawCircle(0f, 0f, 2f, f);
                c.drawLine(0f, 0f, 6f, -6f, p);
                break;
            }
            case CLOSE: {
                c.drawLine(-8f, -8f, 8f, 8f, p);
                c.drawLine(-8f, 8f, 8f, -8f, p);
                break;
            }
            case CHEVRON: {
                path.moveTo(-5f, -2.5f);
                path.lineTo(0f, 2.5f);
                path.lineTo(5f, -2.5f);
                c.drawPath(path, p);
                break;
            }
            case PIN: {
                c.drawLine(0f, -10f, 0f, 0f, p);
                c.drawRoundRect(new RectF(-6f, 0f, 6f, 6f), 2.5f, 2.5f, p);
                c.drawLine(0f, 6f, 0f, 11f, p);
                break;
            }
            case INJECT: {
                c.drawLine(0f, -10f, 0f, 3f, p);
                path.moveTo(-4.5f, -1.5f);
                path.lineTo(0f, 3f);
                path.lineTo(4.5f, -1.5f);
                c.drawPath(path, p);
                c.drawLine(-8f, 8f, 8f, 8f, p);
                break;
            }
            case IMAGE: {
                c.drawRoundRect(new RectF(-10f, -8f, 10f, 8f), 2.5f, 2.5f, p);
                Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
                f.setColor(color);
                c.drawCircle(-4.5f, -3.5f, 1.4f, f);
                path.moveTo(-7.5f, 6f);
                path.lineTo(-2.5f, 0f);
                path.lineTo(0.5f, 3f);
                path.lineTo(3.5f, -1f);
                path.lineTo(8f, 6f);
                c.drawPath(path, p);
                break;
            }
            case LOCK: {
                c.drawRoundRect(new RectF(-7f, -1f, 7f, 9f), 3f, 3f, p);
                c.drawArc(new RectF(-5f, -9f, 5f, 3f), 180f, 180f, false, p);
                Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
                f.setColor(color);
                c.drawCircle(0f, 4f, 1.4f, f);
                break;
            }
            default:
                break;
        }
        c.restore();
    }

    /**
     * Rvset app mark: deep-navy tile, white R, and the R leg turning into a
     * glowing cyan hook (live instrumentation / injection).
     */
    static void brandMark(Canvas c, float cx, float cy, float size) {
        float half = size / 2f;
        float s = size / 108f;
        float ox = cx - half;
        float oy = cy - half;
        RectF rect = new RectF(ox, oy, ox + size, oy + size);
        float r = size * 0.222f;

        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                new int[]{0xFF070D1F, 0xFF102F8A, 0xFF081431},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(rect, r, r, fill);

        c.save();
        Path clip = new Path();
        clip.addRoundRect(rect, r, r, Path.Direction.CW);
        c.clipPath(clip);
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setShader(new RadialGradient(ox + 82f * s, oy + 82f * s, 48f * s,
                new int[]{0x6A63E2FF, 0x2E2E7BFF, 0x002E7BFF},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(rect, glow);
        Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        sheen.setShader(new LinearGradient(0f, oy, 0f, oy + 56f * s,
                new int[]{0x2AFFFFFF, 0x00FFFFFF},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(rect.left, rect.top, rect.right, oy + 56f * s, sheen);
        c.restore();

        Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(1.2f * s);
        edge.setColor(0x22FFFFFF);
        c.drawRoundRect(rect, r, r, edge);

        Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
        white.setStyle(Paint.Style.STROKE);
        white.setStrokeWidth(9.5f * s);
        white.setColor(0xFFFFFFFF);
        white.setStrokeCap(Paint.Cap.ROUND);
        white.setStrokeJoin(Paint.Join.ROUND);

        c.drawLine(ox + 36f * s, oy + 29f * s, ox + 36f * s, oy + 79f * s, white);

        Path bowl = new Path();
        bowl.moveTo(ox + 36f * s, oy + 29f * s);
        bowl.lineTo(ox + 56f * s, oy + 29f * s);
        bowl.cubicTo(ox + 66.5f * s, oy + 29f * s, ox + 72f * s, oy + 35f * s,
                ox + 72f * s, oy + 43f * s);
        bowl.cubicTo(ox + 72f * s, oy + 51f * s, ox + 66.5f * s, oy + 57f * s,
                ox + 56f * s, oy + 57f * s);
        bowl.lineTo(ox + 36f * s, oy + 57f * s);
        c.drawPath(bowl, white);

        Path leg = new Path();
        leg.moveTo(ox + 50f * s, oy + 57f * s);
        leg.cubicTo(ox + 55f * s, oy + 63f * s, ox + 60f * s, oy + 69f * s,
                ox + 64f * s, oy + 73f * s);
        c.drawPath(leg, white);

        Paint cyan = new Paint(Paint.ANTI_ALIAS_FLAG);
        cyan.setStyle(Paint.Style.STROKE);
        cyan.setStrokeWidth(9.5f * s);
        cyan.setColor(0xFF63E2FF);
        cyan.setStrokeCap(Paint.Cap.ROUND);
        cyan.setStrokeJoin(Paint.Join.ROUND);
        Path hook = new Path();
        hook.moveTo(ox + 64f * s, oy + 73f * s);
        hook.cubicTo(ox + 69f * s, oy + 79f * s, ox + 78f * s, oy + 80f * s,
                ox + 83f * s, oy + 72f * s);
        hook.cubicTo(ox + 85f * s, oy + 67f * s, ox + 82f * s, oy + 62f * s,
                ox + 77f * s, oy + 61f * s);
        c.drawPath(hook, cyan);

        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(1.15f * s);
        ring.setColor(0x3863E2FF);
        c.drawCircle(ox + 77f * s, oy + 61f * s, 6.2f * s, ring);
        ring.setStrokeWidth(0.9f * s);
        ring.setColor(0x1A63E2FF);
        c.drawCircle(ox + 77f * s, oy + 61f * s, 9.5f * s, ring);

        Paint dotGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
        dotGlow.setColor(0x3863E2FF);
        c.drawCircle(ox + 77f * s, oy + 61f * s, 5.2f * s, dotGlow);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(0xFFC8FAFF);
        c.drawCircle(ox + 77f * s, oy + 61f * s, 3.2f * s, dot);
    }
}
