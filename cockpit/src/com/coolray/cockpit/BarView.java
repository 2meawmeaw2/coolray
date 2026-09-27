package com.coolray.cockpit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/**
 * Title and value on one line, a segmented bar under it (fuel E..F, coolant C..H).
 * The bar always fills left to right like the cluster's; the text follows the
 * layout direction.
 */
final class BarView extends View {
    private static final int SEGMENTS = 16;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float min, max, warnBelow, warnAbove;
    private final String lowLabel, highLabel;
    private String title = "", text = "—";
    private Float value;

    /** warnBelow / warnAbove: NaN when that side never warns. */
    BarView(Context c, float min, float max, float warnBelow, float warnAbove, String lowLabel, String highLabel) {
        super(c);
        this.min = min; this.max = max;
        this.warnBelow = warnBelow; this.warnAbove = warnAbove;
        this.lowLabel = lowLabel; this.highLabel = highLabel;
        paint.setFontFeatureSettings("tnum");
    }

    void setTitle(String title) { this.title = title; invalidate(); }

    void setValue(Float value, String text) {
        if ((value == null ? this.value == null : value.equals(this.value)) && text.equals(this.text)) return;
        this.value = value;
        this.text = text;
        setContentDescription(title + " " + text);
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(resolveSize(480, w), resolveSize(92, h));
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth();
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        paint.setTypeface(Palette.MEDIUM);
        paint.setTextSize(24);
        paint.setColor(Palette.TEXT_2);
        paint.setTextAlign(rtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
        c.drawText(title, rtl ? w : 0, 26, paint);
        boolean warn = value != null
                && (!Float.isNaN(warnBelow) && value < warnBelow || !Float.isNaN(warnAbove) && value > warnAbove);
        paint.setTextSize(30);
        paint.setColor(value == null ? Palette.TEXT_2 : warn ? Palette.AMBER : Palette.TEXT_1);
        paint.setTextAlign(rtl ? Paint.Align.LEFT : Paint.Align.RIGHT);
        c.drawText(text, rtl ? 0 : w, 28, paint);

        // segments, LTR: low label, bar, high label
        paint.setTextSize(20);
        paint.setColor(Palette.TEXT_2);
        paint.setTextAlign(Paint.Align.LEFT);
        c.drawText(lowLabel, 0, 78, paint);
        paint.setTextAlign(Paint.Align.RIGHT);
        c.drawText(highLabel, w, 78, paint);
        float x0 = 34, x1 = w - 34, gap = 4, seg = (x1 - x0 - gap * (SEGMENTS - 1)) / SEGMENTS;
        float frac = value == null ? 0 : Math.max(0, Math.min(1, (value - min) / (max - min)));
        int lit = value == null ? 0 : Math.max(1, Math.round(frac * SEGMENTS));
        for (int i = 0; i < SEGMENTS; i++) {
            paint.setColor(i < lit ? (warn ? Palette.AMBER : Palette.ACCENT) : Palette.TRACK);
            float x = x0 + i * (seg + gap);
            c.drawRoundRect(x, 58, x + seg, 80, 3, 3, paint);
        }
    }
}
