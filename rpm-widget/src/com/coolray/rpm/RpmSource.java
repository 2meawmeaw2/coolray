package com.coolray.rpm;

import android.car.Car;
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

/** Read-only telemetry, scoped to the visible home-screen tile. No vehicle setters. */
final class RpmSource {
    private static final String TAG = "CoolrayRPM";
    private static final int RPM = 0x2140a609;
    private static final int VALIDITY = 0x2140a610;
    interface Listener { void onReading(Integer rpm); }
    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread(TAG);
    private final Handler worker;
    private volatile boolean closed;
    private Car car;
    private CarPropertyManager manager;
    private long connectingAt, lastLog;
    private int failures;

    RpmSource(Context context, Listener listener) {
        this.context = context;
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
                public void onServiceConnected(ComponentName name, IBinder binder) {
                    worker.post(() -> {
                        if (closed || car != attempt[0]) return;
                        try {
                            manager = (CarPropertyManager) car.getCarManager(Car.PROPERTY_SERVICE);
                            failures = 0;
                            Log.i(TAG, "Connected to car service");
                        } catch (Exception | LinkageError e) { Log.w(TAG, "Property manager unavailable", e); }
                    });
                }
                public void onServiceDisconnected(ComponentName name) {
                    worker.post(() -> {
                        if (car != attempt[0]) return;
                        release();
                        publish(null);
                        connectingAt = 0;
                    });
                }
            });
            car = attempt[0];
            car.connect();
        } catch (Exception | LinkageError e) { Log.w(TAG, "Connection failed", e); }
    }

    private void tick() {
        if (closed) return;
        long now = SystemClock.elapsedRealtime();
        if (manager == null) {
            publish(null);
            if (car == null && connectingAt == 0 || now - connectingAt >= 10000) connect();
        } else {
            try {
                int raw = manager.getIntProperty(RPM, 0);
                int validity = manager.getIntProperty(VALIDITY, 0);
                Integer rpm = RpmReading.decode(raw, validity);
                failures = 0;
                publish(rpm);
                if (now - lastLog >= 5000) {
                    Log.i(TAG, "raw=" + raw + " validity=" + validity + " rpm=" + rpm);
                    lastLog = now;
                }
            } catch (Exception | LinkageError e) {
                // Immediately blank a failed read; never retain a misleading last RPM.
                publish(null);
                if (failures++ == 0) Log.w(TAG, "RPM read failed", e);
                if (failures >= 8) { release(); connectingAt = now; }
            }
        }
        worker.postDelayed(this::tick, 250);
    }

    private void publish(Integer rpm) {
        main.post(() -> { if (!closed) listener.onReading(rpm); });
    }

    private void release() {
        manager = null;
        Car old = car;
        car = null;
        if (old != null) try { old.disconnect(); } catch (Exception ignored) {}
    }

    void close() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        worker.removeCallbacksAndMessages(null);
        worker.post(() -> { release(); thread.quitSafely(); });
    }
}
