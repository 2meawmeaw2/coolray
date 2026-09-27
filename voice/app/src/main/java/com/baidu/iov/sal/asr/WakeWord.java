package com.baidu.iov.sal.asr;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.KeywordSpotter;
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;

import java.io.File;

/**
 * "Geely": an always-on keyword spotter (sherpa-onnx, models/kws, voice/bakeoff/wake.py) that
 * starts a listening session like the steering-wheel button. It hands its recorder, still
 * recording, and the last second it heard to the session, so "Geely, شعل لاكليم" said in one
 * breath loses nothing to reopening the mic.
 * Android 9 lets one app record at a time, so it holds the mic only while nothing else needs
 * it: it lets go for a session (button or wake), for a phone call (audio mode not NORMAL), and
 * backs off when another app has the mic.
 */
public final class WakeWord {
    private static final String TAG = "VoiceWake";
    private static final int RATE = 16000;
    private static final int CHUNK = RATE / 10;            // 100 ms
    private static final int PREROLL = RATE;               // handed to the session: the words right after "Geely"
    private static final long BUSY_RETRY_MS = 5000;        // another app has the mic
    private static final long IDLE_POLL_MS = 500;

    public interface Listener {
        /** A recorder that is recording, now the listener's to release, and the last second heard (PCM 16-bit). */
        void onWake(AudioRecord rec, byte[] preroll);
    }

    private final KeywordSpotter kws;
    private final AudioManager audio;
    private final Listener listener;
    private final Object lock = new Object();
    private volatile boolean running = true;
    private volatile boolean paused;
    private boolean holding;                                // guarded by lock: the loop has the mic open
    private final Thread thread;

    public WakeWord(File dir, AudioManager audio, Listener listener) {
        OnlineTransducerModelConfig t = new OnlineTransducerModelConfig();
        t.setEncoder(new File(dir, "encoder.int8.onnx").getAbsolutePath());
        t.setDecoder(new File(dir, "decoder.onnx").getAbsolutePath());
        t.setJoiner(new File(dir, "joiner.int8.onnx").getAbsolutePath());
        OnlineModelConfig m = new OnlineModelConfig();
        m.setTransducer(t);
        m.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
        m.setNumThreads(1);
        KeywordSpotterConfig c = new KeywordSpotterConfig();
        FeatureConfig f = new FeatureConfig();
        f.setSampleRate(RATE);
        f.setFeatureDim(80);
        c.setFeatConfig(f);
        c.setModelConfig(m);
        c.setKeywordsFile(new File(dir, "keywords.txt").getAbsolutePath());   // thresholds per line (wake.py)
        c.setMaxActivePaths(4);
        kws = new KeywordSpotter(null, c);
        this.audio = audio;
        this.listener = listener;
        thread = new Thread(this::loop, "voice-wake");
        thread.start();
    }

    public static boolean available(File dir) { return new File(dir, "keywords.txt").isFile(); }

    /** Lets go of the mic (a session is about to open its own); returns once it is free. */
    public void pause() {
        paused = true;
        synchronized (lock) {
            long until = SystemClock.uptimeMillis() + 1000;
            while (holding && SystemClock.uptimeMillis() < until) {
                try { lock.wait(100); } catch (InterruptedException e) { return; }
            }
        }
    }

    /** After a session: listen for "Geely" again. */
    public void resume() { paused = false; }

    public void close() {
        running = false;
        paused = true;
        try { thread.join(1000); } catch (InterruptedException ignored) {}
        kws.release();
    }

    private boolean callOrPaused() {
        int mode = audio.getMode();
        return paused || (mode != AudioManager.MODE_NORMAL && mode != AudioManager.MODE_INVALID);
    }

    private void loop() {
        byte[] buf = new byte[CHUNK * 2];
        float[] f = new float[CHUNK];
        byte[] ring = new byte[PREROLL * 2];
        while (running) {
            if (callOrPaused()) { SystemClock.sleep(IDLE_POLL_MS); continue; }
            AudioRecord rec = open();
            if (rec == null) { SystemClock.sleep(BUSY_RETRY_MS); continue; }
            synchronized (lock) { holding = true; }
            OnlineStream s = kws.createStream("");
            int filled = 0;
            boolean woke = false;
            try {
                Log.i(TAG, "listening for the wake word");
                while (running && !callOrPaused()) {
                    int n = rec.read(buf, 0, buf.length);
                    if (n <= 0) { Log.w(TAG, "mic read " + n); SystemClock.sleep(BUSY_RETRY_MS); break; }
                    // the ring keeps the last second, oldest first
                    if (n >= ring.length) System.arraycopy(buf, n - ring.length, ring, 0, ring.length);
                    else {
                        System.arraycopy(ring, n, ring, 0, ring.length - n);
                        System.arraycopy(buf, 0, ring, ring.length - n, n);
                    }
                    filled = Math.min(ring.length, filled + n);
                    for (int i = 0; i < n / 2; i++) f[i] = (short) ((buf[2 * i] & 0xff) | (buf[2 * i + 1] << 8)) / 32768f;
                    s.acceptWaveform(n == buf.length ? f : java.util.Arrays.copyOf(f, n / 2), RATE);
                    while (kws.isReady(s)) {
                        kws.decode(s);
                        String k = kws.getResult(s).getKeyword();
                        if (!k.isEmpty()) { kws.reset(s); woke = true; }
                    }
                    if (woke) break;
                }
                if (woke) {
                    Log.i(TAG, "wake word");
                    paused = true;                       // until the session is over (resume)
                    byte[] pre = java.util.Arrays.copyOfRange(ring, ring.length - filled, ring.length);
                    AudioRecord handed = rec;
                    rec = null;                          // the session's now
                    listener.onWake(handed, pre);
                }
            } catch (Throwable t) {
                Log.e(TAG, "wake loop", t);
                SystemClock.sleep(BUSY_RETRY_MS);
            } finally {
                s.release();
                if (rec != null) {
                    try { rec.stop(); } catch (Exception ignored) {}
                    rec.release();
                }
                synchronized (lock) { holding = false; lock.notifyAll(); }
            }
        }
    }

    private AudioRecord open() {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 4, RATE * 2 * 4));
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) { rec.release(); return null; }
        try {
            rec.startRecording();
        } catch (IllegalStateException e) {
            rec.release();
            return null;
        }
        if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            Log.w(TAG, "the mic is busy (another app records); retrying in " + BUSY_RETRY_MS / 1000 + " s");
            rec.release();
            return null;
        }
        return rec;
    }
}
