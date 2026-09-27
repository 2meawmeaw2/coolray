package com.baidu.iov.sal.asr;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Vosk streaming recognizer over a model directory. A grammar.json next to the model (a JSON
 * list of words, "[unk]" included) limits the search to command words, which the bake-off
 * showed is faster; voice/bakeoff/transcribe.py darija_grammar() writes it.
 */
public final class VoskEngine implements SpeechEngine {
    private final Model model;
    private final String grammar;
    private Recognizer rec;

    public VoskEngine(File dir) throws IOException {
        model = new Model(dir.getAbsolutePath());
        File g = new File(dir, "grammar.json");
        grammar = g.isFile() ? new String(Files.readAllBytes(g.toPath()), StandardCharsets.UTF_8) : null;
    }

    @Override
    public void begin() {
        if (rec != null) rec.close();
        try {
            rec = grammar == null ? new Recognizer(model, 16000f) : new Recognizer(model, 16000f, grammar);
        } catch (IOException e) {
            throw new IllegalStateException("recognizer: " + e.getMessage(), e);
        }
    }

    @Override
    public void accept(byte[] pcm, int len, Listener l) {
        if (rec.acceptWaveForm(pcm, len)) {
            String t = field(rec.getResult(), "text");
            if (!t.isEmpty()) l.onFinal(t);
        } else {
            String t = field(rec.getPartialResult(), "partial");
            if (!t.isEmpty()) l.onPartial(t);
        }
    }

    @Override
    public void end(Listener l) {
        if (rec == null) return;
        String t = field(rec.getFinalResult(), "text");
        if (!t.isEmpty()) l.onFinal(t);
    }

    @Override
    public void close() {
        if (rec != null) rec.close();
        rec = null;
        model.close();
    }

    private static String field(String json, String key) {
        try {
            // a grammar recognizer writes [unk] for words outside it; that is noise, not speech
            return new JSONObject(json).optString(key, "").replace("[unk]", " ").replaceAll("\\s+", " ").trim();
        } catch (Exception e) {
            return "";
        }
    }
}
