package com.baidu.iov.sal.asr;

import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.SpeechSegment;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/**
 * Meta Omnilingual ASR 300M (CTC, int8) through sherpa-onnx, for Algiers Darija. It spells out
 * what was said ("شعل لاكليم") where the small Tunisian Vosk model could only choose among its
 * own words ("شعل أقلام"). It does not stream: Silero VAD finds where speech stops, then the
 * session's audio from just before the first word to just after the last is decoded in one
 * go, which on the IHU624G's A73 cores takes about as long as it was spoken (voice/README.md).
 * Replaying the owner's car takes (bakeoff/omni_sim.py) set the margins: the VAD fires a
 * little after a word starts and clipped its first consonant (طفي -> في), and the model reads
 * a tightly cut clip worse than the same words with some silence around them.
 * Files in models/omni, pushed by push-models.sh: model.int8.onnx, tokens.txt, silero_vad.onnx.
 */
public final class OmniEngine implements SpeechEngine {
    private static final String TAG = "VoiceOmni";
    private static final int RATE = 16000;
    private static final int WINDOW = 512;              // Silero VAD frame, 32 ms
    private static final int PRE_ROLL = RATE * 4 / 10;  // audio kept from before the VAD said "speech"
    private static final int POST_ROLL = RATE * 3 / 10; // and after it said "silence"
    private static final int PAD = RATE * 3 / 10;       // silence added on both sides of the clip
    private static final int MAX_DECODE = 8 * RATE;     // decode at most the last 8 s
    private static final int MIN_DECODE = RATE / 4;     // sherpa-onnx divides by zero on a near-empty clip
    private static final long PARTIAL_EVERY_MS = 250;

    private final OfflineRecognizer recognizer;
    private final VadModelConfig vadConfig;
    private Vad vad;
    private final float[] frame = new float[WINDOW];
    private int framed;
    /** This session's audio; the VAD's sample positions index into it (one VAD per session). */
    private float[] heard = new float[16 * RATE];
    private int heardLen;
    /** Where the session's first word starts, minus the pre-roll; -1 before any speech. A pause inside 'شعل … لاكليم' still decodes as one phrase. */
    private int from;
    private long lastPartial;

    public OmniEngine(File dir, int threads) {
        OfflineRecognizerConfig c = new OfflineRecognizerConfig();
        c.getModelConfig().getOmnilingual().setModel(new File(dir, "model.int8.onnx").getAbsolutePath());
        c.getModelConfig().setTokens(new File(dir, "tokens.txt").getAbsolutePath());
        c.getModelConfig().setNumThreads(threads);
        recognizer = new OfflineRecognizer(null, c);

        vadConfig = new VadModelConfig();
        SileroVadModelConfig s = new SileroVadModelConfig();
        s.setModel(new File(dir, "silero_vad.onnx").getAbsolutePath());
        s.setThreshold(0.5f);
        s.setMinSilenceDuration(0.8f);   // 0.6 s cut 'دير الكليم على … 22' before the number
        s.setMinSpeechDuration(0.25f);
        s.setMaxSpeechDuration(10f);
        s.setWindowSize(WINDOW);
        vadConfig.setSileroVadModelConfig(s);
        vadConfig.setSampleRate(RATE);
        vadConfig.setNumThreads(1);
        vad = new Vad(null, vadConfig);
    }

    @Override
    public void begin() {
        vad.release();
        vad = new Vad(null, vadConfig);   // fresh, so its sample positions start at this session
        framed = 0;
        heardLen = 0;
        from = -1;
        lastPartial = 0;
    }

    @Override
    public void accept(byte[] pcm, int len, Listener l) {
        for (int i = 0; i + 1 < len; i += 2) {
            float x = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8)) / 32768f;
            if (heardLen == heard.length) heard = Arrays.copyOf(heard, heard.length * 2);
            heard[heardLen++] = x;
            frame[framed++] = x;
            if (framed < WINDOW) continue;
            framed = 0;
            vad.acceptWaveform(frame);
            if (vad.isSpeechDetected()) partial(l);
            drain(l);
        }
    }

    @Override
    public void end(Listener l) {
        vad.flush();
        drain(l);
    }

    @Override
    public void close() {
        recognizer.release();
        vad.release();
    }

    /** Keeps the listening timeout alive while someone is talking; there is no text until the decode. */
    private void partial(Listener l) {
        long now = SystemClock.uptimeMillis();
        if (now - lastPartial < PARTIAL_EVERY_MS) return;
        lastPartial = now;
        l.onPartial("…");
    }

    private void drain(Listener l) {
        while (!vad.empty()) {
            SpeechSegment seg = vad.front();
            int start = seg.getStart(), end = start + seg.getSamples().length;
            vad.pop();
            if (from < 0) from = Math.max(0, start - PRE_ROLL);
            end = Math.min(heardLen, end + POST_ROLL);
            int a = Math.max(from, end - MAX_DECODE);
            if (end - a < MIN_DECODE) continue;
            float[] clip = new float[PAD + (end - a) + PAD];   // zeros around the words
            System.arraycopy(heard, a, clip, PAD, end - a);
            String t = decode(clip);
            if (!t.isEmpty()) l.onFinal(t);
        }
    }

    private String decode(float[] samples) {
        long t0 = SystemClock.uptimeMillis();
        OfflineStream st = recognizer.createStream();
        try {
            st.acceptWaveform(samples, RATE);
            recognizer.decode(st);
            String t = recognizer.getResult(st).getText().trim();
            Log.i(TAG, String.format(Locale.ROOT, "%.1f s of speech in %d ms: %s",
                    samples.length / (float) RATE, SystemClock.uptimeMillis() - t0, t));
            return t;
        } finally {
            st.release();
        }
    }
}
