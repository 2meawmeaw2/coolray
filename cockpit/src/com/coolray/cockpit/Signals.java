package com.coolray.cockpit;

/**
 * Property ids and their decoders. Plain Java (no android.*) so tests/SignalsTest
 * runs on the laptop.
 *
 * Where a scale comes from matters, so each decoder says:
 *   adapt  - copied from the car's own AdapterAPIImpl.jar (TripModule/NativeModule)
 *   map    - measured before, docs/PROPERTY-MAP.md
 *   guess  - plausible from live values, confirm against the cluster (README.md)
 * Every decoder returns null for "no reading"; the UI shows a dash, never a
 * stale or made-up number.
 */
final class Signals {
    private Signals() {}

    /** Raw values by (property, area), as read from CarPropertyManager. */
    interface Values { Number get(int prop, int area); }

    // Fast: read every tick (200 ms)
    static final int SPEED = 0x11600207;        // PERF_VEHICLE_SPEED, float km/h
    static final int RPM = 0x2140a609;          // EMS_ENGINE_SPEED_RPM
    static final int RPM_VALID = 0x2140a610;    // EMS_ENGINE_SPEED_RPM_VALIDITY, 0 = valid
    static final int GEAR = 0x11400401;         // CURRENT_GEAR (drive-card/ reads the same)

    // Slow: every 5th tick
    static final int MODE = 0x22010100;         // adapt-layer drive mode, read only
    static final int COOLANT = 0x21408017;      // ENGINE_COOLAN_TEMPERATURE
    static final int FUEL = 0x2140a569;         // REMAINING_OIL
    static final int RANGE = 0x11400308;        // RANGE_REMAINING
    static final int ODO = 0x11400204;          // PERF_ODOMETER
    static final int SERVICE_KM = 0x2140a564;   // IPKINFO_MAINTAIN_ODO
    static final int SERVICE_DAYS = 0x2140a673; // IPKINFO_MAINTAIN_TIME
    static final int TRIP_KM = 0x2740a679;      // DRIVE_MILEAGE, areas TRIP_A / TRIP_B
    static final int TRIP_TIME = 0x2740a67a;    // DRIVE_TIME
    static final int TRIP_SPEED = 0x2740a318;   // IPK_AVE_SPEED
    static final int TRIP_FUEL = 0x2740a665;    // AVERAGE_FUEL_CONSUMPTION
    static final int OUTSIDE = 0x2140a377;      // AC_AMBIENT_TEMP (the cluster's sensor)
    static final int CABIN = 0x2140a379;        // AC_INSIDE_TEMP
    static final int BATTERY = 0x21408006;      // BODY_BATTERY_U_BATT_INFO
    /**
     * ESC_EPB_STS, the electric parking brake. Not PARKING_BRAKE_ON (0x2140800c):
     * that one goes 1 at every stop and 0 on moving off (brake hold, 514 events in
     * one drive), so it read "applied" at traffic lights.
     */
    static final int PARK_BRAKE = 0x2140a606;
    static final int BELT_DRIVER = 0x2140a594;  // IPKWARN_DRV_SEAT_BELT
    static final int BELT_PASSENGER = 0x2140a595;
    static final int DOOR = 0x264020a9;         // DOOR_POS, one area per door
    static final int TRUNK = 0x21402013;        // BODY_DOOR_TRUNK_DOOR_POS
    /** TPMSPRESSURE_FL, FR, RL, RR. */
    static final int[] TIRE = {0x2140a456, 0x2140a457, 0x2140a458, 0x2140a459};
    /** TPMSWARN_PRESSURE_FL, FR, RL, RR. */
    static final int[] TIRE_WARN = {0x2140a464, 0x2140a465, 0x2140a466, 0x2140a467};

    // Display limits, shared by the full-screen panel and the launcher cards.
    /** Full scale of the fuel bar. Coolray SX11 tank; see README "To confirm". */
    static final float FUEL_TANK_L = 45f;
    /** Fuel shows amber below this share of the tank. */
    static final float FUEL_LOW = FUEL_TANK_L * 0.15f;
    /** Coolant shows amber above this. */
    static final float COOLANT_HOT_C = 112f;
    /** Engine speed shows red from here: a display range, not a claimed redline. */
    static final int RPM_RED = 6000;
    /** Below this a tyre shows amber even without the car's own warning (Coolray placard ~250 kPa). */
    static final int TIRE_LOW_KPA = 210;

    static final int TRIP_A = 1, TRIP_B = 2;    // TripModule.convertFunctionIDToPropID
    /** AOSP VehicleAreaDoor: row 1 left/right, row 2 left/right. */
    static final int[] DOORS = {0x1, 0x4, 0x10, 0x40};

    /** One property read: id, area, and whether it is on the fast path. */
    static final class Probe {
        final int prop, area;
        final boolean fast;
        Probe(int prop, int area, boolean fast) { this.prop = prop; this.area = area; this.fast = fast; }
    }

    static final Probe[] PROBES;
    static {
        java.util.List<Probe> p = new java.util.ArrayList<>();
        for (int id : new int[] {SPEED, RPM, RPM_VALID, GEAR}) p.add(new Probe(id, 0, true));
        for (int id : new int[] {MODE, COOLANT, FUEL, RANGE, ODO, SERVICE_KM, SERVICE_DAYS,
                OUTSIDE, CABIN, BATTERY, PARK_BRAKE, BELT_DRIVER, BELT_PASSENGER, TRUNK})
            p.add(new Probe(id, 0, false));
        for (int id : TIRE) p.add(new Probe(id, 0, false));
        for (int id : TIRE_WARN) p.add(new Probe(id, 0, false));
        for (int id : new int[] {TRIP_KM, TRIP_TIME, TRIP_SPEED, TRIP_FUEL}) {
            p.add(new Probe(id, TRIP_A, false));
            p.add(new Probe(id, TRIP_B, false));
        }
        for (int a : DOORS) p.add(new Probe(DOOR, a, false));
        PROBES = p.toArray(new Probe[0]);
    }

    private static Integer i(Values v, int prop, int area) {
        Number n = v.get(prop, area);
        return n == null ? null : n.intValue();
    }

    private static Integer i(Values v, int prop) { return i(v, prop, 0); }

    /**
     * The adapt layer intercepts some ids and hands back a finished Float (odometer
     * 3230.3 km, tyre 274.6 kPa); the same ids raw are Integer. Scale only raw ones.
     */
    private static Float scaled(Values v, int prop, int area, float factor) {
        Number n = v.get(prop, area);
        if (n == null) return null;
        return n instanceof Float || n instanceof Double ? n.floatValue() : n.intValue() * factor;
    }

    /** km/h, float. map */
    static Float speed(Values v) {
        Number n = v.get(SPEED, 0);
        if (n == null) return null;
        float f = n.floatValue();
        return f < 0 || f > 300 || Float.isNaN(f) ? null : f;
    }

    /** Quarter-rpm, only while the validity flag reads 0. From rpm-widget/RpmReading. */
    static Integer rpm(Values v) {
        Integer raw = i(v, RPM), valid = i(v, RPM_VALID);
        if (raw == null || valid == null || valid != 0 || raw < 0 || raw > 32000) return null;
        return Math.round(raw / 4f);
    }

    static Integer gear(Values v) { return i(v, GEAR); }

    static Integer mode(Values v) { return i(v, MODE); }

    /** °C. guess: Bosch/Geely EMS scale 0.75 x - 48; 0 and 255 are "no signal". */
    static Float coolant(Values v) {
        Integer raw = i(v, COOLANT);
        if (raw == null || raw <= 0 || raw >= 255) return null;
        return raw * 0.75f - 48f;
    }

    /** Litres left. guess: REMAINING_OIL read 22 with 173 km of range. */
    static Integer fuel(Values v) {
        Integer raw = i(v, FUEL);
        return raw == null || raw < 0 || raw > 100 ? null : raw;
    }

    /** km. adapt: NativeModule treats anything above 1999 as no value. Arrives as Float. */
    static Integer range(Values v) {
        Float km = scaled(v, RANGE, 0, 1f);
        return km == null || km < 0 || km > 1999 ? null : Math.round(km);
    }

    /** km. adapt: raw x 0.1, 0xFFFFFF is invalid. Arrives as Float km. */
    static Float odometer(Values v) {
        Number n = v.get(ODO, 0);
        if (n instanceof Integer && n.intValue() >= 0xFFFFFF) return null;
        Float km = scaled(v, ODO, 0, 0.1f);
        return km == null || km < 0 ? null : km;
    }

    /** km to the next service. map: 6774 + odometer 3226 = the 10 000 km service. */
    static Integer serviceKm(Values v) {
        Integer raw = i(v, SERVICE_KM);
        return raw == null || raw < 0 || raw > 60000 ? null : raw;
    }

    static Integer serviceDays(Values v) {
        Integer raw = i(v, SERVICE_DAYS);
        return raw == null || raw < 0 || raw > 3650 ? null : raw;
    }

    /** km. adapt: TripModule raw x 0.1. Arrives as Float km. */
    static Float tripKm(Values v, int trip) {
        Float km = scaled(v, TRIP_KM, trip, 0.1f);
        return km == null || km < 0 ? null : km;
    }

    /** Minutes. map: 8475 min over 3210 km = 22.7 km/h, and the car's own average reads 21. */
    static Integer tripMinutes(Values v, int trip) {
        Integer raw = i(v, TRIP_TIME, trip);
        return raw == null || raw < 0 ? null : raw;
    }

    /** km/h. adapt: 255 and above is no value. */
    static Integer tripSpeed(Values v, int trip) {
        Float kmh = scaled(v, TRIP_SPEED, trip, 1f);
        return kmh == null || kmh < 0 || kmh >= 255 ? null : Math.round(kmh);
    }

    /** L/100 km. adapt: raw x 0.1, 200 raw (20.0) and above is no value. Arrives as Float. */
    static Float tripFuel(Values v, int trip) {
        Float l = scaled(v, TRIP_FUEL, trip, 0.1f);
        return l == null || l <= 0 || l >= 20f ? null : l;
    }

    /** °C. map: (raw - 80) / 2, matches the dashboard. */
    static Float outside(Values v) { return halfDegrees(i(v, OUTSIDE)); }

    static Float cabin(Values v) { return halfDegrees(i(v, CABIN)); }

    private static Float halfDegrees(Integer raw) {
        return raw == null || raw <= 0 || raw >= 255 ? null : (raw - 80) / 2f;
    }

    /** Volts. guess: raw x 0.1 (read 139 with the engine running). */
    static Float battery(Values v) {
        Integer raw = i(v, BATTERY);
        return raw == null || raw < 50 || raw > 200 ? null : raw * 0.1f;
    }

    /** kPa. adapt: NativeModule raw x 1.373 (raw 255 = none). Arrives as Float kPa. */
    static Integer tire(Values v, int wheel) {
        Number n = v.get(TIRE[wheel], 0);
        if (n instanceof Integer && n.intValue() >= 255) return null;
        Float kpa = scaled(v, TIRE[wheel], 0, 1.373f);
        return kpa == null || kpa <= 0 || kpa > 400 ? null : Math.round(kpa);
    }

    static boolean tireWarn(Values v, int wheel) {
        Integer raw = i(v, TIRE_WARN[wheel]);
        return raw != null && raw != 0;
    }

    /** guess: 0 = released (read 0 all drive long, changed only around parking). */
    static Boolean parkBrake(Values v) { return flag(i(v, PARK_BRAKE)); }

    /** true = fastened. guess: Geely 1 = lamp on (warning), 2 = off, as IPKWARN_AIRBAG 2. */
    static Boolean beltDriver(Values v) { return belt(i(v, BELT_DRIVER)); }

    static Boolean beltPassenger(Values v) { return belt(i(v, BELT_PASSENGER)); }

    private static Boolean belt(Integer raw) {
        if (raw == null) return null;
        return raw == 1 ? Boolean.FALSE : raw == 2 ? Boolean.TRUE : null;
    }

    private static Boolean flag(Integer raw) {
        return raw == null ? null : raw != 0;
    }

    /**
     * Open doors, or null when none read. map: all four read 2 while driving, so
     * 2 = closed and 1 = open (Geely's 1 on / 2 off). The tailgate id reads
     * status 1 (unavailable) on this car and drops out.
     */
    static Integer doorsOpen(Values v) {
        int open = 0, read = 0;
        for (int a : DOORS) {
            Integer raw = i(v, DOOR, a);
            if (raw == null) continue;
            read++;
            if (raw == 1) open++;
        }
        Integer trunk = i(v, TRUNK);
        if (trunk != null) { read++; if (trunk == 1) open++; }
        return read == 0 ? null : open;
    }

    /** CURRENT_GEAR as DriveMode and drive-card/ map it. */
    static String gearText(Integer g) {
        if (g == null) return "—";
        switch (g) {
            case 0x001: return "N";
            case 0x002: return "R";
            case 0x004: return "P";
            case 0x008: return "D";
            case 0x010: return "1";
            case 0x020: return "2";
            case 0x040: return "3";
            case 0x080: return "4";
            case 0x100: return "5";
            case 0x200: return "6";
            case 0x400: return "7";
            default:    return "—";
        }
    }
}
