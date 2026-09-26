package com.baidu.iov.sal;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;

/** Short chimes: start listening, success, refusal, nothing understood. */
final class Sounds {
    private final SoundPool pool;
    private final int start, stop, ok, fail;

    Sounds(Context ctx) {
        pool = new SoundPool.Builder().setMaxStreams(2).setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
        start = pool.load(ctx, R.raw.start, 1);
        stop = pool.load(ctx, R.raw.stop, 1);
        ok = pool.load(ctx, R.raw.ok, 1);
        fail = pool.load(ctx, R.raw.fail, 1);
    }

    void start() { play(start); }

    void stop() { play(stop); }

    void ok() { play(ok); }

    void fail() { play(fail); }

    private void play(int id) { pool.play(id, 0.8f, 0.8f, 1, 0, 1f); }
}
