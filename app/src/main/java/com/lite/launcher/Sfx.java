package com.lite.launcher;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Build;
import android.media.SoundPool;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Sonidos de navegación estilo consola, generados por código (originales, sin archivos).
 * Se crean una sola vez como WAV chiquitos (unos KB) y se reproducen con SoundPool,
 * que tiene muy poca latencia y casi no usa memoria.
 */
final class Sfx {

    static final int MOVE = 0, CAT = 1, OK = 2, BACK = 3, MENU = 4;
    private static final int COUNT = 5;
    private static final int RATE = 22050;
    private static final float VOL = 0.55f;

    /**
     * Notas de cada sonido: {frecuencia Hz, inicio s, duración s, caída s, volumen}.
     * Tonos suaves tipo "campanita" de menú.
     */
    private static final float[][][] NOTES = {
            /* MOVE */ {{1760f, 0f, 0.06f, 0.014f, 0.28f}},
            /* CAT  */ {{1175f, 0f, 0.09f, 0.022f, 0.32f}, {2350f, 0f, 0.05f, 0.010f, 0.08f}},
            /* OK   */ {{880f, 0f, 0.12f, 0.05f, 0.30f}, {1319f, 0.06f, 0.20f, 0.07f, 0.30f}},
            /* BACK */ {{1319f, 0f, 0.10f, 0.04f, 0.28f}, {880f, 0.06f, 0.16f, 0.06f, 0.28f}},
            /* MENU */ {{1047f, 0f, 0.14f, 0.035f, 0.30f}, {1568f, 0.025f, 0.11f, 0.03f, 0.18f}},
    };

    private final File dir;
    private volatile SoundPool pool;
    private boolean starting;
    private final int[] ids = new int[COUNT];
    private volatile boolean enabled;

    Sfx(Context c) {
        dir = new File(c.getFilesDir(), "sfx1");
    }

    void setEnabled(boolean on) {
        enabled = on;
        if (on && pool == null && !starting) init();
    }

    void play(int s) {
        SoundPool p = pool;
        if (!enabled || p == null) return;
        int id = ids[s];
        try { if (id != 0) p.play(id, VOL, VOL, 1, 0, 1f); } catch (Throwable ignored) { }
    }

    void release() {
        SoundPool p = pool;
        pool = null;
        try { if (p != null) p.release(); } catch (Throwable ignored) { }
    }

    @SuppressWarnings("deprecation")
    private static SoundPool newPool() {
        if (Build.VERSION.SDK_INT >= 21) {
            return new SoundPool.Builder()
                    .setMaxStreams(3)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                    .build();
        }
        return new SoundPool(3, AudioManager.STREAM_MUSIC, 0); // Android 4.4
    }

    /** Todo en segundo plano: al encender la TV el audio puede tardar en estar listo. */
    private void init() {
        starting = true;
        new Thread(() -> {
            try {
                final SoundPool p = newPool();
                if (!dir.exists() && !dir.mkdirs()) return;
                for (int i = 0; i < COUNT; i++) {
                    File f = new File(dir, "s" + i + ".wav");
                    if (!f.exists()) writeWav(f, synth(NOTES[i]));
                    ids[i] = p.load(f.getAbsolutePath(), 1);
                }
                pool = p;
            } catch (Throwable ignored) {
            } finally {
                starting = false;
            }
        }, "sfx").start();
    }

    private static short[] synth(float[][] notes) {
        float total = 0;
        for (float[] n : notes) total = Math.max(total, n[1] + n[2]);
        int len = (int) (total * RATE) + 1;
        float[] buf = new float[len];
        for (float[] n : notes) {
            float f = n[0], start = n[1], dur = n[2], tau = n[3], amp = n[4];
            int s0 = (int) (start * RATE), sl = (int) (dur * RATE);
            for (int i = 0; i < sl && s0 + i < len; i++) {
                float t = (float) i / RATE;
                float env = Math.min(1f, t / 0.003f) * (float) Math.exp(-t / tau);
                float fade = Math.min(1f, (sl - i) / (RATE * 0.004f)); // sin "clic" al final
                double ph = 2 * Math.PI * f * t;
                float v = (float) (Math.sin(ph) + 0.3 * Math.sin(ph * 2) + 0.08 * Math.sin(ph * 3));
                buf[s0 + i] += v * env * fade * amp;
            }
        }
        short[] out = new short[len];
        for (int i = 0; i < len; i++) {
            float v = Math.max(-1f, Math.min(1f, buf[i]));
            out[i] = (short) (v * 32000);
        }
        return out;
    }

    private static void writeWav(File f, short[] s) throws Exception {
        int dataLen = s.length * 2;
        ByteBuffer b = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        b.putInt(36 + dataLen);
        b.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        b.putInt(16);
        b.putShort((short) 1);      // PCM
        b.putShort((short) 1);      // mono
        b.putInt(RATE);
        b.putInt(RATE * 2);
        b.putShort((short) 2);
        b.putShort((short) 16);
        b.put("data".getBytes(StandardCharsets.US_ASCII));
        b.putInt(dataLen);
        for (short v : s) b.putShort(v);
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(b.array());
        }
        if (!tmp.renameTo(f)) throw new IllegalStateException();
    }
}
