package com.coolray.cockpit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import java.util.Locale;

/**
 * Round cluster dial: 240° scale, value arc, needle, big number in the middle.
 * Drawn on a 560 x 560 grid and scaled to the view. Always left-to-right: a dial
 * does not mirror in Arabic, only its caption text does.
 *
 * The needle eases toward each new reading (readings arrive every 200 ms) so it
 * moves like a cluster needle instead of jumping.
 */
final class GaugeView extends View {
    private static final float SIZE = 560f, START = 150f, SWEEP = 240f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();
    private final float max, redFrom, majorStep, labelDivisor;
    private final int minorPerMajor;
    private String unit = "", caption = "";
    private Float target;       // null = no reading
    private float shown;        // needle position
    private long lastFrame;

    GaugeView(Context c, float max, float majorStep, int minorPerMajor, float labelDivisor, float redFrom) {
        super(c);
        this.max = max;
        this.majorStep = majorStep;
        this.minorPerMajor = minorPerMajor;
        this.labelDivisor = labelDivisor;
        this.redFrom = redFrom;
        paint.setFontFeatureSettings("tnum");   // digits do not jiggle as they change
    }

    void setText(String caption, String unit) {
        this.caption = caption;
        this.unit = unit;
        invalidate();
    }

    void setValue(Float value) {
        if (value != null) value = Math.max(0f, Math.min(max, value));
        if (value == null ? target == null : value.equals(target)) return;
        target = value;
        setContentDescription(caption + " " + (value == null ? "—" : Math.round(value) + " " + unit));
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        int size = Math.min(MeasureSpec.getSize(w), MeasureSpec.getSize(h));
        setMeasuredDimension(resolveSize(size, w), resolveSize(size, h));
    }

    private float angle(float v) { return START + SWEEP * v / max; }

    @Override protected void onDraw(Canvas c) {
        float goal = target == null ? 0f : target;
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 1f : Math.min(1f, (now - lastFrame) / 120f);
        lastFrame = now;
        shown += (goal - shown) * dt;
        if (Math.abs(goal - shown) < max / 2000f) shown = goal; else postInvalidateOnAnimation();

        float s = Math.min(getWidth(), getHeight()) / SIZE;
        c.save();
        c.translate((getWidth() - SIZE * s) / 2f, (getHeight() - SIZE * s) / 2f);
        c.scale(s, s);
        float cx = SIZE / 2, cy = SIZE / 2 + 20;

        // track, red zone, value arc
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStrokeWidth(14);
        arc.set(cx - 236, cy - 236, cx + 236, cy + 236);
        paint.setColor(Palette.TRACK);
        c.drawArc(arc, START, SWEEP, false, paint);
        if (redFrom > 0) {
            paint.setColor(Palette.RED_DIM);
            c.drawArc(arc, angle(redFrom), START + SWEEP - angle(redFrom), false, paint);
        }
        if (target != null && shown > 0) {
            paint.setColor(Palette.ACCENT);
            float end = Math.min(shown, redFrom > 0 ? redFrom : max);
            c.drawArc(arc, START, angle(end) - START, false, paint);
            if (redFrom > 0 && shown > redFrom) {
                paint.setColor(Palette.RED);
                c.drawArc(arc, angle(redFrom), angle(shown) - angle(redFrom), false, paint);
            }
        }

        // ticks and labels
        int minors = Math.round(max / majorStep) * minorPerMajor;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Palette.MEDIUM);
        paint.setTextSize(26);
        for (int i = 0; i <= minors; i++) {
            float v = max * i / minors;
            boolean major = i % minorPerMajor == 0;
            double a = Math.toRadians(angle(v));
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            float r1 = 212, r2 = major ? 186 : 200;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(major ? 4 : 2);
            paint.setColor(redFrom > 0 && v >= redFrom ? Palette.RED : major ? Palette.TEXT_2 : Palette.TICK);
            c.drawLine(cx + cos * r1, cy + sin * r1, cx + cos * r2, cy + sin * r2, paint);
            if (major) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(redFrom > 0 && v >= redFrom ? Palette.RED : Palette.TEXT_2);
                String label = String.format(Locale.US, "%d", Math.round(v / labelDivisor));
                c.drawText(label, cx + cos * 156, cy + sin * 156 + 9, paint);
            }
        }

        // needle
        if (target != null) {
            double a = Math.toRadians(angle(shown));
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(6);
            paint.setColor(redFrom > 0 && shown > redFrom ? Palette.RED : Palette.NEEDLE);
            c.drawLine(cx + cos * 168, cy + sin * 168, cx + cos * 226, cy + sin * 226, paint);
        }

        // number, unit, caption
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(target == null ? Palette.TEXT_2 : Palette.TEXT_1);
        paint.setTypeface(Palette.LIGHT);
        paint.setTextSize(116);
        c.drawText(target == null ? "—" : String.format(Locale.US, "%d", Math.round(shown)), cx, cy + 40, paint);
        paint.setTypeface(Palette.MEDIUM);
        paint.setTextSize(28);
        paint.setColor(Palette.TEXT_2);
        c.drawText(unit, cx, cy + 92, paint);
        paint.setTextSize(24);
        c.drawText(caption, cx, cy + 210, paint);
        c.restore();
    }
}
