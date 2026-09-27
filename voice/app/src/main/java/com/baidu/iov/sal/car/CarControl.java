package com.baidu.iov.sal.car;

import android.util.Log;

import com.baidu.iov.sal.nlu.Command;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Parsed command -> vehicle property writes. Port of the Russian app's handlers, Coolray
 * (IHU624G) branch only, reading language-neutral entities from the parser.
 * Property IDs and ranges are the Russian app's; see voice/README.md "Car properties used".
 */
public final class CarControl {
    private static final String TAG = "VoiceCar";

    public enum Result { OK, NOT_UNDERSTOOD, NOT_AVAILABLE, BLOCKED_MOVING, FAILED }

    // HVAC (AOSP VehicleProperty ids)
    static final int AC_ON = 354419973, AC_ON_AREA = 117;         // HVAC_AC_ON
    static final int AUTO_ON = 354419978, AUTO_ON_AREA = 1;       // HVAC_AUTO_ON
    static final int POWER_ON = 354419984, POWER_ON_AREA = 5;     // HVAC_POWER_ON
    static final int TEMP = 358614275, TEMP_AREA = 1;             // HVAC_TEMPERATURE_SET
    static final float TEMP_MIN = 15.5f, TEMP_MAX = 28.5f, TEMP_STEP = 2f;
    static final int FAN = 356517120, FAN_AREA = 5;               // HVAC_FAN_SPEED
    static final int FAN_MIN = 1, FAN_MAX = 8;                    // 8 on the Coolray, 9 elsewhere
    static final int FAN_DIR = 356517121, FAN_DIR_AREA = 1;       // HVAC_FAN_DIRECTION
    static final int DIR_FACE = 1, DIR_FEET = 2, DIR_WINDSCREEN = 4, DIR_ALL = 7;
    static final int WINDOW_HEAT = 354419988, WINDOW_HEAT_AREA = 2; // HVAC_ELECTRIC_DEFROSTER_ON
    static final int SEAT_HEAT = 356517131, SEAT_VENT = 356517139; // HVAC_SEAT_TEMPERATURE / _VENTILATION
    static final int SEAT_DRIVER = 1, SEAT_PASSENGER = 4, SEAT_MIN = 1, SEAT_MAX = 3, SEAT_DEFAULT = 2;
    // Body
    static final int WINDOW = 591405227;                          // Coolray window/roof position, 0..100 open
    static final int W_FL = 16, W_FR = 64, W_RL = 256, W_RR = 1024, ROOF = 65536, SHADE = 131072;
    static final int W_STEP = 4, W_MIN = 12, W_MAX = 88, ROOF_MIN = 12, ROOF_MAX = 88, SHADE_MIN = 16, SHADE_MAX = 88;
    static final int TRUNK = 554768640, TRUNK_OPEN = 1, TRUNK_CLOSE = 0;
    static final int FUEL_DOOR = 287310600;                        // FUEL_DOOR_OPEN
    // Lights and screen
    static final int LIGHTS = 557871126, HEADLIGHTS_ON = 3, PARKING_ON = 1, LIGHTS_OFF = 0;
    static final int FOG = 289410578;
    static final int INTERIOR = 356519684;
    static final int[] INTERIOR_AREAS = {1, 2, 4, 16, 64};
    static final int BRIGHT = 687997952, BRIGHT_AREA = 2, BRIGHT_MAX = 150, BRIGHT_STEP = 20;
    static final int BRIGHT_MIN = 15;   // ~10 %: never black out the screen the camera uses
    static final int AUTO_BRIGHT = 555775150;
    static final float PARKED_KMH = 5f;

    private final Vehicle car;
    private final Apps apps;

    public CarControl(Vehicle car, Apps apps) {
        this.car = car;
        this.apps = apps;
    }

    public Result run(Command c) {
        if (c.intent == null) return Result.NOT_UNDERSTOOD;
        Log.i(TAG, "run " + c);
        switch (c.intent) {
            case "ac_control": return ac(c);
            case "change_ac_temp": return temperature(c);
            case "change_fan_speed": return fan(c);
            case "seat_heat": return seatClimate(c, false);
            case "seat_ventilation": return seatClimate(c, true);
            case "window_control": return windows(c);
            case "trunk_control": return trunk(c);
            case "fuel_door_open": return fuelDoor();
            case "exterior_light_control": return exteriorLights(c);
            case "light_control": return interiorLight(c);
            case "screen_brightness": return brightness(c);
            case "open_app": return apps.open(c);
            case "media_control": return apps.media(c);
            // no massage seats and drive mode is read-only on this car (docs/DRIVE-MODE.md);
            // spoken replies are not in v1
            case "seat_massage":
            case "drive_mode":
            case "play_text":
                return Result.NOT_AVAILABLE;
            default:
                return Result.NOT_UNDERSTOOD;
        }
    }

    private static Result ok(boolean b) { return b ? Result.OK : Result.FAILED; }

    // ---- climate ------------------------------------------------------------------

    private boolean acOn(boolean auto) {
        return car.setBool(AC_ON, AC_ON_AREA, true)
                && (!auto || car.setBool(AUTO_ON, AUTO_ON_AREA, true))
                && car.setBool(POWER_ON, POWER_ON_AREA, true);
    }

    private boolean acOff() {
        return car.setBool(AC_ON, AC_ON_AREA, false)
                && car.setBool(AUTO_ON, AUTO_ON_AREA, false)
                && car.setBool(POWER_ON, POWER_ON_AREA, false);
    }

    private Result ac(Command c) {
        if ("set".equals(c.action())) return ok(acOn(true));
        if ("unset".equals(c.action())) return ok(acOff());
        return Result.NOT_UNDERSTOOD;
    }

    private Result temperature(Command c) {
        String a = c.action();
        Double v = c.value();
        String u = c.unit();
        if ("unset".equals(a)) return ok(acOff());
        // a setpoint-sized number is a target even after 'warmer': 'راني بردان دير 25'
        boolean setpoint = v != null && v >= 15 && v <= 30 && !"percent".equals(u);
        if (("increase".equals(a) || "decrease".equals(a)) && !setpoint) {
            Float cur = car.getFloat(TEMP, TEMP_AREA);
            if (cur == null || cur < 0) return Result.FAILED;
            float d = TEMP_STEP;
            if (v != null && "percent".equals(u)) d = half((TEMP_MAX - TEMP_MIN) * v.floatValue() / 100f);
            else if (v != null) d = v.floatValue();
            return ok(setTemp("increase".equals(a) ? cur + d : cur - d));
        }
        if (setpoint) return ok(setTemp(v.floatValue()));
        if (v != null && "percent".equals(u)) {
            if (v == 1) return ok(setTemp(TEMP_MIN));
            if (v == 50) return ok(setTemp(half((TEMP_MIN + TEMP_MAX) / 2f)));
            if (v == 100) return ok(setTemp(TEMP_MAX));
        }
        return Result.NOT_UNDERSTOOD;
    }

    private static float half(float f) { return Math.round(f * 2f) / 2f; }

    private boolean setTemp(float t) {
        if (!acOn(false)) return false;
        t = Math.max(TEMP_MIN, Math.min(TEMP_MAX, half(t)));
        return car.setFloat(TEMP, TEMP_AREA, t);
    }

    private Result fan(Command c) {
        Set<Integer> dirs = new LinkedHashSet<>();
        if (c.flag("dir_face")) dirs.add(DIR_FACE);
        if (c.flag("dir_feet")) dirs.add(DIR_FEET);
        if (c.flag("dir_windscreen")) dirs.add(DIR_WINDSCREEN);
        if (c.flag("dir_all")) { dirs.clear(); dirs.add(DIR_ALL); }
        if (!dirs.isEmpty()) {
            fanSet(c, false);
            int d = 0;
            if (dirs.size() > 1 || c.flag("dir_combine")) for (int x : dirs) d |= x;
            else d = dirs.iterator().next();
            return ok(car.setInt(FAN_DIR, FAN_DIR_AREA, d));
        }
        String a = c.action();
        if ("increase".equals(a) || "decrease".equals(a)) return fanChange(c, "increase".equals(a));
        if ("unset".equals(a)) return ok(acOff());
        return fanSet(c, true);
    }

    private Result fanSet(Command c, boolean autoIfNoValue) {
        Double v = c.value();
        if (v != null && "number".equals(c.unit())) return ok(setFan(v.intValue()));
        if (v != null && "percent".equals(c.unit())) {
            if (v == 1) return ok(setFan(FAN_MIN));
            if (v == 50) return ok(setFan((FAN_MIN + FAN_MAX) / 2));
            if (v == 100) return ok(setFan(FAN_MAX));
        }
        if (autoIfNoValue) return ok(acOn(true));
        return Result.NOT_UNDERSTOOD;
    }

    private Result fanChange(Command c, boolean up) {
        Integer cur = car.getInt(FAN, FAN_AREA);
        if (cur == null || cur < 0) return Result.FAILED;
        Double v = c.value();
        if (v != null && "percent".equals(c.unit()) && v == 100) return ok(setFan(up ? FAN_MAX : FAN_MIN));
        int d = v != null && "number".equals(c.unit()) ? v.intValue() : 1;
        return ok(setFan(up ? cur + d : cur - d));
    }

    private boolean setFan(int s) {
        if (!acOn(false)) return false;
        return car.setInt(FAN, FAN_AREA, Math.max(FAN_MIN, Math.min(FAN_MAX, s)));
    }

    private Result seatClimate(Command c, boolean vent) {
        String a = c.action();
        if (c.flag("glass")) return ok(car.setBool(WINDOW_HEAT, WINDOW_HEAT_AREA, !"unset".equals(a)));
        int prop = vent ? SEAT_VENT : SEAT_HEAT;
        int[] seats = seats(c);
        boolean ok = true;
        if ("unset".equals(a)) {
            for (int s : seats) ok &= car.setInt(prop, s, 0);
            return ok(ok);
        }
        if ("increase".equals(a) || "decrease".equals(a)) {
            boolean up = "increase".equals(a);
            boolean full = c.value() != null && "percent".equals(c.unit()) && c.value() == 100;
            for (int s : seats) {
                Integer cur = car.getInt(prop, s);
                if (cur == null || cur < 0) { ok = false; continue; }
                int target = full ? (up ? SEAT_MAX : SEAT_MIN) : cur + (up ? 1 : -1);
                ok &= car.setInt(prop, s, clampSeat(target));
            }
            return ok(ok);
        }
        int level = SEAT_DEFAULT;
        Double v = c.value();
        if (v != null && "percent".equals(c.unit())) level = v == 1 ? SEAT_MIN : v == 100 ? SEAT_MAX : SEAT_DEFAULT;
        else if (v != null && "number".equals(c.unit())) level = v.intValue();
        for (int s : seats) ok &= car.setInt(prop, s, clampSeat(level));
        return ok(ok);
    }

    private static int clampSeat(int l) { return Math.max(SEAT_MIN, Math.min(SEAT_MAX, l)); }

    private static int[] seats(Command c) {
        String dir = c.str("direction");
        if (c.flag("all_seats") || "both".equals(dir)) return new int[]{SEAT_DRIVER, SEAT_PASSENGER};
        if ("right".equals(dir)) return new int[]{SEAT_PASSENGER};
        return new int[]{SEAT_DRIVER};
    }

    // ---- windows, roof, shade -----------------------------------------------------

    private Result windows(Command c) {
        boolean aBit = c.flag("abit");
        String a = c.action();
        int req = c.value() == null ? 100 : (int) Math.round(c.value());
        if (!"set".equals(a) && !"unset".equals(a)) return Result.NOT_UNDERSTOOD;
        boolean close = "unset".equals(a);
        if (c.flag("curtain")) return ok(car.setInt(WINDOW, SHADE, position(req, close, SHADE_MIN, SHADE_MAX, aBit)));
        if (c.flag("sunroof")) {
            if (close) return ok(car.setInt(WINDOW, ROOF, position(req, true, ROOF_MIN, ROOF_MAX, aBit)));
            int roof = position(req, false, ROOF_MIN, ROOF_MAX, aBit);
            int shade = position(Math.min(roof + W_STEP, 100), false, SHADE_MIN, SHADE_MAX, aBit);
            Integer curShade = car.getInt(WINDOW, SHADE);
            boolean ok = car.setInt(WINDOW, ROOF, roof);
            if (curShade == null || curShade < shade) ok &= car.setInt(WINDOW, SHADE, shade);   // the roof needs the shade open
            return ok(ok);
        }
        boolean ok = true;
        for (int area : windowAreas(c)) ok &= car.setInt(WINDOW, area, position(req, close, W_MIN, W_MAX, aBit));
        return ok(ok);
    }

    /** Russian calculateFinalValue: 0..100 open, steps of 4, the motor's usable band in between. */
    static int position(int requested, boolean close, int min, int max, boolean aBit) {
        if (aBit) requested = min;
        else requested = Math.max(0, Math.min(100, requested));
        if (close) requested = 100 - requested;
        int v = requested - requested % W_STEP;
        if (v == 0) return 0;
        if (v == 100) return 100;
        if (v < min) return min % W_STEP == 0 ? min : min + (W_STEP - min % W_STEP);
        return v > max ? max - max % W_STEP : v;
    }

    private static Set<Integer> windowAreas(Command c) {
        boolean plural = c.flag("plural");
        String dir = c.str("direction"), pos = c.str("position");
        if (dir == null) dir = plural ? "both" : "left";
        if (pos == null) pos = plural ? "both" : "front";
        Set<Integer> s = new LinkedHashSet<>();
        boolean left = !"right".equals(dir), right = !"left".equals(dir);
        boolean front = !"rear".equals(pos), rear = !"front".equals(pos);
        if (front && left) s.add(W_FL);
        if (front && right) s.add(W_FR);
        if (rear && left) s.add(W_RL);
        if (rear && right) s.add(W_RR);
        return s;
    }

    // ---- body ---------------------------------------------------------------------

    private Result trunk(Command c) {
        if ("set".equals(c.action())) {
            if (!car.slowerThan(PARKED_KMH)) return Result.BLOCKED_MOVING;
            return ok(car.setInt(TRUNK, 0, TRUNK_OPEN));
        }
        if ("unset".equals(c.action())) return ok(car.setInt(TRUNK, 0, TRUNK_CLOSE));
        return Result.NOT_UNDERSTOOD;
    }

    private Result fuelDoor() {
        if (Boolean.TRUE.equals(car.getBool(FUEL_DOOR, 0))) return Result.OK;
        return ok(car.setBool(FUEL_DOOR, 0, true));
    }

    // ---- lights and screen --------------------------------------------------------

    private Result exteriorLights(Command c) {
        int prop, on;
        // the most specific light first: 'شغل الضو تاع الضباب' names ضو too (headlights), but
        // means the fog lights; checked the other way round it switched the headlights
        if (c.flag("fog")) { prop = FOG; on = 1; }
        else if (c.flag("parking")) { prop = LIGHTS; on = PARKING_ON; }
        else if (c.flag("headlights")) { prop = LIGHTS; on = HEADLIGHTS_ON; }
        else return Result.NOT_UNDERSTOOD;
        if ("set".equals(c.action())) return ok(car.setInt(prop, 0, on));
        if ("unset".equals(c.action())) {
            if (prop == LIGHTS && !car.slowerThan(PARKED_KMH)) return Result.BLOCKED_MOVING;
            return ok(car.setInt(prop, 0, LIGHTS_OFF));
        }
        return Result.NOT_UNDERSTOOD;
    }

    private Result interiorLight(Command c) {
        String a = c.action();
        if (!"set".equals(a) && !"unset".equals(a)) return Result.NOT_UNDERSTOOD;
        boolean any = false;
        for (int area : INTERIOR_AREAS) any |= car.setInt(INTERIOR, area, "set".equals(a) ? 1 : 0);
        return ok(any);
    }

    private Result brightness(Command c) {
        if (c.flag("auto")) return ok(car.setBool(AUTO_BRIGHT, 0, true));
        String a = c.action();
        Double v = c.value();
        if ("increase".equals(a) || "decrease".equals(a)) {
            Integer cur = car.getInt(BRIGHT, BRIGHT_AREA);
            if (cur == null || cur < 0) return Result.FAILED;
            int step = v == null ? BRIGHT_STEP : v == 1 ? BRIGHT_MAX : Math.max(1, (int) (v * BRIGHT_MAX / 100));
            return ok(setBrightness("increase".equals(a) ? cur + step : cur - step));
        }
        if ("unset".equals(a)) return ok(setBrightness(BRIGHT_MIN));
        if (v != null) return ok(setBrightness((int) (v * BRIGHT_MAX / 100)));
        return Result.NOT_UNDERSTOOD;
    }

    private boolean setBrightness(int b) {
        return car.setInt(BRIGHT, BRIGHT_AREA, Math.max(BRIGHT_MIN, Math.min(BRIGHT_MAX, b)));
    }
}
