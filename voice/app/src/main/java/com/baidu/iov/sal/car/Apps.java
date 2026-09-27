package com.baidu.iov.sal.car;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.util.Log;

import com.baidu.iov.sal.nlu.Command;
import com.baidu.iov.sal.nlu.Nlu;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** "open Spotify / YouTube / the map / settings", or any launcher app whose label is spoken. */
public final class Apps {
    private static final String TAG = "VoiceApps";

    /** Lexicon app key -> candidate packages, first installed wins. */
    private static final Map<String, String[]> PACKAGES = new HashMap<>();
    /** Apps that should start playing when opened by voice (not YouTube: that is video). */
    private static final String[] MUSIC_KEYS = {"spotify", "youtube_music", "car_music"};

    static {
        PACKAGES.put("spotify", new String[]{"com.spotify.music"});
        // the owner has Spotify and YouTube; "YouTube Music" falls back to YouTube
        PACKAGES.put("youtube_music", new String[]{"com.google.android.apps.youtube.music", "com.google.android.youtube"});
        PACKAGES.put("youtube", new String[]{"com.google.android.youtube", "app.revanced.android.youtube", "com.vanced.android.youtube"});
        PACKAGES.put("car_music", new String[]{"com.flyme.auto.music"});
        // The Russian app opened Yandex apps; in Algeria people use Waze / Google Maps, and the
        // Geely map (AutoNavi, China data) is the last resort.
        PACKAGES.put("nav", new String[]{"com.waze", "com.google.android.apps.maps", "com.geely.map"});
        PACKAGES.put("settings", new String[]{"com.flyme.auto.settings"});
    }

    private final Context ctx;
    private final Media media;

    public Apps(Context ctx, Media media) {
        this.ctx = ctx.getApplicationContext();
        this.media = media;
    }

    public CarControl.Result open(Command c) {
        String app = c.str("app");
        if (c.flag("pause") || "unset".equals(c.action())) {
            // 'حبس سبوتيفاي' pauses the music; 'close the settings / the map' goes to the home screen
            if (app == null || isMedia(app)) return media.control(c);
            return home() ? CarControl.Result.OK : CarControl.Result.FAILED;
        }
        if (app != null && open(app)) return CarControl.Result.OK;
        return byLabel(c.text) ? CarControl.Result.OK : CarControl.Result.NOT_AVAILABLE;
    }

    /** media_control: act on what is playing; "play" with nothing to resume opens a music app. */
    public CarControl.Result media(Command c) {
        CarControl.Result r = media.control(c);
        if (r != CarControl.Result.NOT_AVAILABLE || c.flag("pause") || c.flag("next") || c.flag("previous")) return r;
        for (String key : MUSIC_KEYS) if (open(key)) return CarControl.Result.OK;
        return CarControl.Result.NOT_AVAILABLE;
    }

    private static boolean isMedia(String key) {
        if ("youtube".equals(key)) return true;
        for (String m : MUSIC_KEYS) if (m.equals(key)) return true;
        return false;
    }

    private boolean home() {
        try {
            ctx.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception e) {
            Log.w(TAG, "home: " + e);
            return false;
        }
    }

    private boolean open(String key) {
        String[] pkgs = PACKAGES.get(key);
        if (pkgs == null) return false;
        for (String p : pkgs) {
            if (launch(p)) {
                for (String m : MUSIC_KEYS) if (m.equals(key)) media.autoplay(p);
                return true;
            }
        }
        return false;
    }

    private boolean launch(String pkg) {
        Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) return false;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(i);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "launch " + pkg + ": " + e);
            return false;
        }
    }

    /** Longest spoken word (4+ letters) that a launcher label contains. */
    private boolean byLabel(String text) {
        PackageManager pm = ctx.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> all = pm.queryIntentActivities(main, 0);
        String[] words = text.split(" ");
        java.util.Arrays.sort(words, (x, y) -> y.length() - x.length());
        for (String w : words) {
            if (w.length() < 4) continue;
            for (ResolveInfo ri : all) {
                String label = Nlu.normalize(String.valueOf(ri.loadLabel(pm)));
                if (label.contains(w) && !ri.activityInfo.packageName.equals(ctx.getPackageName())) {
                    return launch(ri.activityInfo.packageName);
                }
            }
        }
        return false;
    }
}
