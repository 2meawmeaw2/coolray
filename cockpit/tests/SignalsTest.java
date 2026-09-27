package com.coolray.cockpit;

import java.util.HashMap;
import java.util.Map;

/**
 * Decoders against values read from the car on 2026-09-26, driving at 12 km/h
 * (dumpsys of this app). Plain java, no JUnit: build.sh runs main().
 */
public final class SignalsTest {
    private static int failures;

    public static void main(String[] args) {
        Map<Long, Number> m = new HashMap<>();
        Signals.Values v = (p, a) -> m.get(((long) p << 32) | (a & 0xffffffffL));

        // nothing read: every decoder says "no reading", never 0
        check("empty speed", Signals.speed(v), null);
        check("empty rpm", Signals.rpm(v), null);
        check("empty coolant", Signals.coolant(v), null);
        check("empty doors", Signals.doorsOpen(v), null);
        check("empty belt", Signals.beltDriver(v), null);

        put(m, Signals.SPEED, 0, 11.1375f);
        put(m, Signals.ODO, 0, 3230.3f);        // intercepted: already km
        put(m, Signals.RANGE, 0, 159f);
        put(m, Signals.SERVICE_KM, 0, 6774);
        put(m, Signals.OUTSIDE, 0, 145);
        put(m, Signals.CABIN, 0, 142);
        put(m, Signals.BATTERY, 0, 139);
        put(m, Signals.COOLANT, 0, 171);
        put(m, Signals.FUEL, 0, 22);
        put(m, Signals.TIRE[0], 0, 274.6f);     // intercepted: already kPa
        put(m, Signals.TIRE[2], 0, 190);        // raw form, x 1.373
        put(m, Signals.PARK_BRAKE, 0, 1);
        put(m, Signals.BELT_DRIVER, 0, 2);
        put(m, Signals.BELT_PASSENGER, 0, 1);
        put(m, Signals.MODE, 0, 570491201);
        put(m, Signals.GEAR, 0, 0x008);

        check("speed", Signals.speed(v), 11.1375f);
        check("odometer", Signals.odometer(v), 3230.3f);
        check("range", Signals.range(v), 159);
        check("service", Signals.serviceKm(v), 6774);
        check("outside", Signals.outside(v), 32.5f);
        check("cabin", Signals.cabin(v), 31f);
        check("battery", Signals.battery(v), 13.9f);
        check("coolant", Signals.coolant(v), 80.25f);
        check("fuel", Signals.fuel(v), 22);
        check("tire FL float", Signals.tire(v, 0), 275);
        check("tire RL raw 190 x 1.373", Signals.tire(v, 2), 261);
        check("tire FR unread", Signals.tire(v, 1), null);
        check("park brake", Signals.parkBrake(v), true);
        check("driver belt 2", Signals.beltDriver(v), true);
        check("passenger belt 1", Signals.beltPassenger(v), false);
        check("gear", Signals.gearText(Signals.gear(v)), "D");
        check("mode adaptive", Signals.mode(v), 0x22010141);

        // rpm only with validity 0, as rpm-widget/RpmReading
        put(m, Signals.RPM, 0, 3966);
        check("rpm without validity", Signals.rpm(v), null);
        put(m, Signals.RPM_VALID, 0, 1);
        check("rpm invalid", Signals.rpm(v), null);
        put(m, Signals.RPM_VALID, 0, 0);
        check("rpm", Signals.rpm(v), 992);

        // trips: area 1 and 2 are separate, adapt-layer limits
        put(m, Signals.TRIP_KM, Signals.TRIP_A, 3210.3f);
        put(m, Signals.TRIP_FUEL, Signals.TRIP_A, 8.900001f);
        put(m, Signals.TRIP_FUEL, Signals.TRIP_B, 200);
        put(m, Signals.TRIP_SPEED, Signals.TRIP_A, 21f);
        put(m, Signals.TRIP_SPEED, Signals.TRIP_B, 255);
        put(m, Signals.TRIP_TIME, Signals.TRIP_A, 8475);
        check("trip A km", Signals.tripKm(v, Signals.TRIP_A), 3210.3f);
        check("trip A speed", Signals.tripSpeed(v, Signals.TRIP_A), 21);
        check("trip A minutes", Signals.tripMinutes(v, Signals.TRIP_A), 8475);
        check("trip B km unread", Signals.tripKm(v, Signals.TRIP_B), null);
        check("trip A fuel", Signals.tripFuel(v, Signals.TRIP_A), 8.9f);
        check("trip B fuel 200 = none", Signals.tripFuel(v, Signals.TRIP_B), null);
        check("trip B speed 255 = none", Signals.tripSpeed(v, Signals.TRIP_B), null);

        // doors: 2 closed everywhere (read while driving), then the rear right opens
        for (int a : Signals.DOORS) put(m, Signals.DOOR, a, 2);
        check("doors closed", Signals.doorsOpen(v), 0);
        put(m, Signals.DOOR, 0x40, 1);
        check("one door open", Signals.doorsOpen(v), 1);

        // out-of-range raw values are no reading, not a number
        put(m, Signals.RANGE, 0, 2047);
        put(m, Signals.ODO, 0, 0xFFFFFF);
        put(m, Signals.TIRE[3], 0, 255);
        check("tire raw 255", Signals.tire(v, 3), null);
        put(m, Signals.COOLANT, 0, 255);
        check("range 2047", Signals.range(v), null);
        check("odo invalid", Signals.odometer(v), null);
        check("coolant 255", Signals.coolant(v), null);

        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("SignalsTest OK");
    }

    private static void put(Map<Long, Number> m, int prop, int area, Number n) {
        m.put(((long) prop << 32) | (area & 0xffffffffL), n);
    }

    private static void check(String name, Object got, Object want) {
        boolean ok = want == null ? got == null
                : want instanceof Float && got instanceof Float
                        ? Math.abs((Float) want - (Float) got) < 0.01f
                        : want.equals(got);
        if (!ok) { failures++; System.out.println("FAIL " + name + ": got " + got + ", want " + want); }
    }
}
