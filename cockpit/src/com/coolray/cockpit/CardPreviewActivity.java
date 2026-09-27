package com.coolray.cockpit;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Developer preview of the launcher cards, built from the very RemoteViews the
 * launcher gets, each at its size on the car (432 x 144 px for the row, 432 x 240
 * for the top widget, at density 160), day and night side by side. On the car
 * it shows live values:
 *
 *   adb shell am start -n com.coolray.cockpit/.CardPreviewActivity
 *
 * A laptop emulator has no car, so these show fixed sample values, labelled as
 * samples (--ez warnings true: every warning state at once):
 *
 *   adb shell am start -n com.coolray.cockpit/.CardPreviewActivity --ez sample true
 *
 * --ez save true also writes each card as a PNG under the app's external files
 * dir, cards/{day,night}/card_NAME_preview.png: the launcher edit-panel
 * previews in res/drawable-nodpi and res/drawable-night-nodpi (README.md).
 */
public final class CardPreviewActivity extends Activity {
    private static final String TAG = "CockpitCards";

    private Context day, night;
    private final View[][] views = new View[Cards.ALL.length][2];
    private VehicleSource source;
    private boolean sample;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        sample = getIntent().getBooleanExtra("sample", false);
        boolean warnings = getIntent().getBooleanExtra("warnings", false);
        day = themed(false);
        night = themed(true);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(24, 16, 24, 24);
        TextView head = new TextView(this);
        head.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22);
        head.setTextColor(0xffffffff);
        head.setText(sample ? R.string.preview_sample
                : Demo.enabled(this) ? R.string.preview_demo : R.string.preview_live);
        list.addView(head);

        VehicleSource.Snapshot first = sample ? sample(warnings) : VehicleSource.Snapshot.EMPTY;
        for (int i = 0; i < Cards.ALL.length; i++) {
            Cards.Card card = Cards.ALL[i];
            LinearLayout row = new LinearLayout(this);
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
            rl.topMargin = 16;
            list.addView(row, rl);
            for (int t = 0; t < 2; t++) {
                Context c = t == 0 ? day : night;
                FrameLayout frame = new FrameLayout(c);
                if (card != Cards.TOP) frame.setBackground(cardBackground(c));   // the top widget paints its own
                frame.setClipToOutline(true);
                View v = Cards.render(c, card, first).views.apply(c, frame);
                frame.addView(v, new FrameLayout.LayoutParams(card.width, card.height));
                LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(card.width, card.height);
                fl.setMarginEnd(24);
                row.addView(frame, fl);
                views[i][t] = v;
            }
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xff5b636d);   // neutral: day and night cards both stand out
        scroll.addView(list);
        setContentView(scroll);

        if (getIntent().getBooleanExtra("save", false)) save(first);
    }

    @Override protected void onResume() {
        super.onResume();
        if (!sample && source == null) source = new VehicleSource(this, this::show);
    }

    @Override protected void onPause() {
        if (source != null) { source.close(); source = null; }
        super.onPause();
    }

    private void show(VehicleSource.Snapshot s) {
        for (int i = 0; i < Cards.ALL.length; i++) {
            Cards.render(day, Cards.ALL[i], s).views.reapply(day, views[i][0]);
            Cards.render(night, Cards.ALL[i], s).views.reapply(night, views[i][1]);
        }
    }

    /** The car's density and the chosen day/night, whatever the device running this. */
    private Context themed(boolean isNight) {
        Configuration conf = new Configuration(getResources().getConfiguration());
        conf.densityDpi = 160;
        conf.uiMode = (conf.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (isNight ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return createConfigurationContext(conf);
    }

    /** The launcher's own card: #F2FFFFFF / #FA15191F, 4 px corners (LAUNCHER-WIDGETS.md §6). */
    private static GradientDrawable cardBackground(Context c) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(c.getColor(R.color.card_bg));
        bg.setCornerRadius(4);
        return bg;
    }

    private void save(VehicleSource.Snapshot s) {
        File root = new File(getExternalFilesDir(null), "cards");
        for (Cards.Card card : Cards.ALL) {
            for (int t = 0; t < 2; t++) {
                Context c = t == 0 ? day : night;
                FrameLayout parent = new FrameLayout(c);
                View v = Cards.render(c, card, s).views.apply(c, parent);
                v.measure(View.MeasureSpec.makeMeasureSpec(card.width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(card.height, View.MeasureSpec.EXACTLY));
                v.layout(0, 0, card.width, card.height);
                Bitmap b = Bitmap.createBitmap(card.width, card.height, Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(b);
                if (card != Cards.TOP) {   // the top widget paints its own panel
                    Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
                    bg.setColor(c.getColor(R.color.card_bg));
                    cv.drawRoundRect(0, 0, card.width, card.height, 4, 4, bg);
                }
                v.draw(cv);
                File dir = new File(root, t == 0 ? "day" : "night");
                File out = new File(dir, "card_" + card.name + "_preview.png");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                try (FileOutputStream os = new FileOutputStream(out)) {
                    b.compress(Bitmap.CompressFormat.PNG, 100, os);
                    Log.i(TAG, "saved " + out);
                } catch (IOException e) {
                    Log.w(TAG, "could not save " + out + ": " + e);
                }
            }
        }
    }

    // ---------------------------------------------------------------- samples

    /**
     * Raw values of the kind the car returned on 2026-09-26 (README.md), decoded
     * by the same Signals code. Only ever shown here, marked as samples.
     */
    static VehicleSource.Snapshot sample(boolean warnings) {
        Map<Long, Number> m = new HashMap<>();
        put(m, Signals.SPEED, 0, warnings ? 128.6f : 72.4f);
        put(m, Signals.RPM, 0, warnings ? 26400 : 7400);        // quarter rpm: 6600 / 1850
        put(m, Signals.RPM_VALID, 0, 0);
        put(m, Signals.GEAR, 0, warnings ? 0x100 : 0x008);                // 5th / D
        put(m, Signals.MODE, 0, warnings ? 0x22010103 : 0x22010102);      // Sport / Comfort
        put(m, Signals.FUEL, 0, warnings ? 5 : 22);
        put(m, Signals.RANGE, 0, warnings ? 38f : 173f);
        put(m, Signals.COOLANT, 0, warnings ? 222 : 184);      // 118.5 / 90 °C
        put(m, Signals.BATTERY, 0, 139);
        put(m, Signals.OUTSIDE, 0, 125);                         // 22.5 °C
        put(m, Signals.CABIN, 0, 124);                           // 22.0 °C
        put(m, Signals.ODO, 0, 3230.3f);
        put(m, Signals.SERVICE_KM, 0, 6774);
        put(m, Signals.SERVICE_DAYS, 0, 180);
        float[] kpa = {274.6f, 273.2f, warnings ? 190.4f : 271.8f, 274.6f};
        for (int w = 0; w < 4; w++) {
            put(m, Signals.TIRE[w], 0, kpa[w]);
            put(m, Signals.TIRE_WARN[w], 0, warnings && w == 2 ? 1 : 0);
        }
        put(m, Signals.TRIP_KM, Signals.TRIP_A, 123.4f);
        put(m, Signals.TRIP_TIME, Signals.TRIP_A, 135);
        put(m, Signals.TRIP_SPEED, Signals.TRIP_A, 55);
        put(m, Signals.TRIP_FUEL, Signals.TRIP_A, 6.8f);
        put(m, Signals.TRIP_KM, Signals.TRIP_B, 3210.5f);
        put(m, Signals.TRIP_TIME, Signals.TRIP_B, 8475);
        put(m, Signals.TRIP_SPEED, Signals.TRIP_B, 23);
        put(m, Signals.TRIP_FUEL, Signals.TRIP_B, 7.4f);
        put(m, Signals.PARK_BRAKE, 0, warnings ? 1 : 0);
        put(m, Signals.BELT_DRIVER, 0, 2);
        put(m, Signals.BELT_PASSENGER, 0, warnings ? 1 : 2);
        for (int a : Signals.DOORS) put(m, Signals.DOOR, a, warnings && a == Signals.DOORS[3] ? 1 : 2);
        put(m, Signals.TRUNK, 0, 2);
        return new VehicleSource.Snapshot(true, m, new HashMap<>(), new HashMap<>());
    }

    private static void put(Map<Long, Number> m, int prop, int area, Number n) {
        m.put(VehicleSource.key(prop, area), n);
    }
}
