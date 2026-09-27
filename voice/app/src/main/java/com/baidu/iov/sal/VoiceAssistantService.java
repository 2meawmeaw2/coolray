package com.baidu.iov.sal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.baidu.iov.sal.asr.OmniEngine;
import com.baidu.iov.sal.asr.SpeechEngine;
import com.baidu.iov.sal.asr.VoskEngine;
import com.baidu.iov.sal.asr.WakeWord;
import com.baidu.iov.sal.car.Apps;
import com.baidu.iov.sal.car.CarControl;
import com.baidu.iov.sal.car.Media;
import com.baidu.iov.sal.car.Vehicle;
import com.baidu.iov.sal.media.MediaCenterBridge;
import com.baidu.iov.sal.nlu.Command;
import com.baidu.iov.sal.nlu.Nlu;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The steering-wheel voice button. The ECARX key broadcast toggles listening; recognized text
 * goes through the parser to CarControl. Flow and timeouts follow the Russian app this replaces.
 */
public final class VoiceAssistantService extends Service {
    private static final String TAG = "VoiceAssistant";
    static final String ACTION_ECARX_KEY = "ecarx.intent.action.ECARX_KEY_RVOICEASSIST_EVENT";
    /** Broadcast, adb only: starts/stops listening like the wheel button (car-voice.sh listen). */
    static final String ACTION_TOGGLE = "com.baidu.iov.sal.TOGGLE";
    /** Broadcast, adb only: runs --es text as a command, result in logcat (car-voice.sh run "…"). */
    static final String ACTION_RUN = "com.baidu.iov.sal.RUN";
    /** Broadcast, adb only: --ez on true|false switches the wake word (car-voice.sh wake on|off). */
    static final String ACTION_WAKE = "com.baidu.iov.sal.WAKE";
    private static final String CHANNEL = "voice";
    private static final int SAMPLE_RATE = 16000;
    private static final long TIMEOUT_MS = 7500;          // nothing said
    private static final long AFTER_SPEECH_MS = 5000;     // since the last partial result
    private static final long AFTER_SPEECH_REC_MS = 2500; // recording: the take ends once the speaker stops
    private static final long SKIP_CHIME_MS = 150;        // the start chime (0.12 s) is in the mic too; people answer it fast
    private static final long MAX_SESSION_MS = 15000;     // engine noise must not keep the mic open
    private static final int MIC_BUFFER = SAMPLE_RATE * 2 * 4;   // 4 s: nothing is lost while Omni decodes
    private static final int OMNI_THREADS = 4;            // fastest on the IHU624G (2, 6 and 8 were slower)

    static volatile VoiceAssistantService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable timeout = this::stopListening;

    private Vehicle vehicle;
    private CarControl control;
    private Overlay overlay;
    private Sounds sounds;
    private MediaCenterBridge media;
    private AudioManager audio;
    private AudioFocusRequest focus;

    private volatile String lang;
    private volatile Nlu nlu;
    private volatile SpeechEngine engine;
    private volatile String problem;        // why the engine is not there, for the overlay
    private volatile WakeWord wake;         // "Geely"; null when off or its model is not on the car

    private volatile boolean listening;
    private volatile int session;
    private volatile CarControl.Result outcome;
    /** car-voice.sh record on|live: keep the audio, and hear the whole take out instead of stopping at the first command. */
    private volatile boolean recordingSession;
    private volatile StringBuilder sessionLog = new StringBuilder();

    private final BroadcastReceiver keys = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (ACTION_ECARX_KEY.equals(i.getAction()) || ACTION_TOGGLE.equals(i.getAction())) {
                Log.i(TAG, "voice key");
                toggle();
            } else if (ACTION_RUN.equals(i.getAction())) {
                String text = i.getStringExtra("text");
                if (text != null) worker.execute(() -> Log.i(TAG, "RUN " + text + "\n" + runTyped(text)));
            } else if (ACTION_WAKE.equals(i.getAction())) {
                setWakeEnabled(i.getBooleanExtra("on", true));
            } else if (Intent.ACTION_LOCALE_CHANGED.equals(i.getAction())) {
                worker.execute(VoiceAssistantService.this::loadLanguage);
            }
        }
    };

    private final SpeechEngine.Listener noop = new SpeechEngine.Listener() {
        @Override public void onPartial(String t) {}
        @Override public void onFinal(String t) {}
    };

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        startForeground(1, notification());
        IntentFilter f = new IntentFilter(ACTION_ECARX_KEY);
        f.addCategory(Intent.CATEGORY_DEFAULT);
        f.setPriority(999);
        registerReceiver(keys, f);
        registerReceiver(keys, new IntentFilter(Intent.ACTION_LOCALE_CHANGED));
        // laptop test hooks (car-voice.sh): only senders holding DUMP, i.e. adb shell, not apps
        IntentFilter test = new IntentFilter(ACTION_RUN);
        test.addAction(ACTION_TOGGLE);
        test.addAction(ACTION_WAKE);
        registerReceiver(keys, test, "android.permission.DUMP", null);

        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener(fc -> {
                    if (fc == AudioManager.AUDIOFOCUS_LOSS) stopListening();
                })
                .build();
        sounds = new Sounds(this);
        overlay = new Overlay(this);
        vehicle = new Vehicle();
        control = new CarControl(vehicle, new Apps(this, new Media(this)));
        media = new MediaCenterBridge(this);
        media.start();
        worker.execute(() -> {
            if (!vehicle.connect(this)) Log.w(TAG, "no car service; commands will fail");
            loadLanguage();
            loadWake();
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, notification());
        // the key may also arrive as a service start (the manifest filter the Russian app declared)
        if (intent != null && ACTION_ECARX_KEY.equals(intent.getAction())) main.post(this::toggle);
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        instance = null;
        listening = false;
        try { unregisterReceiver(keys); } catch (Exception ignored) {}
        media.stop();
        overlay.hide();
        worker.execute(() -> {
            if (wake != null) wake.close();
            if (engine != null) engine.close();
            vehicle.disconnect();
        });
        worker.shutdown();
        super.onDestroy();
    }

    // ---- language -----------------------------------------------------------------

    /** Worker thread. Loads the lexicon and the speech model of the current system language. */
    private void loadLanguage() {
        String l = Lang.current();
        if (l.equals(lang) && engine != null) return;
        long t0 = SystemClock.uptimeMillis();
        SpeechEngine old = engine;
        engine = null;
        if (old != null) old.close();
        lang = l;
        try {
            nlu = Nlu.load(l, name -> asset("lexicon/" + name + ".json"));
            File omni = Lang.omniDir(this);
            if (Lang.prefersOmni(l) && new File(omni, "model.int8.onnx").isFile()) {
                engine = new OmniEngine(omni, OMNI_THREADS);
            } else {
                File dir = Lang.modelDir(this, l);
                if (!dir.isDirectory()) {
                    problem = getString(R.string.model_missing, Lang.displayName(l));
                    Log.w(TAG, "no model at " + dir);
                    return;
                }
                engine = new VoskEngine(dir);
            }
            problem = null;
            Log.i(TAG, "language " + l + " ready (" + engine.getClass().getSimpleName() + ") in "
                    + (SystemClock.uptimeMillis() - t0) + " ms");
        } catch (Throwable e) {
            problem = getString(R.string.model_missing, Lang.displayName(l));
            Log.e(TAG, "loading " + l, e);
        }
    }

    /** Worker thread. Starts the "Geely" spotter when its model is on the car and it is not switched off. */
    private void loadWake() {
        if (wake != null || !wakeEnabled()) return;
        File dir = Lang.kwsDir(this);
        if (!WakeWord.available(dir)) {
            Log.i(TAG, "no wake word model at " + dir);
            return;
        }
        try {
            wake = new WakeWord(dir, audio, (rec, pre) -> main.post(() -> startListening(rec, pre)));
            Log.i(TAG, "wake word on");
        } catch (Throwable t) {
            Log.e(TAG, "wake word", t);
        }
    }

    /** files/wake-off (test screen, car-voice.sh wake off) keeps the mic closed until the button. */
    private File wakeOffFlag() { return new File(getExternalFilesDir(null), "wake-off"); }

    boolean wakeEnabled() { return !wakeOffFlag().exists(); }

    boolean wakeRunning() { return wake != null; }

    void setWakeEnabled(boolean on) {
        worker.execute(() -> {
            File f = wakeOffFlag();
            try {
                if (on) f.delete(); else f.createNewFile();
            } catch (Exception e) {
                Log.w(TAG, "wake flag: " + e);
            }
            if (on) loadWake();
            else if (wake != null) {
                wake.close();
                wake = null;
                Log.i(TAG, "wake word off");
            }
        });
    }

    private String asset(String path) throws Exception {
        try (InputStream in = getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    String status() {
        if (problem != null) return problem;
        if (engine == null) return getString(R.string.status_loading);
        return getString(R.string.status_ready);
    }

    String language() { return lang == null ? Lang.current() : lang; }

    boolean carReady() { return vehicle.ready(); }

    // ---- listening ----------------------------------------------------------------

    void toggle() {
        if (listening) stopListening();
        else startListening();
    }

    private void startListening() { startListening(null, null); }

    /**
     * Main thread. handed: the wake word's recorder, already recording, with the second before
     * it spotted "Geely" (preroll); null for the button, which opens the mic here.
     */
    private void startListening(AudioRecord handed, byte[] preroll) {
        if (listening || engine == null) {
            if (handed != null) handed.release();
            if (!listening) {                   // a running session resumes the wake word when it ends
                overlay.flash(problem != null ? problem : getString(R.string.not_ready));
                sounds.fail();
                resumeWake();
            }
            return;
        }
        AudioRecord rec = handed;
        if (rec == null) {
            if (wake != null) wake.pause();     // Android 9: one recorder at a time
            int min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 4, MIC_BUFFER));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                rec.release();
                Log.e(TAG, "AudioRecord init failed");
                sounds.fail();
                resumeWake();
                return;
            }
        }
        final AudioRecord r = rec;
        final int s = ++session;
        listening = true;
        outcome = null;
        recordingSession = Recordings.enabled(this);
        vehicle.setDryRun(recordingSession && Recordings.dryRun(this));
        sounds.start();
        audio.requestAudioFocus(focus);
        overlay.show(getString(R.string.listening));
        main.postDelayed(timeout, TIMEOUT_MS);
        new Thread(() -> listen(s, r, preroll), "voice-listen").start();
    }

    private void resumeWake() {
        if (wake != null) wake.resume();
    }

    void stopListening() {
        listening = false;
        main.removeCallbacks(timeout);
    }

    /** Recording thread: recognition and the car commands both run here, one session at a time. */
    private void listen(int s, AudioRecord rec, byte[] preroll) {
        SpeechEngine e = engine;
        SpeechEngine.Listener l = new SpeechEngine.Listener() {
            @Override public void onPartial(String t) {
                main.post(() -> {
                    if (s != session) return;
                    overlay.text(t);
                    main.removeCallbacks(timeout);
                    main.postDelayed(timeout, afterSpeech());
                });
            }

            @Override public void onFinal(String t) { handle(s, t); }
        };
        byte[] buf = new byte[3200];   // 100 ms
        ByteArrayOutputStream kept = recordingSession ? new ByteArrayOutputStream() : null;
        sessionLog = new StringBuilder();
        if (recordingSession && Recordings.dryRun(this)) sessionLog.append("dry run: nothing sent to the car\n");
        try {
            e.begin();
            long skip = SKIP_CHIME_MS;
            if (preroll != null) {
                // after "Geely" the words may already be coming: nothing is skipped, and the
                // second before the spotter fired goes first ("Geely" in it parses to nothing)
                skip = 0;
                if (kept != null) kept.write(preroll, 0, preroll.length);
                e.accept(preroll, preroll.length, l);
            }
            if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) rec.startRecording();
            long started = SystemClock.uptimeMillis(), skipUntil = started + skip;
            while (listening && s == session && SystemClock.uptimeMillis() - started < MAX_SESSION_MS) {
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0 || SystemClock.uptimeMillis() < skipUntil) continue;
                if (kept != null) kept.write(buf, 0, n);
                e.accept(buf, n, l);
            }
            // the last words, if nothing ran yet (a recording hears the whole take out)
            e.end(outcome == CarControl.Result.OK && !recordingSession ? noop : l);
        } catch (Throwable t) {
            Log.e(TAG, "listen", t);
        } finally {
            try { rec.stop(); } catch (Exception ignored) {}
            rec.release();
            if (kept != null) Recordings.save(this, kept.toByteArray(), SAMPLE_RATE, lang + "\n" + sessionLog);
            main.post(() -> finish(s));
        }
    }

    /**
     * Recording thread. Runs a recognized phrase; stops listening once something worked, except
     * in a recording session, which ends when the speaker stops (the whole take is kept).
     */
    private void handle(int s, String text) {
        if (s != session || (outcome == CarControl.Result.OK && !recordingSession)) return;
        Log.i(TAG, "heard: " + text);
        main.post(() -> overlay.text(text));
        CarControl.Result best = CarControl.Result.NOT_UNDERSTOOD;
        sessionLog.append("heard: ").append(text).append('\n');
        for (Command c : nlu.parse(text)) {
            CarControl.Result r = control.run(c);
            Log.i(TAG, "  " + c + " -> " + r);
            sessionLog.append("  ").append(c).append(" -> ").append(r).append('\n');
            if (rank(r) > rank(best)) best = r;
        }
        if (outcome == null || rank(best) > rank(outcome)) outcome = best;
        if (best != CarControl.Result.NOT_UNDERSTOOD && !recordingSession) {
            listening = false;                  // done, or refused for a reason worth saying
        } else {
            main.post(() -> {                   // keep listening, like the Russian app
                main.removeCallbacks(timeout);
                main.postDelayed(timeout, afterSpeech());
            });
        }
    }

    private long afterSpeech() { return recordingSession ? AFTER_SPEECH_REC_MS : AFTER_SPEECH_MS; }

    private static int rank(CarControl.Result r) {
        switch (r) {
            case OK: return 4;
            case BLOCKED_MOVING: return 3;
            case NOT_AVAILABLE: return 2;
            case FAILED: return 1;
            default: return 0;
        }
    }

    private void finish(int s) {
        if (s != session) return;
        listening = false;                      // also after MAX_SESSION_MS, which ends the loop with it still set
        main.removeCallbacks(timeout);
        resumeWake();                           // the session's recorder is released by now
        CarControl.Result r = outcome;
        if (r == CarControl.Result.OK) sounds.ok();
        else if (r == null || r == CarControl.Result.NOT_UNDERSTOOD) sounds.stop();
        else sounds.fail();
        overlay.flash(message(r));
        audio.abandonAudioFocusRequest(focus);
    }

    private String message(CarControl.Result r) {
        if (r == null) return "";
        switch (r) {
            case OK: return getString(R.string.done);
            case BLOCKED_MOVING: return getString(R.string.blocked_moving);
            case NOT_AVAILABLE: return getString(R.string.not_available);
            case FAILED: return getString(R.string.failed);
            default: return getString(R.string.not_understood);
        }
    }

    // ---- typed test commands (MainActivity) ---------------------------------------

    /** Parses and runs typed text as if it had been heard; returns what happened, one line each. */
    String runTyped(String text) {
        if (nlu == null) return status();
        vehicle.setDryRun(false);               // typed tests always act
        StringBuilder b = new StringBuilder();
        List<Command> cmds = nlu.parse(text);
        for (Command c : cmds) {
            CarControl.Result r = control.run(c);
            b.append(c.intent).append(' ').append(c.entities).append("  →  ").append(r).append('\n');
        }
        return b.length() == 0 ? getString(R.string.not_understood) : b.toString().trim();
    }

    // ---- notification -------------------------------------------------------------

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_MIN));
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle(getString(R.string.notif_running))
                .setSmallIcon(R.drawable.ic_mic)
                .setOngoing(true)
                .build();
    }
}
