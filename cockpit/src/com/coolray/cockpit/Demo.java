package com.coolray.cockpit;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.Map;

/**
 * A simulated drive, so the cards and the panel can be watched moving on a laptop
 * emulator. It can never run on the car: it only switches on where the car
 * library (android.car) is missing, and only when asked (DemoReceiver):
 *
 *   adb shell am broadcast -n com.coolray.cockpit/.DemoReceiver --ez on true
 *
 * The values are raw, like the car's, and go through the same Signals decoders.
 * A 100 s loop: parked in P, D at a standstill, up through the gears to 110 km/h,
 * cruise, brake to a stop. The engine warms up, the trips and odometer count on.
 */
final class Demo {
    private Demo() {}

    private static Boolean onCar;
    private static long startMs, lastMs;
    private static double km;   // driven since the simulation started

    /** The car's own library is on the boot classpath of the head unit, and nowhere else. */
    static synchronized boolean onCar() {
        if (onCar == null) {
            try { Class.forName("android.car.Car"); onCar = true; }
            catch (Throwable t) { onCar = false; }
        }
        return onCar;
    }

    static boolean enabled(Context c) { return !onCar() && prefs(c).getBoolean("on", false); }

    static void set(Context c, boolean on) { prefs(c).edit().putBoolean("on", on).apply(); }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("demo", Context.MODE_PRIVATE);
    }

    /** km/h for loop time t, 0..100 s. */
    private static double speed(double t) {
        if (t < 10) return 0;                                            // P, then D standing
        if (t < 40) return 110 * ease((t - 10) / 30);                    // pull away
        if (t < 65) return 110 + 4 * Math.sin(Math.PI * (t - 40) / 25);  // cruise
        if (t < 90) return 110 * (1 - ease((t - 65) / 25));              // brake
        return 0;
    }

    private static double ease(double x) { return x * x * (3 - 2 * x); }

    /** rpm per km/h in gears 1..6, roughly a six-speed petrol car. */
    private static final int[] RATIO = {0, 118, 64, 43, 33, 27, 22};

    static synchronized VehicleSource.Snapshot snapshot(long nowMs) {
        if (startMs == 0) startMs = lastMs = nowMs;
        double t = ((nowMs - startMs) / 1000.0) % 100, kmh = speed(t);
        km += kmh * Math.max(0, nowMs - lastMs) / 3_600_000.0;   // shared by every caller: no double count
        lastMs = nowMs;
        double minutes = (nowMs - startMs) / 60_000.0;

        int gear, rpm;
        if (t < 6) { gear = 0x004; rpm = 800; }                   // P
        else if (kmh < 1) { gear = 0x008; rpm = 760; }            // D, standing
        else {
            int g = kmh < 14 ? 1 : kmh < 28 ? 2 : kmh < 44 ? 3 : kmh < 62 ? 4 : kmh < 82 ? 5 : 6;
            gear = 0x10 << (g - 1);
            rpm = (int) Math.max(1100, kmh * RATIO[g] * (t < 40 ? 1.15 : 1.0));
        }
        rpm += (int) (15 * Math.sin(nowMs / 170.0));               // a live needle never sits still
        double coolant = 90 - 22 * Math.exp(-minutes * 60 / 40);   // warms from 68 °C

        Map<Long, Number> m = new HashMap<>();
        put(m, Signals.SPEED, 0, (float) kmh);
        put(m, Signals.RPM, 0, rpm * 4);
        put(m, Signals.RPM_VALID, 0, 0);
        put(m, Signals.GEAR, 0, gear);
        put(m, Signals.MODE, 0, 0x22010102);
        put(m, Signals.FUEL, 0, (int) Math.round(22 - km * 0.07));
        put(m, Signals.RANGE, 0, (float) Math.max(0, 173 - km));
        put(m, Signals.COOLANT, 0, (int) Math.round((coolant + 48) / 0.75));
        put(m, Signals.BATTERY, 0, 139);
        put(m, Signals.OUTSIDE, 0, 125);
        put(m, Signals.CABIN, 0, 124);
        put(m, Signals.ODO, 0, (float) (3230.3 + km));
        put(m, Signals.SERVICE_KM, 0, (int) (6774 - km));
        put(m, Signals.SERVICE_DAYS, 0, 180);
        float[] kpa = {274.6f, 273.2f, 271.8f, 274.6f};
        for (int w = 0; w < 4; w++) {
            put(m, Signals.TIRE[w], 0, kpa[w]);
            put(m, Signals.TIRE_WARN[w], 0, 0);
        }
        put(m, Signals.TRIP_KM, Signals.TRIP_A, (float) (123.4 + km));
        put(m, Signals.TRIP_TIME, Signals.TRIP_A, 135 + (int) minutes);
        put(m, Signals.TRIP_SPEED, Signals.TRIP_A, 55);
        put(m, Signals.TRIP_FUEL, Signals.TRIP_A, 6.8f);
        put(m, Signals.TRIP_KM, Signals.TRIP_B, (float) (3210.5 + km));
        put(m, Signals.TRIP_TIME, Signals.TRIP_B, 8475 + (int) minutes);
        put(m, Signals.TRIP_SPEED, Signals.TRIP_B, 23);
        put(m, Signals.TRIP_FUEL, Signals.TRIP_B, 7.4f);
        put(m, Signals.PARK_BRAKE, 0, gear == 0x004 ? 1 : 0);
        put(m, Signals.BELT_DRIVER, 0, 2);
        put(m, Signals.BELT_PASSENGER, 0, 2);
        for (int a : Signals.DOORS) put(m, Signals.DOOR, a, 2);
        put(m, Signals.TRUNK, 0, 2);
        return new VehicleSource.Snapshot(true, true, m, new HashMap<>(), new HashMap<>());
    }

    private static void put(Map<Long, Number> m, int prop, int area, Number n) {
        m.put(VehicleSource.key(prop, area), n);
    }
}
