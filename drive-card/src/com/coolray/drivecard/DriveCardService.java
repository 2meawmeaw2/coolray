package com.coolray.drivecard;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.car.Car;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.util.Objects;

/**
 * Reads gear and drive mode the way DriveMode (com.bjornfree.drivemode) does:
 * android.car CarPropertyManager, getIntProperty at area 0 plus change
 * callbacks. A 2 s re-read backs the callbacks up, because drive mode is an
 * adapt-layer id, not a declared VHAL property (docs/PROPERTY-MAP.md).
 *
 * Foreground, so Android 9 keeps it alive while a card is on the launcher.
 * It stops itself once no card has been placed for 30 s.
 */
public class DriveCardService extends Service {
    private static final String TAG = "DriveCard";

    /** CURRENT_GEAR. GEAR_SELECTION (0x11400400) reads 0 on this car. */
    static final int PROP_GEAR = 0x11400401;
    /** DM_FUNC_DRIVE_MODE_SELECT, read-only here (docs/DRIVE-MODE.md). */
    static final int PROP_MODE = 0x22010100;

    private static final long TICK_MS = 2000;
    private static final long CONNECT_TIMEOUT_MS = 10000;
    private static final int IDLE_TICKS_BEFORE_STOP = 15;
    private static final int FAILED_READS_BEFORE_RECONNECT = 5;
    private static final String CHANNEL = "card";

    private HandlerThread thread;
    private Handler handler;
    private final Runnable tick = this::tick;

    // handler thread only, except release() in onDestroy after the thread has ended
    private Car car;
    private volatile CarPropertyManager cpm;   // also read by dump(), on a binder thread
    private long connectStartedAt;
    private int failedReads, idleTicks;
    private boolean warnedGear, warnedMode;

    private final CarPropertyManager.CarPropertyEventCallback callback =
            new CarPropertyManager.CarPropertyEventCallback() {
                @Override public void onChangeEvent(CarPropertyValue value) { handler.post(DriveCardService.this::refresh); }
                @Override public void onErrorEvent(int propId, int areaId) {}
            };

    static void start(Context ctx) {
        ctx.startForegroundService(new Intent(ctx, DriveCardService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(1, notification());
        thread = new HandlerThread(TAG);
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(this::connect);
        handler.postDelayed(tick, TICK_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Every startForegroundService() must be answered with startForeground().
        startForeground(1, notification());
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        // Release here, before returning: a Car binding still open after onDestroy
        // is reported as a leaked ServiceConnection. Join first so the handler
        // thread is no longer touching car/cpm.
        handler.removeCallbacksAndMessages(null);
        thread.quitSafely();
        try { thread.join(500); } catch (InterruptedException ignored) {}
        release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void connect() {
        release();
        connectStartedAt = SystemClock.elapsedRealtime();
        try {
            car = Car.createCar(this, new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder b) {
                    handler.post(DriveCardService.this::onCarConnected);
                }
                @Override public void onServiceDisconnected(ComponentName n) {
                    Log.i(TAG, "car service lost, reconnecting");
                    handler.post(() -> { release(); connectStartedAt = 0; });
                }
            });
            car.connect();
        } catch (Throwable t) {
            Log.w(TAG, "connect failed: " + t);
        }
    }

    private void onCarConnected() {
        if (car == null) return;
        try {
            cpm = (CarPropertyManager) car.getCarManager(Car.PROPERTY_SERVICE);
        } catch (Throwable t) {
            Log.w(TAG, "no property manager: " + t);
        }
        if (cpm == null) return;   // tick() retries after CONNECT_TIMEOUT_MS
        failedReads = 0;
        for (int p : new int[] {PROP_GEAR, PROP_MODE}) {
            boolean ok;
            try { ok = cpm.registerCallback(callback, p, CarPropertyManager.SENSOR_RATE_ONCHANGE); }
            catch (Throwable t) { ok = false; }
            Log.i(TAG, String.format("0x%08X change events: %s", p, ok ? "on" : "off, re-read only"));
        }
        refresh();
    }

    private void release() {
        if (cpm != null) try { cpm.unregisterCallback(callback); } catch (Throwable ignored) {}
        cpm = null;
        if (car != null) try { car.disconnect(); } catch (Throwable ignored) {}
        car = null;
    }

    private void tick() {
        if (DriveCardWidget.isPlaced(this)) {
            idleTicks = 0;
        } else if (++idleTicks >= IDLE_TICKS_BEFORE_STOP) {
            Log.i(TAG, "no card on the launcher, stopping");
            stopSelf();
            return;
        }
        if (cpm != null) refresh();
        else if (SystemClock.elapsedRealtime() - connectStartedAt > CONNECT_TIMEOUT_MS) connect();
        handler.postDelayed(tick, TICK_MS);
    }

    private void refresh() {
        if (cpm == null) return;
        Integer g = read(PROP_GEAR), m = read(PROP_MODE);
        if (g == null && m == null) {
            if (++failedReads >= FAILED_READS_BEFORE_RECONNECT) {
                Log.i(TAG, "reads failing, reconnecting");
                release();
                connectStartedAt = 0;
            }
            return;
        }
        failedReads = 0;
        // One failed read keeps the last good value instead of blanking the card.
        if (g == null) g = DriveCardWidget.gear;
        if (m == null) m = DriveCardWidget.mode;
        if (Objects.equals(g, DriveCardWidget.gear) && Objects.equals(m, DriveCardWidget.mode)) return;
        DriveCardWidget.gear = g;
        DriveCardWidget.mode = m;
        Log.i(TAG, "gear=" + hex(g) + " mode=" + hex(m));
        DriveCardWidget.push(this);
    }

    private Integer read(int prop) {
        try {
            Integer v = cpm.getIntProperty(prop, 0);
            if (prop == PROP_GEAR) warnedGear = false; else warnedMode = false;
            return v;
        } catch (Throwable t) {
            boolean warned = prop == PROP_GEAR ? warnedGear : warnedMode;
            if (!warned) Log.w(TAG, String.format("read 0x%08X failed: %s", prop, t));
            if (prop == PROP_GEAR) warnedGear = true; else warnedMode = true;
            return null;
        }
    }

    /** adb shell dumpsys activity service com.coolray.drivecard (used by car.sh). */
    @Override
    protected void dump(FileDescriptor fd, PrintWriter pw, String[] args) {
        Integer g = DriveCardWidget.gear, m = DriveCardWidget.mode;
        pw.println("connected=" + (cpm != null));
        pw.println("placed=" + DriveCardWidget.isPlaced(this));
        pw.println("gear=" + hex(g) + " " + DriveCardWidget.gearText(g));
        pw.println("mode=" + hex(m) + " " + DriveCardWidget.modeText(this, m));
    }

    private static String hex(Integer v) {
        return v == null ? "null" : String.format("0x%X", v);
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL,
                getString(R.string.notif_channel), NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(getString(R.string.notif_title))
                .setOngoing(true)
                .build();
    }
}
