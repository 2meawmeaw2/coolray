package com.coolray.cockpit;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.View;
import android.widget.RemoteViews;

import java.util.Locale;

/**
 * The launcher cards: the instrument panel cut into card-sized pieces. The stock
 * Flyme card row draws every card at 432 x 144 px and has no wider card
 * (docs/LAUNCHER-WIDGETS.md section 4), so the driver picks which pieces go on
 * the row. Gear and drive mode are not here: drive-card/ already is that card.
 * TOP is the exception: one larger widget with the lot, for the launcher's
 * top-right slot (README.md, "Top widget").
 *
 * Cards are RemoteViews, which cannot host GaugeView/BarView/TireView; the
 * numbers come from the same Signals decoders as the panel, and a value that
 * cannot be read shows a dash, never a stale or made-up number.
 */
final class Cards {
    private Cards() {}

    static final String DASH = "—";

    interface Filler { void fill(Out o, Signals.Values v); }

    static final class Card {
        final String name;
        final Class<? extends CardWidget> provider;
        final int layout;
        /** Pushed to the launcher at most this often, and only when it changed. */
        final long minIntervalMs;
        final Filler filler;
        /** Drawn size in px: the card row's 432 x 144, or the top widget's own. */
        final int width, height;

        Card(String name, Class<? extends CardWidget> provider, int layout, long minIntervalMs, Filler filler) {
            this(name, provider, layout, minIntervalMs, filler, 432, 144);
        }

        Card(String name, Class<? extends CardWidget> provider, int layout, long minIntervalMs, Filler filler,
             int width, int height) {
            this.name = name; this.provider = provider; this.layout = layout;
            this.minIntervalMs = minIntervalMs; this.filler = filler;
            this.width = width; this.height = height;
        }
    }

    // Speed and rpm move the most: 2.5 pushes a second. The rest change slowly.
    static final Card SPEED = new Card("speed", SpeedCard.class, R.layout.card_speed, 400, Cards::speed);
    static final Card FUEL = new Card("fuel", FuelCard.class, R.layout.card_fuel, 1000, Cards::fuel);
    static final Card ENGINE = new Card("engine", EngineCard.class, R.layout.card_engine, 1000, Cards::engine);
    static final Card TRIP_A = new Card("trip_a", TripACard.class, R.layout.card_trip_a, 1000,
            (o, v) -> trip(o, v, Signals.TRIP_A));
    static final Card TRIP_B = new Card("trip_b", TripBCard.class, R.layout.card_trip_b, 1000,
            (o, v) -> trip(o, v, Signals.TRIP_B));
    static final Card TIRES = new Card("tires", TireCard.class, R.layout.card_tires, 1000, Cards::tires);
    static final Card VEHICLE = new Card("vehicle", VehicleCard.class, R.layout.card_vehicle, 1000, Cards::vehicle);
    static final Card STATUS = new Card("status", StatusCard.class, R.layout.card_status, 1000, Cards::status);

    /** The top widget: the whole cockpit at a glance, for the weather tile's slot. */
    static final Card TOP = new Card("top", TopWidget.class, R.layout.top_widget, 400, Cards::top, 432, 240);

    /** The cards of the launcher's card row (the whitelist lists these). */
    static final Card[] ROW = {SPEED, FUEL, ENGINE, TRIP_A, TRIP_B, TIRES, VEHICLE, STATUS};
    /** Everything CardService keeps live. */
    static final Card[] ALL = {SPEED, FUEL, ENGINE, TRIP_A, TRIP_B, TIRES, VEHICLE, STATUS, TOP};

    /**
     * The launcher's top-right slot binds exactly this component, hard-coded in its
     * code (LauncherActivity): the stock weather app's widget. weather-slot/ builds
     * this app a second time under that package, with that provider class, so the
     * top widget takes the slot. README.md, "Top widget".
     */
    static final String SLOT_PACKAGE = "com.flyme.auto.weather";
    static final String SLOT_PROVIDER = "com.flyme.auto.weather.module.ipcservice.appwidget.OrdinaryAppWidgetProvider";

    /** The provider a card is pushed to: in the weather-slot build, the top widget is the slot's provider. */
    static ComponentName component(Context c, Card card) {
        if (card == TOP && SLOT_PACKAGE.equals(c.getPackageName())) return new ComponentName(c, SLOT_PROVIDER);
        return new ComponentName(c, card.provider);
    }

    /** The card a provider class shows; the slot's provider class is a TopWidget. */
    static Card of(Class<?> provider) {
        for (Card c : ALL) if (c.provider.isAssignableFrom(provider)) return c;
        throw new IllegalArgumentException("not a card: " + provider);
    }

    static boolean placed(Context c, Card card) {
        return AppWidgetManager.getInstance(c).getAppWidgetIds(component(c, card)).length > 0;
    }

    static boolean anyPlaced(Context c) {
        for (Card card : ALL) if (placed(c, card)) return true;
        return false;
    }

    static Out render(Context c, Card card, Signals.Values v) {
        Out o = new Out(c, card.layout);
        card.filler.fill(o, v);
        return o;
    }

    /**
     * To the whole provider, never to one id: Flyme re-binds every card with new
     * ids at each launcher start and each day/night switch (LAUNCHER-WIDGETS.md §9).
     */
    static void push(Context c, Card card, Out o) {
        AppWidgetManager.getInstance(c).updateAppWidget(component(c, card), o.views);
    }

    /** A card's RemoteViews, plus a key of everything set on them, so an unchanged card is not pushed again. */
    static final class Out {
        final Context context;
        final RemoteViews views;
        private final StringBuilder key = new StringBuilder();

        Out(Context context, int layout) {
            this.context = context;
            views = new RemoteViews(context.getPackageName(), layout);
        }

        void text(int id, CharSequence t) {
            views.setTextViewText(id, t);
            key.append(id).append('=').append(t).append('\n');
        }

        /**
         * From resources, so a warning colour follows day/night like the layout's
         * own colours. CardService re-pushes on a configuration change.
         */
        void color(int id, int colorRes) {
            int c = context.getColor(colorRes);
            views.setTextColor(id, c);
            key.append(id).append('#').append(Integer.toHexString(c)).append('\n');
        }

        void show(int id, boolean visible) {
            views.setViewVisibility(id, visible ? View.VISIBLE : View.GONE);
            key.append(id).append(visible ? "+\n" : "-\n");
        }

        /** Two bars share one place, normal and warning: RemoteViews cannot recolour a ProgressBar on Android 9. */
        void bar(int id, int warnId, int max, int progress, boolean warn) {
            show(id, !warn);
            show(warnId, warn);
            views.setProgressBar(warn ? warnId : id, max, progress, false);
            key.append(warn ? warnId : id).append('/').append(progress).append('\n');
        }

        String key() { return key.toString(); }

        String s(int res) { return context.getString(res); }
    }

    // ---------------------------------------------------------------- the cards

    private static final int SPEED_MAX = 200, RPM_MAX = 8000;
    private static final float COOLANT_MIN = 40, COOLANT_MAX = 130;

    /** The panel's two dials. */
    private static void speed(Out o, Signals.Values v) {
        Float kmh = Signals.speed(v);
        o.text(R.id.speed_value, kmh == null ? DASH : String.valueOf(Math.round(kmh)));
        o.views.setProgressBar(R.id.speed_bar, SPEED_MAX, kmh == null ? 0 : Math.round(kmh), false);

        Integer rpm = Signals.rpm(v);
        boolean red = rpm != null && rpm > Signals.RPM_RED;
        o.text(R.id.rpm_value, rpm == null ? DASH : String.valueOf(rpm));
        o.color(R.id.rpm_value, red ? R.color.card_red : R.color.card_text_primary);
        o.bar(R.id.rpm_bar, R.id.rpm_bar_red, RPM_MAX, rpm == null ? 0 : Math.min(rpm, RPM_MAX), red);
    }

    private static void fuel(Out o, Signals.Values v) {
        Integer l = Signals.fuel(v);
        boolean low = l != null && l < Signals.FUEL_LOW;
        o.text(R.id.fuel_value, l == null ? DASH : String.valueOf(l));
        o.color(R.id.fuel_value, low ? R.color.card_warn : R.color.card_text_primary);
        o.bar(R.id.fuel_bar, R.id.fuel_bar_warn, Math.round(Signals.FUEL_TANK_L), l == null ? 0 : l, low);

        Integer km = Signals.range(v);
        o.text(R.id.range_value, km == null ? DASH : String.valueOf(km));
    }

    private static void engine(Out o, Signals.Values v) {
        Float c = Signals.coolant(v);
        boolean hot = c != null && c > Signals.COOLANT_HOT_C;
        o.text(R.id.coolant_value, c == null ? DASH : fmt("%.0f", c));
        o.color(R.id.coolant_value, hot ? R.color.card_warn : R.color.card_text_primary);
        int span = Math.round(COOLANT_MAX - COOLANT_MIN);
        int at = c == null ? 0 : Math.max(0, Math.min(span, Math.round(c - COOLANT_MIN)));
        o.bar(R.id.coolant_bar, R.id.coolant_bar_warn, span, at, hot);

        Float volts = Signals.battery(v);
        o.text(R.id.battery_value, volts == null ? DASH : fmt("%.1f", volts));
    }

    /** Distance, time, average speed, average consumption. */
    private static void trip(Out o, Signals.Values v, int trip) {
        Float km = Signals.tripKm(v, trip);
        o.text(R.id.cell1_value, km == null ? DASH : unit(fmt("%.1f", km), o.s(R.string.unit_km)));
        Integer min = Signals.tripMinutes(v, trip);
        o.text(R.id.cell2_value, min == null ? DASH : unit(fmt("%d:%02d", min / 60, min % 60), o.s(R.string.unit_h)));
        Integer kmh = Signals.tripSpeed(v, trip);
        o.text(R.id.cell3_value, kmh == null ? DASH : unit(String.valueOf(kmh), o.s(R.string.unit_kmh)));
        Float l = Signals.tripFuel(v, trip);
        o.text(R.id.cell4_value, l == null ? DASH : unit(fmt("%.1f", l), o.s(R.string.unit_l100)));
    }

    /** Physical order, FL FR RL RR; the layout never mirrors it. */
    private static void tires(Out o, Signals.Values v) {
        int[] ids = {R.id.tire_fl, R.id.tire_fr, R.id.tire_rl, R.id.tire_rr};
        for (int w = 0; w < 4; w++) {
            Integer kpa = Signals.tire(v, w);
            boolean warn = kpa != null && (Signals.tireWarn(v, w) || kpa < Signals.TIRE_LOW_KPA);
            o.text(ids[w], kpa == null ? DASH : String.valueOf(kpa));
            o.color(ids[w], kpa == null ? R.color.card_text_secondary
                    : warn ? R.color.card_warn : R.color.card_text_primary);
        }
    }

    /** Odometer, next service, outside and cabin temperature. */
    private static void vehicle(Out o, Signals.Values v) {
        Float odo = Signals.odometer(v);
        o.text(R.id.cell1_value, odo == null ? DASH : unit(fmt("%.0f", odo), o.s(R.string.unit_km)));
        Integer sk = Signals.serviceKm(v), sd = Signals.serviceDays(v);
        if (sk == null && sd == null) {
            o.text(R.id.cell2_value, DASH);
        } else {
            String km = sk == null ? DASH : String.valueOf(sk);
            String full = o.context.getString(R.string.service_fmt, km, sd == null ? DASH : String.valueOf(sd));
            // "6774 km · 180 d": the number big, the rest as a unit
            o.text(R.id.cell2_value, full.startsWith(km) ? unit(km, full.substring(km.length()).trim()) : full);
        }
        o.text(R.id.cell3_value, degrees(o, Signals.outside(v)));
        o.text(R.id.cell4_value, degrees(o, Signals.cabin(v)));
    }

    /** Parking brake, doors, belts; amber for the state that needs a look. */
    private static void status(Out o, Signals.Values v) {
        state(o, R.id.cell1_value, Signals.parkBrake(v), R.string.applied, R.string.released, true);
        Integer open = Signals.doorsOpen(v);
        o.text(R.id.cell2_value, open == null ? DASH
                : open == 0 ? o.s(R.string.closed) : o.context.getString(R.string.open_fmt, open));
        o.color(R.id.cell2_value, open != null && open > 0 ? R.color.card_warn : R.color.card_text_primary);
        state(o, R.id.cell3_value, Signals.beltDriver(v), R.string.fastened, R.string.unfastened, false);
        state(o, R.id.cell4_value, Signals.beltPassenger(v), R.string.fastened, R.string.unfastened, false);
    }

    /**
     * The top widget. Engine speed is a ring round the road speed, blue up to the
     * red line and red past it (two rings, the red one underneath). A tap opens
     * the full-screen panel.
     */
    private static void top(Out o, Signals.Values v) {
        Float kmh = Signals.speed(v);
        o.text(R.id.speed_value, kmh == null ? DASH : String.valueOf(Math.round(kmh)));

        Integer rpm = Signals.rpm(v);
        boolean red = rpm != null && rpm > Signals.RPM_RED;
        int shown = rpm == null ? 0 : Math.min(rpm, RPM_MAX);
        o.views.setProgressBar(R.id.rpm_ring, RPM_RING_MAX, Math.min(shown, Signals.RPM_RED), false);
        o.views.setProgressBar(R.id.rpm_ring_red, RPM_RING_MAX, red ? shown : 0, false);
        o.text(R.id.rpm_value, rpm == null ? DASH : unit(String.valueOf(rpm), o.s(R.string.unit_rpm)));
        o.color(R.id.rpm_value, red ? R.color.card_red : R.color.card_text_primary);

        String gear = Signals.gearText(Signals.gear(v));
        o.text(R.id.gear_strip, strip(gear, o.context.getColor(R.color.card_accent)));
        String mode = modeText(o, Signals.mode(v));
        o.text(R.id.mode_value, mode);
        Float out = Signals.outside(v);
        o.text(R.id.outside_value, out == null ? DASH : unit(fmt("%.1f", out), o.s(R.string.unit_c)));

        Integer l = Signals.fuel(v);
        boolean low = l != null && l < Signals.FUEL_LOW;
        o.text(R.id.fuel_value, l == null ? DASH : unit(String.valueOf(l), o.s(R.string.unit_l)));
        o.color(R.id.fuel_value, low ? R.color.card_warn : R.color.card_text_primary);
        o.bar(R.id.fuel_bar, R.id.fuel_bar_warn, Math.round(Signals.FUEL_TANK_L), l == null ? 0 : l, low);
        Integer km = Signals.range(v);
        o.text(R.id.range_value, km == null ? DASH : unit(String.valueOf(km), o.s(R.string.unit_km)));

        Float c = Signals.coolant(v);
        boolean hot = c != null && c > Signals.COOLANT_HOT_C;
        o.text(R.id.coolant_value, c == null ? DASH : unit(fmt("%.0f", c), o.s(R.string.unit_c)));
        o.color(R.id.coolant_value, hot ? R.color.card_warn : R.color.card_text_primary);
        int span = Math.round(COOLANT_MAX - COOLANT_MIN);
        o.bar(R.id.coolant_bar, R.id.coolant_bar_warn, span,
                c == null ? 0 : Math.max(0, Math.min(span, Math.round(c - COOLANT_MIN))), hot);
        Float volts = Signals.battery(v);
        o.text(R.id.battery_value, volts == null ? DASH : unit(fmt("%.1f", volts), o.s(R.string.unit_v)));

        // one sentence for TalkBack instead of a dozen fragments
        o.views.setContentDescription(R.id.top_root, o.context.getString(R.string.top_description,
                kmh == null ? DASH : String.valueOf(Math.round(kmh)), rpm == null ? DASH : String.valueOf(rpm),
                gear, mode));
        PendingIntent open = openPanel(o.context);
        if (open != null) o.views.setOnClickPendingIntent(R.id.top_root, open);
    }

    /** 8000 rpm = 240 of the ring's 360 degrees. */
    private static final int RPM_RING_MAX = RPM_MAX * 3 / 2;

    private static PendingIntent panel;

    /**
     * The panel in com.coolray.cockpit, named in full: the weather-slot build runs
     * under another package. Null when the panel app is missing, so the launcher never
     * holds a tap that leads nowhere.
     */
    private static synchronized PendingIntent openPanel(Context c) {
        if (panel == null) {
            Intent i = new Intent().setClassName("com.coolray.cockpit", "com.coolray.cockpit.CockpitActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (c.getPackageManager().resolveActivity(i, 0) == null) return null;
            panel = PendingIntent.getActivity(c.getApplicationContext(), 0, i,
                    PendingIntent.FLAG_IMMUTABLE);
        }
        return panel;
    }

    /** "P  R  N  D" with the gear engaged lit; a numbered gear lights D and follows it, "D4". */
    static CharSequence strip(String gear, int lit) {
        boolean numbered = gear.matches("[1-7]");
        String on = numbered ? "D" : gear;
        SpannableStringBuilder b = new SpannableStringBuilder();
        for (String p : new String[] {"P", "R", "N", "D"}) {
            if (b.length() > 0) b.append("  ");
            int start = b.length();
            b.append(p);
            if (p.equals("D") && numbered) b.append(gear);
            if (p.equals(on)) {
                b.setSpan(new ForegroundColorSpan(lit), start, b.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new RelativeSizeSpan(1.2f), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return b;
    }

    /** DriveMode's labels for 0x22010101 / 102 / 103 / 141, as the panel and drive-card. */
    private static String modeText(Out o, Integer m) {
        if (m == null) return DASH;
        switch (m) {
            case 0x22010101: return o.s(R.string.mode_eco);
            case 0x22010102: return o.s(R.string.mode_comfort);
            case 0x22010103: return o.s(R.string.mode_sport);
            case 0x22010141: return o.s(R.string.mode_adaptive);
            default:         return DASH;
        }
    }

    /** onIsWarning: which of the two states is drawn amber. */
    private static void state(Out o, int id, Boolean on, int yes, int no, boolean onIsWarning) {
        o.text(id, on == null ? DASH : o.s(on ? yes : no));
        o.color(id, on != null && on == onIsWarning ? R.color.card_warn : R.color.card_text_primary);
    }

    private static CharSequence degrees(Out o, Float c) {
        return c == null ? DASH : unit(fmt("%.1f", c), o.s(R.string.unit_c));
    }

    /** "123.4 km" with the unit smaller, as on the cluster. */
    private static CharSequence unit(String number, String unit) {
        SpannableString s = new SpannableString(number + " " + unit);
        s.setSpan(new RelativeSizeSpan(0.7f), number.length(), s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    /** Western digits in every language, as on the panel. */
    private static String fmt(String f, Object... args) { return String.format(Locale.US, f, args); }
}
