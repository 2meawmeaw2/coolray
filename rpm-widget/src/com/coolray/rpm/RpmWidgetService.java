package com.coolray.rpm;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.util.Objects;

/** Keeps a placed widget live, including after rebinds and boot. Reads only. */
public final class RpmWidgetService extends Service {
    private final Handler handler = new Handler();
    private RpmSource source;
    private long lastSample, absentSince;
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { syncSource(); }
    };
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            long now = SystemClock.elapsedRealtime();
            if (RpmWidget.isPlaced(RpmWidgetService.this)) absentSince = 0;
            else {
                if (absentSince == 0) absentSince = now;
                // Flyme deletes/rebinds the same providers on theme changes.
                if (now - absentSince >= 30000) { stopSelf(); return; }
            }
            if (now - lastSample > 2000) show(null);
            handler.postDelayed(this, 1000);
        }
    };
    static void start(Context context) { context.startForegroundService(new Intent(context, RpmWidgetService.class)); }
    @Override public void onCreate() {
        super.onCreate();
        startForeground(1, notification());
        RpmWidget.rpm = null;
        RpmWidget.push(this);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(screen, filter);
        syncSource();
        handler.post(watchdog);
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, notification());
        syncSource();
        return START_STICKY;
    }
    private void syncSource() {
        if (getSystemService(PowerManager.class).isInteractive()) {
            if (source == null) source = new RpmSource(this, value -> {
                lastSample = SystemClock.elapsedRealtime();
                show(value);
            });
        } else {
            if (source != null) { source.close(); source = null; }
            show(null);
        }
    }
    private void show(Integer value) {
        if (Objects.equals(RpmWidget.rpm, value)) return;
        RpmWidget.rpm = value;
        RpmWidget.push(this);
    }
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        RpmWidget.push(this);
    }
    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        unregisterReceiver(screen);
        if (source != null) { source.close(); source = null; }
        show(null);
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override protected void dump(FileDescriptor fd, PrintWriter out, String[] args) {
        out.println("placed=" + RpmWidget.isPlaced(this));
        out.println("reading=" + (source != null));
        out.println("rpm=" + RpmWidget.rpm);
        out.println("sampleAgeMs=" + (lastSample == 0 ? -1 : SystemClock.elapsedRealtime() - lastSample));
    }
    private Notification notification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel("rpm", getString(R.string.notification_channel), NotificationManager.IMPORTANCE_MIN);
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
        return new Notification.Builder(this, "rpm").setSmallIcon(R.drawable.ic_rpm)
                .setContentTitle(getString(R.string.notification_title)).setOngoing(true).build();
    }
}
