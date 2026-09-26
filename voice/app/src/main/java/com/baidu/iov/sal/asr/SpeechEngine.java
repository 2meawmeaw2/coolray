package com.baidu.iov.sal.asr;

/** A recognizer fed 16 kHz mono PCM16 as it is recorded. */
public interface SpeechEngine {
    interface Listener {
        void onPartial(String text);

        void onFinal(String text);
    }

    /** Starts a new utterance. */
    void begin();

    void accept(byte[] pcm, int len, Listener l);

    /** Flushes what is left of the utterance into one last onFinal. */
    void end(Listener l);

    void close();
}
