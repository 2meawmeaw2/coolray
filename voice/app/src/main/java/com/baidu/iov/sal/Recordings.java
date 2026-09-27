package com.baidu.iov.sal;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Opt-in capture of what the car's microphone heard, for tuning the Darija recognizer on the
 * laptop (voice/bakeoff). On while the file files/save-audio exists (test screen switch, or
 * car-voice.sh record on). Each session: recordings/<time>.wav + .txt (heard text, results).
 */
final class Recordings {
    private static final String TAG = "VoiceRecordings";

    private Recordings() {}

    static File flag(Context ctx) { return new File(ctx.getExternalFilesDir(null), "save-audio"); }

    static boolean enabled(Context ctx) { return flag(ctx).exists(); }

    /**
     * files/dry-run next to save-audio (car-voice.sh record on): while recording, commands are
     * understood and chimed but nothing on the car changes, so 40 takes of "open the trunk" or
     * "close the windows" do not move anything. record live leaves it out.
     */
    static boolean dryRun(Context ctx) { return new File(ctx.getExternalFilesDir(null), "dry-run").exists(); }

    static void set(Context ctx, boolean on) {
        File f = flag(ctx);
        try {
            if (on) f.createNewFile(); else f.delete();
        } catch (IOException e) {
            Log.w(TAG, "flag: " + e);
        }
    }

    static void save(Context ctx, byte[] pcm16, int rate, String log) {
        File dir = new File(ctx.getExternalFilesDir(null), "recordings");
        dir.mkdirs();
        String name = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".wav"))) {
            out.write(wavHeader(pcm16.length, rate));
            out.write(pcm16);
        } catch (IOException e) {
            Log.w(TAG, "wav: " + e);
            return;
        }
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".txt"))) {
            out.write(log.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "txt: " + e);
        }
        Log.i(TAG, "saved " + name + " (" + pcm16.length / (2 * rate) + " s)");
    }

    private static byte[] wavHeader(int dataLen, int rate) {
        ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + dataLen).put("WAVE".getBytes(StandardCharsets.US_ASCII));
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(dataLen);
        return b.array();
    }
}
