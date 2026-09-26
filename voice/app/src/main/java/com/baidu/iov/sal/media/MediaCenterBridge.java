package com.baidu.iov.sal.media;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.List;

import ecarx.xsf.mediacenter.MediaCenterSvc;
import ecarx.xsf.mediacenter.MusicClient;
import ecarx.xsf.mediacenter.PlaybackInfo;

/**
 * Relays third-party players (Spotify, YouTube Music, Anghami, …) into the car's ECARX
 * MediaCenterService, so they show on the car's media card and answer its media keys. The car's
 * own players (Bluetooth, radio/USB, Flyme music) talk to the media center themselves and win.
 * Port of the Russian app's MediaCenterBridge + MediaSessionCoordinator + MetadataAdapter;
 * everything runs on one handler thread.
 */
public final class MediaCenterBridge implements MusicClient.Controls {
    private static final String TAG = "VoiceMediaRelay";
    private static final String SERVICE_PKG = "ecarx.xsf.mediacenter";
    private static final String SERVICE_CLS = "ecarx.xsf.mediacenter.MediaCenterService";
    private static final String SERVICE_ACTION = "ecarx.xsf.MEDIA_CENTER_SERVICE";
    private static final String BLUETOOTH = "com.android.bluetooth";
    private static final String[] NATIVE = {BLUETOOTH, "com.ecarx.mediacenter", "com.flyme", "ecarx."};
    private static final long POLL_MS = 1000, PROGRESS_MS = 1000, BT_COOLDOWN_MS = 5000, SEEK_MS = 10_000;

    private final Context ctx;
    private final MusicClient client = new MusicClient(this);
    private HandlerThread thread;
    private Handler h;
    private MediaSessionManager sessions;
    private boolean bound;

    // handler thread only
    private MediaCenterSvc svc;
    private IBinder token;
    private MediaController current;
    private MediaController.Callback callback;
    private long nativeSeenAt;
    private String nativePkg;
    private String btPkg;
    private long btLastPos = -1;
    private int lastStatus = -1;

    private volatile PlaybackInfo info;

    public MediaCenterBridge(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    public void start() {
        thread = new HandlerThread("media-relay");
        thread.start();
        h = new Handler(thread.getLooper());
        sessions = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
        Intent i = new Intent(SERVICE_ACTION).setComponent(new ComponentName(SERVICE_PKG, SERVICE_CLS));
        try {
            bound = ctx.bindService(i, conn, Context.BIND_AUTO_CREATE);
            if (!bound) Log.w(TAG, "media center service not found; relay off");
        } catch (Exception e) {
            Log.w(TAG, "bind: " + e);
        }
        h.post(this::cleanOldArt);
        h.post(poll);
    }

    public void stop() {
        if (h == null) return;
        h.removeCallbacksAndMessages(null);
        h.post(() -> {
            release(true);
            svc = null;
        });
        if (bound) {
            try { ctx.unbindService(conn); } catch (Exception ignored) {}
            bound = false;
        }
        thread.quitSafely();
    }

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {
            Log.i(TAG, "media center connected");
            h.post(() -> svc = new MediaCenterSvc(b));
        }

        @Override public void onServiceDisconnected(ComponentName n) {
            Log.i(TAG, "media center disconnected");
            h.post(() -> {
                svc = null;
                token = null;
                release(false);
            });
        }
    };

    // ---- choosing the session to relay --------------------------------------------

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            try {
                if (svc != null) pollOnce();
            } catch (Exception e) {
                Log.w(TAG, "poll: " + e);
            }
            h.postDelayed(this, POLL_MS);
        }
    };

    private void pollOnce() {
        List<MediaController> all;
        try {
            all = sessions.getActiveSessions(null);
        } catch (SecurityException e) {
            Log.w(TAG, "no media session access: " + e);
            return;
        }
        if (all.isEmpty()) { release(true); return; }
        long now = SystemClock.elapsedRealtime();
        boolean btCooldown = BLUETOOTH.equals(nativePkg) && now - nativeSeenAt < BT_COOLDOWN_MS;
        if (!btCooldown) {
            for (MediaController c : all) {
                if (isNative(c) && playing(c)) {
                    nativeSeenAt = now;
                    nativePkg = c.getPackageName();
                    release(true);                          // the car's own player owns the card
                    return;
                }
            }
        }
        MediaController next = null;
        for (MediaController c : all) {
            if (!isNative(c) && playing(c)) { next = c; break; }
        }
        if (next != null) {
            if (current == null || !next.getPackageName().equals(current.getPackageName())) switchTo(next);
            else push();
        } else if (current != null && !stillActive(current, all)) {
            release(true);
        }
    }

    private boolean isNative(MediaController c) {
        String p = c.getPackageName();
        if (p == null || p.equals(ctx.getPackageName())) return true;
        for (String n : NATIVE) if (p.startsWith(n)) return true;
        return false;
    }

    private static boolean hasTrack(MediaController c) {
        MediaMetadata m = c.getMetadata();
        if (m == null) return false;
        String t = m.getString(MediaMetadata.METADATA_KEY_TITLE), a = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        return (t != null && !t.isEmpty()) || (a != null && !a.isEmpty());
    }

    private static boolean playingState(int s) {
        return s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING;
    }

    private boolean playing(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        if (s == null || !playingState(s.getState()) || !hasTrack(c)) return false;
        if (!isNative(c)) return true;
        if (!BLUETOOTH.equals(c.getPackageName())) {
            return SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime() < 1500 && s.getPosition() > 0;
        }
        // Bluetooth sessions report PLAYING while paused; trust only a moving position
        long pos = s.getPosition();
        boolean moved = c.getPackageName().equals(btPkg) && Math.abs(pos - btLastPos) >= 500;
        btPkg = c.getPackageName();
        btLastPos = pos;
        return moved;
    }

    private static boolean stillActive(MediaController c, List<MediaController> all) {
        PlaybackState s = c.getPlaybackState();
        if (s == null || !hasTrack(c)) return false;
        int st = s.getState();
        if (st == PlaybackState.STATE_NONE || st == PlaybackState.STATE_STOPPED || st == PlaybackState.STATE_ERROR) return false;
        for (MediaController a : all) if (c.getPackageName().equals(a.getPackageName())) return true;
        return false;
    }

    private void switchTo(MediaController c) {
        release(false);
        try {
            token = svc.registerInMusic(c.getPackageName(), client);
        } catch (Exception e) {
            Log.w(TAG, "register " + c.getPackageName() + ": " + e);
            return;
        }
        if (token == null) {
            Log.w(TAG, "media center refused " + c.getPackageName());
            return;
        }
        Log.i(TAG, "relaying " + c.getPackageName());
        current = c;
        callback = new MediaController.Callback() {
            @Override public void onMetadataChanged(MediaMetadata m) { push(); }

            @Override public void onPlaybackStateChanged(PlaybackState s) { push(); }

            @Override public void onSessionDestroyed() { release(true); }
        };
        c.registerCallback(callback, h);
        lastStatus = -1;
        push();
        h.removeCallbacks(progress);
        h.post(progress);
    }

    /** Stops relaying; `announce` tells the card that playback stopped first. */
    private void release(boolean announce) {
        h.removeCallbacks(progress);
        if (current != null && callback != null) current.unregisterCallback(callback);
        current = null;
        callback = null;
        if (token != null && svc != null) {
            try {
                if (announce) {
                    PlaybackInfo stopped = new PlaybackInfo();
                    stopped.playbackStatus = PlaybackInfo.STOPPED;
                    info = stopped;
                    svc.updatePlaybackState(token, stopped);
                }
                svc.unregister(token);
            } catch (Exception e) {
                Log.w(TAG, "release: " + e);
            }
        }
        token = null;
    }

    // ---- telling the car what plays -----------------------------------------------

    private void push() {
        if (current == null || token == null || svc == null || current.getMetadata() == null) return;
        PlaybackInfo p = toInfo(current);
        info = p;
        try {
            svc.requestPlay(token);
            svc.updatePlaybackState(token, p);
            svc.updateSourceType(token, p.sourceType);
            if (p.playbackStatus != lastStatus) Log.d(TAG, "status " + p.playbackStatus + " " + p.title);
            lastStatus = p.playbackStatus;
        } catch (Exception e) {
            Log.w(TAG, "push: " + e);
        }
    }

    private final Runnable progress = new Runnable() {
        @Override public void run() {
            MediaController c = current;
            if (c == null || token == null || svc == null) return;
            PlaybackState s = c.getPlaybackState();
            if (s != null && playingState(s.getState())) {
                try { svc.updateProgress(token, s.getPosition()); } catch (Exception e) { Log.w(TAG, "progress: " + e); }
            }
            h.postDelayed(this, PROGRESS_MS);
        }
    };

    private PlaybackInfo toInfo(MediaController c) {
        PlaybackInfo p = new PlaybackInfo();
        MediaMetadata m = c.getMetadata();
        PlaybackState s = c.getPlaybackState();
        if (m == null || s == null) return p;
        String pkg = c.getPackageName();
        p.packageName = pkg;
        p.appName = appLabel(pkg);
        p.iconUri = iconUri(pkg);
        int st = s.getState();
        p.playbackStatus = playingState(st) || st == PlaybackState.STATE_CONNECTING ? PlaybackInfo.PLAYING : PlaybackInfo.PAUSED;
        p.title = nz(m.getString(MediaMetadata.METADATA_KEY_TITLE));
        p.artist = nz(m.getString(MediaMetadata.METADATA_KEY_ARTIST));
        p.album = nz(m.getString(MediaMetadata.METADATA_KEY_ALBUM));
        p.duration = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (p.duration == -1) {                                  // live stream: show it as radio
            p.sourceType = PlaybackInfo.SOURCE_RADIO;
            p.radioStationName = nz(m.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION));
        }
        String desc = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION);
        if (desc != null && desc.endsWith(".lrc")) p.lyric = Uri.parse(desc);
        p.lyricContent = nz(m.getString("android.media.metadata.LYRICS"));
        p.lyricSentence = nz(m.getString("android.media.metadata.CURRENT_LYRIC"));
        p.artwork = artwork(m);
        p.launchIntent = c.getSessionActivity();
        p.playerIntent = c.getSessionActivity();
        return p;
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return pkg;
        }
    }

    private String iconUri(String pkg) {
        int icon = android.R.drawable.sym_def_app_icon;
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            if (ai.icon != 0) icon = ai.icon;
        } catch (Exception ignored) {}
        return "android.resource://" + pkg + "/" + icon;
    }

    /** Art URI from the player, or its bitmap saved where the media center can read it. */
    private Uri artwork(MediaMetadata m) {
        for (String k : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI}) {
            String u = m.getString(k);
            if (u != null) return Uri.parse(u);
        }
        for (String k : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART}) {
            Bitmap b = m.getBitmap(k);
            if (b != null) return cache(m, b);
        }
        return Uri.EMPTY;
    }

    private Uri cache(MediaMetadata m, Bitmap b) {
        File dir = new File(ctx.getExternalCacheDir(), "art");
        dir.mkdirs();
        String key = nz(m.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)) + nz(m.getString(MediaMetadata.METADATA_KEY_TITLE))
                + nz(m.getString(MediaMetadata.METADATA_KEY_ARTIST)) + nz(m.getString(MediaMetadata.METADATA_KEY_ALBUM));
        File f = new File(dir, "art_" + md5(key) + ".jpg");
        if (!f.exists()) {
            try (FileOutputStream out = new FileOutputStream(f)) {
                b.compress(Bitmap.CompressFormat.JPEG, 85, out);
                f.setReadable(true, false);
            } catch (Exception e) {
                Log.w(TAG, "art: " + e);
                return Uri.EMPTY;
            }
        }
        return Uri.fromFile(f);
    }

    private static String md5(String s) {
        try {
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("MD5").digest(s.getBytes("UTF-8"))) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) {
            return String.valueOf(s.hashCode());
        }
    }

    private void cleanOldArt() {
        File[] files = new File(ctx.getExternalCacheDir(), "art").listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - 24L * 3600 * 1000;
        for (File f : files) if (f.lastModified() < cutoff) f.delete();
    }

    // ---- the car's media keys (binder threads) ------------------------------------

    private MediaController.TransportControls transport() {
        MediaController c = current;
        return c == null ? null : c.getTransportControls();
    }

    @Override public void playPause() {
        MediaController c = current;
        if (c == null) return;
        PlaybackState s = c.getPlaybackState();
        if (s != null && playingState(s.getState())) c.getTransportControls().pause();
        else c.getTransportControls().play();
    }

    @Override public void next() {
        MediaController.TransportControls t = transport();
        if (t != null) t.skipToNext();
    }

    @Override public void previous() {
        MediaController.TransportControls t = transport();
        if (t != null) t.skipToPrevious();
    }

    @Override public void seek(boolean forward) {
        MediaController c = current;
        if (c == null || c.getPlaybackState() == null) return;
        long pos = c.getPlaybackState().getPosition() + (forward ? SEEK_MS : -SEEK_MS);
        c.getTransportControls().seekTo(Math.max(0, pos));
    }

    @Override public PlaybackInfo current() { return info; }
}
