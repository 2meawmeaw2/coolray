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
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Status, a typed-command box so each car command can be tried without speaking (typed
 * commands run for real, exactly like spoken ones), and the list of what can be said in the
 * car's language (voice/nlu/examples.json; tests check every phrase on it parses as listed).
 */
public final class MainActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView status;
    private TextView result;
    private EditText input;
    private ScrollView scroll;
    private LinearLayout commands;
    private String commandsLang;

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

        input = new EditText(this);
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

        CheckBox wake = new CheckBox(this);
        wake.setText(R.string.wake_word);
        wake.setTextColor(Color.WHITE);
        VoiceAssistantService svc = VoiceAssistantService.instance;
        wake.setChecked(svc == null || svc.wakeEnabled());
        wake.setOnCheckedChangeListener((v, on) -> {
            VoiceAssistantService s = VoiceAssistantService.instance;
            if (s != null) s.setWakeEnabled(on);
        });
        root.addView(wake);

        result = text(20);
        result.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        root.addView(result);

        TextView title = text(26);
        title.setText(R.string.cmd_title);
        title.setPadding(0, dp(40), 0, 0);
        root.addView(title);
        TextView hint = text(16);
        hint.setText(R.string.cmd_hint);
        hint.setTextColor(Color.LTGRAY);
        root.addView(hint);
        commands = new LinearLayout(this);
        commands.setOrientation(LinearLayout.VERTICAL);
        root.addView(commands);

        scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(18, 20, 26));
        scroll.addView(root);
        setContentView(scroll);
    }

    /** The phrases for the car's language, one heading per group; a tap puts one in the box. */
    private void showCommands(String lang) {
        if (lang.equals(commandsLang)) return;
        commandsLang = lang;
        commands.removeAllViews();
        try {
            JSONObject ex = new JSONObject(asset("examples.json"));
            JSONArray groups = ex.getJSONArray("groups");
            JSONObject mine = ex.getJSONObject(lang);
            for (int g = 0; g < groups.length(); g++) {
                JSONArray list = mine.optJSONArray(groups.getString(g));
                if (list == null) continue;
                TextView head = text(20);
                head.setText(heading(groups.getString(g)));
                head.setTextColor(Color.rgb(120, 180, 255));
                head.setPadding(0, dp(28), 0, dp(4));
                commands.addView(head);
                for (int i = 0; i < list.length(); i++) {
                    String phrase = list.getJSONArray(i).getString(0);
                    TextView t = text(22);
                    t.setText(phrase);
                    t.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
                    t.setPadding(dp(16), dp(10), dp(16), dp(10));
                    t.setOnClickListener(v -> {
                        input.setText(phrase);
                        input.setSelection(phrase.length());
                        scroll.smoothScrollTo(0, 0);
                    });
                    commands.addView(t);
                }
            }
        } catch (Exception e) {
            TextView t = text(18);
            t.setText(String.valueOf(e));
            commands.addView(t);
        }
    }

    private static int heading(String group) {
        switch (group) {
            case "climate": return R.string.cmd_climate;
            case "seats": return R.string.cmd_seats;
            case "windows": return R.string.cmd_windows;
            case "body": return R.string.cmd_body;
            case "lights": return R.string.cmd_lights;
            case "apps": return R.string.cmd_apps;
            case "media": return R.string.cmd_media;
            default: return R.string.cmd_combined;
        }
    }

    private String asset(String path) throws Exception {
        try (InputStream in = getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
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
        showCommands(s == null ? Lang.current() : s.language());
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
