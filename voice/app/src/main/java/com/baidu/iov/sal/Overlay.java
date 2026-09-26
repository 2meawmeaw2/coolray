package com.baidu.iov.sal;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The pill at the top of the screen while listening. It never takes touches or focus, so the
 * map or camera underneath keeps working. Main thread only.
 */
final class Overlay {
    private static final String TAG = "VoiceOverlay";
    private static final long FLASH_MS = 1600;

    private final Context ctx;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable hide = this::hide;
    private LinearLayout view;
    private TextView label;
    private ObjectAnimator pulse;

    Overlay(Context ctx) {
        this.ctx = ctx;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    void show(String text) {
        main.removeCallbacks(hide);
        if (view == null) create();
        label.setText(text);
        view.setVisibility(View.VISIBLE);
        if (pulse != null) pulse.start();
    }

    void text(String text) {
        if (view != null && view.getVisibility() == View.VISIBLE) label.setText(text);
    }

    /** Shows a message briefly, then hides; empty text just hides. */
    void flash(String text) {
        if (text == null || text.isEmpty()) { hide(); return; }
        show(text);
        if (pulse != null) pulse.cancel();
        main.postDelayed(hide, FLASH_MS);
    }

    void hide() {
        main.removeCallbacks(hide);
        if (pulse != null) pulse.cancel();
        if (view != null) view.setVisibility(View.GONE);
    }

    private void create() {
        int pad = dp(18);
        view = new LinearLayout(ctx);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(pad, dp(12), pad + dp(8), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(225, 20, 24, 31));
        bg.setCornerRadius(dp(40));
        view.setBackground(bg);

        ImageView mic = new ImageView(ctx);
        mic.setImageResource(R.drawable.ic_mic);
        mic.setColorFilter(Color.rgb(90, 170, 255));
        view.addView(mic, new LinearLayout.LayoutParams(dp(44), dp(44)));
        pulse = ObjectAnimator.ofFloat(mic, View.ALPHA, 1f, 0.35f);
        pulse.setDuration(650);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);

        label = new TextView(ctx);
        label.setTextColor(Color.WHITE);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        label.setMaxLines(2);
        label.setMaxWidth(dp(1100));
        label.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(14));
        view.addView(label, lp);

        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        p.y = dp(70);
        try {
            wm.addView(view, p);
        } catch (Exception e) {
            Log.e(TAG, "overlay", e);
        }
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics());
    }
}
