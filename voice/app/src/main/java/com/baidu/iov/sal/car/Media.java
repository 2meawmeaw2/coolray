package com.baidu.iov.sal.car;

import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.util.Log;

import com.baidu.iov.sal.nlu.Command;

import java.util.List;

/**
 * Play / pause / next / previous on whatever is playing (Spotify, YouTube Music, Bluetooth,
 * the car's own player), and "start playing" after a music app is opened by voice.
 * getActiveSessions(null) needs MEDIA_CONTENT_CONTROL, which the system uid has.
 */
public final class Media {
    private static final String TAG = "VoiceMedia";
    private static final long AUTOPLAY_WAIT_MS = 10_000;

    private final Context ctx;
    private final MediaSessionManager sessions;

    public Media(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.sessions = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
    }

    /** Playing session first, then the most recently active one (the list is newest first). */
    MediaController current() {
        List<MediaController> all = active();
        for (MediaController c : all) {
            PlaybackState s = c.getPlaybackState();
            if (s != null && s.getState() == PlaybackState.STATE_PLAYING) return c;
        }
        return all.isEmpty() ? null : all.get(0);
    }

    private List<MediaController> active() {
        try {
            return sessions.getActiveSessions(null);
        } catch (SecurityException e) {
            Log.w(TAG, "no media session access: " + e);
            return java.util.Collections.emptyList();
        }
    }

    /** media_control. Returns NOT_AVAILABLE for "play" when nothing can play, so the caller can open an app. */
    CarControl.Result control(Command c) {
        MediaController mc = current();
        if (mc == null) return CarControl.Result.NOT_AVAILABLE;
        MediaController.TransportControls t = mc.getTransportControls();
        Log.i(TAG, "control " + mc.getPackageName() + " " + c.entities);
        if (c.flag("next")) t.skipToNext();
        else if (c.flag("previous")) t.skipToPrevious();
        else if (c.flag("pause") || "unset".equals(c.action())) t.pause();
        else t.play();
        return CarControl.Result.OK;
    }

    /** After launching a music app: wait for its session, then press play if it is not playing. */
    void autoplay(String pkg) {
        new Thread(() -> {
            long until = SystemClock.uptimeMillis() + AUTOPLAY_WAIT_MS;
            while (SystemClock.uptimeMillis() < until) {
                for (MediaController c : active()) {
                    if (!pkg.equals(c.getPackageName())) continue;
                    PlaybackState s = c.getPlaybackState();
                    if (s != null && s.getState() == PlaybackState.STATE_PLAYING) return;
                    SystemClock.sleep(500);          // let the app finish restoring its queue
                    c.getTransportControls().play();
                    Log.i(TAG, "autoplay " + pkg);
                    return;
                }
                SystemClock.sleep(200);
            }
            Log.i(TAG, "autoplay: no session from " + pkg);
        }, "voice-autoplay").start();
    }
}
