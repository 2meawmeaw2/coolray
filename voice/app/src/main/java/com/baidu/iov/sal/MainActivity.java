package com.baidu.iov.sal;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Status and a typed-command box, so each car command can be tried without speaking.
 * Typed commands run for real, exactly like spoken ones.
 */
public final class MainActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView status;
    private TextView result;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        startForegroundService(new Intent(this, VoiceAssistantService.class));
        int pad = dp(32);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.rgb(18, 20, 26));

        status = text(22);
        root.addView(status);

        EditText input = new EditText(this);
        input.setHint(R.string.test_hint);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.GRAY);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        input.setSingleLine(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(28);
        root.addView(input, lp);

        LinearLayout row = new LinearLayout(this);
        Button run = new Button(this);
        run.setText(R.string.test_run);
        run.setOnClickListener(v -> {
            VoiceAssistantService s = VoiceAssistantService.instance;
            String t = input.getText().toString().trim();
            if (s != null && !t.isEmpty()) {
                result.setText("…");
                new Thread(() -> {
                    String r = s.runTyped(t);
                    main.post(() -> result.setText(r));
                }).start();
            }
        });
        Button listen = new Button(this);
        listen.setText(R.string.test_listen);
        listen.setOnClickListener(v -> {
            VoiceAssistantService s = VoiceAssistantService.instance;
            if (s != null) s.toggle();
        });
        row.addView(run);
        row.addView(listen);
        root.addView(row);

        CheckBox save = new CheckBox(this);
        save.setText(R.string.save_audio);
        save.setTextColor(Color.WHITE);
        save.setChecked(Recordings.enabled(this));
        save.setOnCheckedChangeListener((v, on) -> Recordings.set(this, on));
        root.addView(save);

        result = text(20);
        result.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        root.addView(result);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacksAndMessages(null);
    }

    private void refresh() {
        VoiceAssistantService s = VoiceAssistantService.instance;
        if (s == null) {
            status.setText(R.string.status_loading);
        } else {
            status.setText(getString(R.string.status_lang, Lang.displayName(s.language())) + "\n" + s.status()
                    + "\ncar: " + (s.carReady() ? "connected" : "not connected"));
        }
        main.postDelayed(this::refresh, 1000);
    }

    private TextView text(int sp) {
        TextView t = new TextView(this);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setPadding(0, dp(12), 0, 0);
        return t;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
