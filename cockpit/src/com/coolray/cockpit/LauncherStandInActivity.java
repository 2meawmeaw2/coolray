package com.coolray.cockpit;

import android.app.Activity;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Random;

/**
 * Laptop only: a stand-in for the Flyme home screen, to see the real widgets on an
 * emulator before the car. Like the launcher it is an AppWidgetHost and binds our
 * providers, and it places them where the launcher does (activity_launcher.xml of
 * GeelyAutoLauncher 1.0.20250226G, docs/LAUNCHER-WIDGETS.md):
 *
 * - top right, the weather tile's slot (end 52, top 72 px, sized to its content):
 *   the top widget;
 * - bottom, the card row: 432 x 144 px cards on the launcher's card colour,
 *   padding 0, first card at x 56, scrolling sideways, above the 144 px dock;
 * - top left, the stock map tile (a placeholder), and a drawn map behind it all.
 *
 * It re-binds everything at each start and day/night switch, as Flyme does. Values
 * come from the simulated drive (Demo). Binding needs a one-time grant:
 *
 *   adb shell appwidget grantbind --package com.coolray.cockpit --user 0
 *   adb shell am start -n com.coolray.cockpit/.LauncherStandInActivity
 *
 * It closes at once on the car, which has the real launcher.
 */
public final class LauncherStandInActivity extends Activity {
    private static final int HOST_ID = 0x0c0c;
    private static final int TOP = 72, EDGE_START = 56, EDGE_END = 52, ROW_Y = 792, DOCK = 144;
    private AppWidgetHost host;
    private int missing;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Demo.onCar()) { finish(); return; }
        // Draw under the status bar, as the launcher does: positions are screen pixels.
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        host = new AppWidgetHost(this, HOST_ID);
        host.deleteHost();   // fresh ids at every start, as the launcher does

        FrameLayout root = new FrameLayout(this);
        root.addView(new MapBackdrop(this), new FrameLayout.LayoutParams(-1, -1));

        // top left: the stock map tile, 432 x 176 (not ours; a placeholder)
        TextView map = text(22, R.color.card_text_secondary);
        map.setText(R.string.standin_map);
        map.setGravity(Gravity.CENTER);
        map.setBackground(panel());
        FrameLayout.LayoutParams ml = new FrameLayout.LayoutParams(432, 176, Gravity.TOP | Gravity.START);
        ml.leftMargin = EDGE_START;
        ml.topMargin = TOP;
        root.addView(map, ml);

        // top right: the weather tile's slot, sized to its content. Like the launcher it binds
        // the weather app's provider: the weather-slot build when installed, else our own TopWidget.
        ComponentName slot = new ComponentName(Cards.SLOT_PACKAGE, Cards.SLOT_PROVIDER);
        boolean slotInstalled = false;
        for (AppWidgetProviderInfo p : AppWidgetManager.getInstance(this).getInstalledProviders())
            if (slot.equals(p.provider)) slotInstalled = true;
        View top = bind(slotInstalled ? slot : new ComponentName(this, Cards.TOP.provider));
        if (top != null) {
            FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            tl.rightMargin = EDGE_END;
            tl.topMargin = TOP;
            root.addView(top, tl);
        }

        // bottom: the card row
        LinearLayout row = new LinearLayout(this);
        row.setPadding(EDGE_START, 0, 30, 0);
        for (Cards.Card card : Cards.ROW) {
            View v = bind(new ComponentName(this, card.provider));
            if (v == null) continue;
            FrameLayout frame = new FrameLayout(this);
            frame.setBackground(panel());
            frame.setClipToOutline(true);
            frame.addView(v, new FrameLayout.LayoutParams(432, 144, Gravity.CENTER));
            LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(432, 144);
            if (row.getChildCount() > 0) fl.leftMargin = 24;
            row.addView(frame, fl);
        }
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(row);
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-1, 144, Gravity.TOP);
        sl.topMargin = ROW_Y;
        root.addView(scroll, sl);

        // the dock, as a plain bar
        View dock = new View(this);
        dock.setBackgroundColor(isNight() ? 0xe60b0e12 : 0xe6f4f6f8);
        root.addView(dock, new FrameLayout.LayoutParams(-1, DOCK, Gravity.BOTTOM));

        TextView head = text(20, R.color.card_text_secondary);
        head.setText(Demo.enabled(this) ? R.string.standin_demo : R.string.standin_title);
        if (missing > 0) {
            head.setText(getString(R.string.standin_grant, missing));
            head.setTextColor(0xffffb020);
        }
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hl.bottomMargin = (DOCK - 28) / 2;
        root.addView(head, hl);
        setContentView(root);
    }

    /** Binds a provider to a fresh id and returns its host view, padding 0 as the launcher's. */
    private View bind(ComponentName provider) {
        AppWidgetManager awm = AppWidgetManager.getInstance(this);
        int id = host.allocateAppWidgetId();
        if (!awm.bindAppWidgetIdIfAllowed(id, provider)) {
            host.deleteAppWidgetId(id);
            missing++;
            return null;
        }
        AppWidgetProviderInfo info = awm.getAppWidgetInfo(id);
        AppWidgetHostView view = host.createView(this, id, info);
        view.setPadding(0, 0, 0, 0);
        return view;
    }

    private TextView text(int px, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        t.setTextColor(getColor(color));
        return t;
    }

    /** The launcher's card: #F2FFFFFF / #FA15191F, 4 px corners. */
    private GradientDrawable panel() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.card_bg));
        bg.setCornerRadius(4);
        return bg;
    }

    private boolean isNight() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    @Override protected void onStart() {
        super.onStart();
        if (host != null) host.startListening();
    }

    @Override protected void onStop() {
        if (host != null) host.stopListening();
        super.onStop();
    }

    @Override protected void onDestroy() {
        // Leaving for good: drop the bindings, so CardService stops when nothing else shows a card.
        if (host != null && isFinishing()) host.deleteHost();
        super.onDestroy();
    }

    /**
     * A drawn street map in the navigation map's day or night colours, only so the
     * widgets can be judged over something map-like. Fixed seed: the same map every time.
     */
    private static final class MapBackdrop extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean night;

        MapBackdrop(Context c) {
            super(c);
            night = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            c.drawColor(night ? 0xff1b2129 : 0xffe8ebe4);
            Random r = new Random(7);
            paint.setColor(night ? 0xff252d37 : 0xffd9ddd3);   // blocks' outlines, minor streets
            paint.setStrokeWidth(6);
            for (int i = 0; i < 26; i++) {
                float x = r.nextInt(w), y = r.nextInt(h);
                c.drawLine(x, y, x + (r.nextBoolean() ? 1 : -1) * (200 + r.nextInt(500)), y + r.nextInt(160) - 80, paint);
            }
            paint.setColor(night ? 0xff34404e : 0xffffffff);   // main roads
            paint.setStrokeWidth(18);
            c.drawLine(0, h * 0.58f, w, h * 0.42f, paint);
            c.drawLine(w * 0.35f, 0, w * 0.52f, h, paint);
            c.drawLine(w * 0.72f, 0, w * 0.64f, h, paint);
            paint.setColor(night ? 0xff2d5a86 : 0xff9cc9f5);   // a river
            paint.setStrokeWidth(40);
            Path river = new Path();
            river.moveTo(0, h * 0.2f);
            river.cubicTo(w * 0.3f, h * 0.05f, w * 0.5f, h * 0.45f, w, h * 0.3f);
            c.drawPath(river, paint);
            paint.setColor(0xff1e88e5);                        // the route, and the car on it
            paint.setStrokeWidth(12);
            Path route = new Path();
            route.moveTo(w * 0.52f, h);
            route.lineTo(w * 0.47f, h * 0.5f);
            route.lineTo(w * 0.62f, h * 0.44f);
            c.drawPath(route, paint);
            paint.setStyle(Paint.Style.FILL);
            c.drawCircle(w * 0.495f, h * 0.72f, 16, paint);
            paint.setColor(0xffffffff);
            c.drawCircle(w * 0.495f, h * 0.72f, 7, paint);
            paint.setStyle(Paint.Style.STROKE);
        }
    }
}
