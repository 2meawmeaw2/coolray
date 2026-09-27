package com.coolray.cockpit;

import android.car.Car;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.HashMap;
import java.util.Map;

/**
 * Read-only polling of Signals.PROBES while the screen is visible. No setters.
 * Same connection pattern as rpm-widget/RpmSource: a HandlerThread owns the Car,
 * reconnects after 10 s without a manager, and a failed read clears that value
 * instead of keeping the last one.
 */
final class VehicleSource {
    private static final String TAG = "Cockpit";
    private static final long TICK_MS = 200;
    private static final int SLOW_EVERY = 5;
    private static final long CONNECT_TIMEOUT_MS = 10000;

    /** One frame of raw values. Immutable once published. */
    static final class Snapshot implements Signals.Values {
        final boolean connected;
        /** From Demo, on a laptop emulator: the screens say so. Never on the car. */
        final boolean simulated;
        final Map<Long, Number> values;
        final Map<Long, String> errors, notes;
        Snapshot(boolean connected, Map<Long, Number> values, Map<Long, String> errors, Map<Long, String> notes) {
            this(connected, false, values, errors, notes);
        }
        Snapshot(boolean connected, boolean simulated, Map<Long, Number> values, Map<Long, String> errors,
                 Map<Long, String> notes) {
            this.connected = connected; this.simulated = simulated;
            this.values = values; this.errors = errors; this.notes = notes;
        }
        @Override public Number get(int prop, int area) { return values.get(key(prop, area)); }
        static final Snapshot EMPTY = new Snapshot(false, new HashMap<>(), new HashMap<>(), new HashMap<>());
    }

    interface Listener { void onSnapshot(Snapshot s); }

    static long key(int prop, int area) { return ((long) prop << 32) | (area & 0xffffffffL); }

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread(TAG);
    private final Handler worker;
    private volatile boolean closed;

    // worker thread only
    private Car car;
    private CarPropertyManager cpm;
    private long connectingAt;
    private int tickCount;
    private final Map<Long, Number> values = new HashMap<>();
    private final Map<Long, String> errors = new HashMap<>();
    private final Map<Long, String> notes = new HashMap<>();
    /** Per probe, the value class that worked, so a type miss costs one retry once. */
    private final Map<Long, Class<?>> types = new HashMap<>();

    VehicleSource(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        thread.start();
        worker = new Handler(thread.getLooper());
        worker.post(this::tick);
    }

    private void connect() {
        release();
        connectingAt = SystemClock.elapsedRealtime();
        try {
            final Car[] attempt = new Car[1];
            attempt[0] = Car.createCar(context, new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                    worker.post(() -> {
                        if (closed || car != attempt[0]) return;
                        try {
                            cpm = (CarPropertyManager) car.getCarManager(Car.PROPERTY_SERVICE);
                            Log.i(TAG, "connected to car service");
                        } catch (Throwable t) { Log.w(TAG, "no property manager: " + t); }
                    });
                }
                @Override public void onServiceDisconnected(ComponentName name) {
                    worker.post(() -> {
                        if (car != attempt[0]) return;
                        Log.i(TAG, "car service lost, reconnecting");
                        release();
                        connectingAt = 0;
                    });
                }
            });
            car = attempt[0];
            car.connect();
        } catch (Throwable t) { Log.w(TAG, "connect failed: " + t); }
    }

    private void tick() {
        if (closed) return;
        if (Demo.enabled(context)) {   // laptop emulator only; Demo refuses on the car
            final Snapshot s = Demo.snapshot(SystemClock.elapsedRealtime());
            main.post(() -> { if (!closed) listener.onSnapshot(s); });
            worker.postDelayed(this::tick, TICK_MS);
            return;
        }
        if (cpm == null) {
            values.clear();
            long now = SystemClock.elapsedRealtime();
            if (connectingAt == 0 || now - connectingAt >= CONNECT_TIMEOUT_MS) connect();
        } else {
            boolean slow = tickCount++ % SLOW_EVERY == 0;
            for (Signals.Probe p : Signals.PROBES) if (p.fast || slow) read(p.prop, p.area);
        }
        final Snapshot s = new Snapshot(cpm != null, new HashMap<>(values), new HashMap<>(errors), new HashMap<>(notes));
        main.post(() -> { if (!closed) listener.onSnapshot(s); });
        worker.postDelayed(this::tick, TICK_MS);
    }

    private void read(int prop, int area) {
        long k = key(prop, area);
        Class<?> type = types.get(k);
        if (type == null) type = classFor(prop);
        try {
            Number n = readAs(type, prop, area);
            if (n == null) values.remove(k); else values.put(k, n);
            types.put(k, type);
            errors.remove(k);
        } catch (IllegalArgumentException wrongType) {
            // The id's type bits and the value disagree on some vendor ids: flip once.
            Class<?> other = type == Float.class ? Integer.class : Float.class;
            try {
                Number n = readAs(other, prop, area);
                if (n == null) values.remove(k); else values.put(k, n);
                types.put(k, other);
                errors.remove(k);
            } catch (Throwable t) { fail(k, t); }
        } catch (Throwable t) { fail(k, t); }
    }

    private void fail(long k, Throwable t) {
        values.remove(k);
        if (!errors.containsKey(k)) Log.w(TAG, String.format("read 0x%08X/%d failed: %s", (int) (k >>> 32), (int) k, t));
        errors.put(k, t.getClass().getSimpleName() + ": " + t.getMessage());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Number readAs(Class type, int prop, int area) {
        CarPropertyValue v = cpm.getProperty(type, prop, area);
        long k = key(prop, area);
        if (v == null) { notes.put(k, "no value"); return null; }
        int status = -1;
        try { status = v.getStatus(); } catch (Throwable ignored) { /* older CarPropertyValue */ }
        Object o = v.getValue();
        notes.put(k, "status=" + status);
        // AOSP: 1 unavailable, 2 error. This VHAL tags live vendor values 3, so 3 is
        // not an error here (EMS rpm, coolant, drive mode all read with status 3).
        if (o == null || status == 1 || status == 2) return null;
        if (o instanceof Boolean) return ((Boolean) o) ? 1 : 0;
        return o instanceof Number ? (Number) o : null;
    }

    /** VehiclePropertyType bits of the id. */
    private static Class<?> classFor(int prop) {
        switch (prop & 0x00ff0000) {
            case 0x00600000: return Float.class;
            case 0x00200000: return Boolean.class;
            case 0x00500000: return Long.class;
            default:         return Integer.class;
        }
    }

    private void release() {
        cpm = null;
        Car old = car;
        car = null;
        if (old != null) try { old.disconnect(); } catch (Throwable ignored) {}
    }

    void close() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        worker.removeCallbacksAndMessages(null);
        worker.post(() -> { release(); thread.quitSafely(); });
    }
}
