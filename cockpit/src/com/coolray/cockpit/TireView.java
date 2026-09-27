package com.coolray.cockpit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.Locale;

/**
 * Car seen from above, nose up, one pressure per wheel. Physical layout, so it
 * never mirrors: the driver's front-left wheel stays top-left in Arabic too.
 */
final class TireView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Integer[] kpa = new Integer[4];
    private final boolean[] warn = new boolean[4];

    TireView(Context c) {
        super(c);
        paint.setFontFeatureSettings("tnum");
    }

    void set(int wheel, Integer value, boolean warning) {
        if ((value == null ? kpa[wheel] == null : value.equals(kpa[wheel])) && warn[wheel] == warning) return;
        kpa[wheel] = value;
        warn[wheel] = warning;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
        float bw = 76, bh = Math.min(h - 8, 176);
        // body and wheels
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3);
        paint.setColor(Palette.TICK);
        c.drawRoundRect(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2, 30, 30, paint);
        c.drawLine(cx - bw / 2 + 10, cy - bh / 2 + 52, cx + bw / 2 - 10, cy - bh / 2 + 52, paint);
        paint.setStyle(Paint.Style.FILL);
        float[] wy = {cy - bh / 2 + 34, cy + bh / 2 - 34};
        for (int i = 0; i < 4; i++) {
            float x = i % 2 == 0 ? cx - bw / 2 - 6 : cx + bw / 2 - 8;
            float y = wy[i / 2];
            paint.setColor(color(i));
            c.drawRoundRect(x, y - 20, x + 14, y + 20, 5, 5, paint);
        }
        // values beside each wheel
        paint.setTypeface(Palette.MEDIUM);
        paint.setTextSize(34);
        for (int i = 0; i < 4; i++) {
            boolean left = i % 2 == 0;
            paint.setColor(kpa[i] == null ? Palette.TEXT_2 : color(i));
            paint.setTextAlign(left ? Paint.Align.RIGHT : Paint.Align.LEFT);
            String t = kpa[i] == null ? "—" : String.format(Locale.US, "%d", kpa[i]);
            c.drawText(t, left ? cx - bw / 2 - 22 : cx + bw / 2 + 22, wy[i / 2] + 12, paint);
        }
    }

    private int color(int i) {
        if (kpa[i] == null) return Palette.TRACK;
        return warn[i] || kpa[i] < Signals.TIRE_LOW_KPA ? Palette.AMBER : Palette.TEXT_1;
    }
}
