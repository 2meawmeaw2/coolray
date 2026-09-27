package com.coolray.cockpit;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.util.Locale;

/**
 * Full-screen instrument panel for the 1920 x 896 area between the status bar
 * and the dock: RPM dial, gear + drive mode + fuel + coolant, speed dial, and a
 * row of tiles (trips, vehicle, tyres, status). Read only.
 *
 * Polls only while visible. `adb shell dumpsys activity activity
 * com.coolray.cockpit` prints every raw value next to what the screen shows,
 * which is how the "guess" decoders in Signals get checked against the cluster.
 */
public class CockpitActivity extends Activity {
    private VehicleSource source;
    private VehicleSource.Snapshot last = VehicleSource.Snapshot.EMPTY;

    private GaugeView rpm, speed;
    private TextView gearStrip, gear, mode, range, outside, banner;
    private BarView fuel, coolant;
    private TireView tires;
    private TextView[] tripA, tripB;
    private TextView odo, service, battery, cabin, brake, beltDriver, beltPassenger, doors;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(build());
        render(last);
    }

    @Override protected void onResume() {
        super.onResume();
        if (source == null) source = new VehicleSource(this, this::render);
    }

    @Override protected void onPause() {
        if (source != null) { source.close(); source = null; }
        super.onPause();
    }

    // ---------------------------------------------------------------- layout

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.BG);
        root.setPadding(24, 8, 24, 20);

        // Dials never mirror; the centre column's text does.
        LinearLayout top = new LinearLayout(this);
        top.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.addView(top, new LinearLayout.LayoutParams(-1, 0, 1));

        rpm = new GaugeView(this, 8000, 1000, 4, 1000, Signals.RPM_RED);
        rpm.setText(getString(R.string.rpm_caption), getString(R.string.unit_rpm));
        top.addView(rpm, new LinearLayout.LayoutParams(0, -1, 1));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setGravity(Gravity.CENTER_HORIZONTAL);
        mid.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        mid.setPadding(0, 4, 0, 0);
        top.addView(mid, new LinearLayout.LayoutParams(560, -1));

        gearStrip = text(34, Palette.TEXT_2, Palette.MEDIUM);
        gearStrip.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        gearStrip.setTextDirection(View.TEXT_DIRECTION_LTR);
        mid.addView(gearStrip, wrap());
        gear = text(124, Palette.TEXT_1, Palette.LIGHT);
        gear.setIncludeFontPadding(false);
        mid.addView(gear, wrap());
        mode = text(34, Palette.ACCENT, Palette.MEDIUM);
        mid.addView(mode, wrap());

        fuel = new BarView(this, 0, Signals.FUEL_TANK_L, Signals.FUEL_LOW, Float.NaN, "E", "F");
        fuel.setTitle(getString(R.string.fuel));
        LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(500, 92);
        bar.topMargin = 16;
        mid.addView(fuel, bar);
        coolant = new BarView(this, 40, 130, Float.NaN, Signals.COOLANT_HOT_C, "C", "H");
        coolant.setTitle(getString(R.string.coolant));
        LinearLayout.LayoutParams bar2 = new LinearLayout.LayoutParams(500, 92);
        bar2.topMargin = 6;
        mid.addView(coolant, bar2);

        LinearLayout pair = new LinearLayout(this);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(500, -2);
        pl.topMargin = 12;
        mid.addView(pair, pl);
        range = stat(pair, R.string.range);
        outside = stat(pair, R.string.outside);

        banner = text(24, Palette.AMBER, Palette.MEDIUM);
        banner.setText(R.string.no_car);
        LinearLayout.LayoutParams bl = wrap();
        bl.topMargin = 8;
        mid.addView(banner, bl);

        speed = new GaugeView(this, 200, 20, 4, 1, 0);
        speed.setText(getString(R.string.speed_caption), getString(R.string.unit_kmh));
        top.addView(speed, new LinearLayout.LayoutParams(0, -1, 1));

        // Tiles follow the reading direction.
        LinearLayout tiles = new LinearLayout(this);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, 250);
        tl.topMargin = 12;
        root.addView(tiles, tl);

        tripA = trip(tile(tiles, R.string.trip_a));
        tripB = trip(tile(tiles, R.string.trip_b));

        LinearLayout veh = tile(tiles, R.string.vehicle);
        odo = row(veh, R.string.odometer);
        service = row(veh, R.string.service);
        battery = row(veh, R.string.battery);
        cabin = row(veh, R.string.cabin);

        LinearLayout tyre = tile(tiles, R.string.tires);
        tires = new TireView(this);
        tyre.addView(tires, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout st = tile(tiles, R.string.status);
        brake = row(st, R.string.park_brake);
        beltDriver = row(st, R.string.belt_driver);
        beltPassenger = row(st, R.string.belt_passenger);
        doors = row(st, R.string.doors);
        return root;
    }

    private TextView text(float px, int color, android.graphics.Typeface face) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        t.setTextColor(color);
        t.setTypeface(face);
        t.setSingleLine(true);
        t.setFontFeatureSettings("tnum");
        return t;
    }

    private static LinearLayout.LayoutParams wrap() { return new LinearLayout.LayoutParams(-2, -2); }

    private TextView stat(LinearLayout parent, int caption) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        parent.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        TextView c = text(22, Palette.TEXT_2, Palette.MEDIUM);
        c.setText(caption);
        cell.addView(c, wrap());
        TextView v = text(36, Palette.TEXT_1, Palette.REGULAR);
        cell.addView(v, wrap());
        return v;
    }

    private LinearLayout tile(LinearLayout parent, int title) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Palette.TILE);
        bg.setCornerRadius(12);
        t.setBackground(bg);
        t.setPadding(22, 16, 22, 14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
        lp.setMarginStart(parent.getChildCount() == 0 ? 0 : 14);
        parent.addView(t, lp);
        TextView h = text(22, Palette.TEXT_2, Palette.MEDIUM);
        h.setText(title);
        LinearLayout.LayoutParams hl = wrap();
        hl.bottomMargin = 6;
        t.addView(h, hl);
        return t;
    }

    private TextView row(LinearLayout tile, int label) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        tile.addView(r, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView l = text(22, Palette.TEXT_2, Palette.REGULAR);
        l.setText(label);
        l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        r.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = text(27, Palette.TEXT_1, Palette.MEDIUM);
        v.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
        r.addView(v, wrap());
        return v;
    }

    private TextView[] trip(LinearLayout tile) {
        return new TextView[] {
                row(tile, R.string.trip_distance), row(tile, R.string.trip_time),
                row(tile, R.string.trip_speed), row(tile, R.string.trip_fuel)};
    }

    // ---------------------------------------------------------------- values

    private void render(VehicleSource.Snapshot s) {
        last = s;
        banner.setVisibility(s.connected && !s.simulated ? View.GONE : View.VISIBLE);
        put(banner, getString(s.simulated ? R.string.demo : R.string.no_car));

        Integer r = Signals.rpm(s);
        rpm.setValue(r == null ? null : r.floatValue());
        speed.setValue(Signals.speed(s));

        Integer g = Signals.gear(s);
        String gt = Signals.gearText(g);
        // The strip's letters never change, only its highlight: key it on the gear.
        if (!gt.contentEquals(gear.getText())) gearStrip.setText(strip(gt));
        put(gear, gt);
        put(mode, modeText(Signals.mode(s)));

        Integer f = Signals.fuel(s);
        fuel.setValue(f == null ? null : f.floatValue(), f == null ? "—" : f + " " + getString(R.string.unit_l));
        Float ct = Signals.coolant(s);
        coolant.setValue(ct, ct == null ? "—" : String.format(Locale.US, "%.0f °C", ct));

        put(range, unit(Signals.range(s), R.string.unit_km));
        put(outside, degrees(Signals.outside(s)));

        fillTrip(tripA, s, Signals.TRIP_A);
        fillTrip(tripB, s, Signals.TRIP_B);

        Float o = Signals.odometer(s);
        put(odo, o == null ? "—" : String.format(Locale.US, "%.0f %s", o, getString(R.string.unit_km)));
        Integer sk = Signals.serviceKm(s), sd = Signals.serviceDays(s);
        put(service, sk == null && sd == null ? "—"
                : getString(R.string.service_fmt, sk == null ? "—" : String.valueOf(sk), sd == null ? "—" : String.valueOf(sd)));
        Float v = Signals.battery(s);
        put(battery, v == null ? "—" : String.format(Locale.US, "%.1f %s", v, getString(R.string.unit_v)));
        put(cabin, degrees(Signals.cabin(s)));

        for (int w = 0; w < 4; w++) tires.set(w, Signals.tire(s, w), Signals.tireWarn(s, w));

        state(brake, Signals.parkBrake(s), R.string.applied, R.string.released, true);
        state(beltDriver, Signals.beltDriver(s), R.string.fastened, R.string.unfastened, false);
        state(beltPassenger, Signals.beltPassenger(s), R.string.fastened, R.string.unfastened, false);
        Integer open = Signals.doorsOpen(s);
        put(doors, open == null ? "—" : open == 0 ? getString(R.string.closed) : getString(R.string.open_fmt, open));
        doors.setTextColor(open != null && open > 0 ? Palette.AMBER : Palette.TEXT_1);
    }

    private void fillTrip(TextView[] t, Signals.Values s, int trip) {
        Float km = Signals.tripKm(s, trip);
        put(t[0], km == null ? "—" : String.format(Locale.US, "%.1f %s", km, getString(R.string.unit_km)));
        Integer min = Signals.tripMinutes(s, trip);
        put(t[1], min == null ? "—" : String.format(Locale.US, "%d:%02d", min / 60, min % 60));
        put(t[2], unit(Signals.tripSpeed(s, trip), R.string.unit_kmh));
        Float l = Signals.tripFuel(s, trip);
        put(t[3], l == null ? "—" : String.format(Locale.US, "%.1f %s", l, getString(R.string.unit_l100)));
    }

    /** onIsWarning: which of the two states is drawn amber. */
    private void state(TextView t, Boolean on, int yes, int no, boolean onIsWarning) {
        put(t, on == null ? "—" : getString(on ? yes : no));
        boolean warn = on != null && on == onIsWarning;
        t.setTextColor(warn ? Palette.AMBER : Palette.TEXT_1);
    }

    /** Snapshots arrive every 200 ms; an unchanged setText would still relayout the screen. */
    private static void put(TextView t, CharSequence text) {
        if (!android.text.TextUtils.equals(t.getText(), text)) t.setText(text);
    }

    private String unit(Integer v, int unit) {
        return v == null ? "—" : v + " " + getString(unit);
    }

    private static String degrees(Float c) {
        return c == null ? "—" : String.format(Locale.US, "%.1f °C", c);
    }

    /** "P R N D" with the selected one lit; an engaged gear number lights D. */
    private static CharSequence strip(String g) {
        String lit = g.matches("[1-7]") ? "D" : g;
        SpannableStringBuilder b = new SpannableStringBuilder();
        for (String p : new String[] {"P", "R", "N", "D"}) {
            if (b.length() > 0) b.append("   ");
            int start = b.length();
            b.append(p);
            if (p.equals(lit)) {
                b.setSpan(new ForegroundColorSpan(Palette.ACCENT), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new RelativeSizeSpan(1.25f), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return b;
    }

    private String modeText(Integer m) {
        if (m == null) return "—";
        switch (m) {
            case 0x22010101: return getString(R.string.mode_eco);
            case 0x22010102: return getString(R.string.mode_comfort);
            case 0x22010103: return getString(R.string.mode_sport);
            case 0x22010141: return getString(R.string.mode_adaptive);
            default:         return "—";
        }
    }

    // ---------------------------------------------------------------- dump

    @Override public void dump(String prefix, FileDescriptor fd, PrintWriter pw, String[] args) {
        super.dump(prefix, fd, pw, args);
        VehicleSource.Snapshot s = last;
        pw.println(prefix + "Cockpit connected=" + s.connected);
        for (Signals.Probe p : Signals.PROBES) {
            long k = VehicleSource.key(p.prop, p.area);
            Number n = s.values.get(k);
            String err = s.errors.get(k);
            pw.println(String.format(Locale.US, "%s  0x%08x/%-3d %-10s %s", prefix, p.prop, p.area,
                    n == null ? "null" : n.getClass().getSimpleName() + ":" + n,
                    err == null ? String.valueOf(s.notes.get(k)) : "ERR " + err));
        }
        pw.println(prefix + "decoded: speed=" + Signals.speed(s) + " rpm=" + Signals.rpm(s)
                + " gear=" + Signals.gearText(Signals.gear(s)) + " coolant=" + Signals.coolant(s)
                + " fuel=" + Signals.fuel(s) + " range=" + Signals.range(s) + " odo=" + Signals.odometer(s)
                + " out=" + Signals.outside(s) + " cabin=" + Signals.cabin(s) + " batt=" + Signals.battery(s));
        pw.println(prefix + "tires kPa: " + Signals.tire(s, 0) + " " + Signals.tire(s, 1) + " "
                + Signals.tire(s, 2) + " " + Signals.tire(s, 3));
        pw.println(prefix + "tripA: km=" + Signals.tripKm(s, 1) + " min=" + Signals.tripMinutes(s, 1)
                + " kmh=" + Signals.tripSpeed(s, 1) + " l100=" + Signals.tripFuel(s, 1));
        pw.println(prefix + "tripB: km=" + Signals.tripKm(s, 2) + " min=" + Signals.tripMinutes(s, 2)
                + " kmh=" + Signals.tripSpeed(s, 2) + " l100=" + Signals.tripFuel(s, 2));
    }
}
