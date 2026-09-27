package com.coolray.cockpit;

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
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps the placed launcher cards live. One VehicleSource feeds every card and
 * polls only while the screen is on. A card is pushed when what it shows changes,
 * at most every Card.minIntervalMs. Read only, like the panel.
 *
 * Foreground, so Android 9 keeps it alive while a card is on the row. It stops
 * 30 s after the last card leaves: Flyme deletes and re-binds every card at each
 * day/night switch, and the grace period rides that out. No reading survives a
 * restart, so a card always starts on dashes. If polling stalls for 2 s the cards
 * go back to dashes rather than keep a stale number.
 *
 * `adb shell dumpsys activity service com.coolray.cockpit/.CardService`
 */
public final class CardService extends Service {
    private static final String TAG = "CockpitCards";
    private static final String CHANNEL = "cards";
    private static final long WATCHDOG_MS = 1000, STALE_MS = 2000, GRACE_MS = 30000;

    /** What the cards show now. CardWidget.onUpdate gives it to a newly bound card. */
    static volatile VehicleSource.Snapshot shown = VehicleSource.Snapshot.EMPTY;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private VehicleSource source;
    private long lastSnapshot, absentSince;
    private final List<Cards.Card> placed = new ArrayList<>();
    private final Map<Cards.Card, String> pushedKey = new HashMap<>();
    private final Map<Cards.Card, Long> pushedAt = new HashMap<>();

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { syncSource(); }
    };

    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            long now = SystemClock.elapsedRealtime();
            refreshPlaced();
            if (!placed.isEmpty()) absentSince = 0;
            else {
                if (absentSince == 0) absentSince = now;
                if (now - absentSince >= GRACE_MS) {
                    Log.i(TAG, "no card on the launcher, stopping");
                    stopSelf();
                    return;
                }
            }
            if (source != null && now - lastSnapshot > STALE_MS && shown != VehicleSource.Snapshot.EMPTY) {
                Log.w(TAG, "no reading for " + (now - lastSnapshot) + " ms, showing dashes");
                show(VehicleSource.Snapshot.EMPTY);
            }
            handler.postDelayed(this, WATCHDOG_MS);
        }
    };

    static void start(Context c) {
        c.startForegroundService(new Intent(c, CardService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        startForeground(1, notification());
        shown = VehicleSource.Snapshot.EMPTY;
        refreshPlaced();
        pushAll(true);
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(screen, f);
        syncSource();
        handler.postDelayed(watchdog, WATCHDOG_MS);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        // Every startForegroundService() must be answered with startForeground().
        startForeground(1, notification());
        // A card was just bound (new ids): push everything again at the next reading.
        refreshPlaced();
        pushedKey.clear();
        syncSource();
        return START_STICKY;
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        // day/night or language: the pushed colours and words are stale
        pushAll(true);
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        unregisterReceiver(screen);
        if (source != null) { source.close(); source = null; }
        show(VehicleSource.Snapshot.EMPTY);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    /** Polls only while the screen is on; the cards show dashes while it is off. */
    private void syncSource() {
        if (getSystemService(PowerManager.class).isInteractive()) {
            if (source == null) {
                lastSnapshot = SystemClock.elapsedRealtime();
                source = new VehicleSource(this, s -> {
                    lastSnapshot = SystemClock.elapsedRealtime();
                    show(s);
                });
            }
        } else if (source != null) {
            source.close();
            source = null;
            show(VehicleSource.Snapshot.EMPTY);
        }
    }

    private void show(VehicleSource.Snapshot s) {
        shown = s;
        pushAll(s == VehicleSource.Snapshot.EMPTY);
    }

    private void refreshPlaced() {
        placed.clear();
        for (Cards.Card c : Cards.ALL) if (Cards.placed(this, c)) placed.add(c);
    }

    private void pushAll(boolean force) {
        long now = SystemClock.elapsedRealtime();
        VehicleSource.Snapshot s = shown;
        for (Cards.Card card : placed) {
            Long at = pushedAt.get(card);
            if (!force && at != null && now - at < card.minIntervalMs) continue;   // next reading retries
            Cards.Out o = Cards.render(this, card, s);
            String key = o.key();
            if (!force && key.equals(pushedKey.get(card))) continue;
            Cards.push(this, card, o);
            pushedKey.put(card, key);
            pushedAt.put(card, now);
        }
    }

    @Override protected void dump(FileDescriptor fd, PrintWriter pw, String[] args) {
        VehicleSource.Snapshot s = shown;
        long age = lastSnapshot == 0 ? -1 : SystemClock.elapsedRealtime() - lastSnapshot;
        pw.println("reading=" + (source != null) + " connected=" + s.connected + " sampleAgeMs=" + age);
        for (Cards.Card c : Cards.ALL) {
            boolean on = placed.contains(c);
            pw.println((on ? "placed  " : "        ") + c.name);
            if (on) for (String line : Cards.render(this, c, s).key().split("\n")) {
                // "id=text" -> "text"; ids are resource numbers, the text is what the card shows
                int eq = line.indexOf('=');
                if (eq > 0) pw.println("          " + line.substring(eq + 1));
            }
        }
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, getString(R.string.notif_channel),
                NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(getString(R.string.notif_title))
                .setOngoing(true)
                .build();
    }
}
