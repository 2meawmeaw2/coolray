package com.coolray.rpm;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import java.util.Locale;
import java.util.Objects;

/** Native 432 x 176 Flyme map tile. Canvas geometry is deliberately LTR for the scale. */
final class RpmView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Integer rpm;
    private final Runnable expire = () -> setRpm(null);
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    RpmView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setRpm(null);
    }

    void setRpm(Integer value) {
        removeCallbacks(expire);
        if (value != null) postDelayed(expire, 2000);
        boolean changed = !Objects.equals(rpm, value);
        rpm = value;
        setContentDescription(title() + ": " + (rpm == null ? unavailable() : rpm + " RPM"));
        if (changed) invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(expire);
        super.onDetachedFromWindow();
    }

    @Override protected void onMeasure(int width, int height) {
        setMeasuredDimension(resolveSize(432, width), resolveSize(176, height));
    }

    private String language() { return getResources().getConfiguration().getLocales().get(0).getLanguage(); }
    private String title() {
        switch (language()) { case "ar": return "سرعة المحرك"; case "fr": return "Régime moteur"; default: return "Engine speed"; }
    }
    private String unavailable() {
        switch (language()) { case "ar": return "الإشارة غير متاحة"; case "fr": return "Signal indisponible"; default: return "Signal unavailable"; }
    }
    private void text(Canvas c, String text, float x, float y, float size, int color, boolean bold, Paint.Align align) {
        paint.setColor(color); paint.setTextSize(size); paint.setTypeface(bold ? medium : regular);
        paint.setTextAlign(align); c.drawText(text, x, y, paint);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.save();
        canvas.scale(getWidth() / 432f, getHeight() / 176f);
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int primary = night ? 0xfff2f4f7 : 0xff19232d;
        int secondary = night ? 0xff9aa6b4 : 0xff687582;
        int accent = night ? 0xff48a9ff : 0xff0088ee;
        paint.setColor(night ? 0xff15191f : 0xfff3f5f7);
        canvas.drawRoundRect(0, 0, 432, 176, 4, 4, paint);
        boolean rtl = "ar".equals(language());
        text(canvas, title(), rtl ? 404 : 28, 36, 22, secondary, true, rtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
        paint.setColor(rpm == null ? secondary : accent);
        canvas.drawCircle(rtl ? 32 : 400, 28, 4, paint);
        text(canvas, rpm == null ? "—" : String.format(Locale.US, "%d", rpm), 28, 104, 58, primary, true, Paint.Align.LEFT);
        text(canvas, "RPM", 404, 101, 20, secondary, true, Paint.Align.RIGHT);
        if (rpm == null) {
            text(canvas, unavailable(), rtl ? 404 : 28, 150, 18, secondary, false, rtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
        } else {
            paint.setColor(night ? 0xff303944 : 0xffd9e0e7);
            canvas.drawRoundRect(28, 125, 404, 131, 3, 3, paint);
            paint.setColor(accent);
            if (rpm > 0) canvas.drawRoundRect(28, 125, 28 + 376 * Math.min(rpm, 8000) / 8000f, 131, 3, 3, paint);
            for (int i = 0; i <= 8; i += 2) {
                text(canvas, String.valueOf(i), 28 + 47 * i, 158, 16, secondary, false, Paint.Align.CENTER);
            }
            text(canvas, "×1000", rtl ? 60 : 363, 36, 14, secondary, false, rtl ? Paint.Align.LEFT : Paint.Align.RIGHT);
        }
        canvas.restore();
    }
}
