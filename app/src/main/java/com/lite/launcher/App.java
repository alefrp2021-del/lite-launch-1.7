package com.lite.launcher;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.Date;

/**
 * Protección contra cierres inesperados:
 *  - Guarda cada error en Android/data/com.lite.launcher/files/errores.txt
 *  - Si el launcher se cierra 2 veces en 2 minutos, arranca en "modo seguro"
 *    (sin fondo, sin ola y sin sonidos) para que la TV nunca quede en negro.
 */
public final class App extends Application {

    private static final long WINDOW_MS = 120_000;
    static boolean safeMode;

    @Override
    public void onCreate() {
        super.onCreate();
        final SharedPreferences p = getSharedPreferences("crash", MODE_PRIVATE);
        long now = System.currentTimeMillis();
        int n = now - p.getLong("t", 0) > WINDOW_MS ? 0 : p.getInt("n", 0);
        safeMode = n >= 2;

        final Thread.UncaughtExceptionHandler def = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                long ts = System.currentTimeMillis();
                int c = ts - p.getLong("t", 0) > WINDOW_MS ? 0 : p.getInt("n", 0);
                p.edit().putLong("t", ts).putInt("n", c + 1).commit();
                File dir = null;
                try { dir = getExternalFilesDir(null); } catch (Throwable ignored) { }
                if (dir == null) dir = getFilesDir();
                File f = new File(dir, "errores.txt");
                if (f.length() > 200_000) f.delete(); // que no crezca sin límite
                try (PrintWriter w = new PrintWriter(new FileWriter(f, true))) {
                    w.println("==== " + new Date(ts) + " | Android " + Build.VERSION.RELEASE
                            + " | " + Build.MANUFACTURER + " " + Build.MODEL);
                    e.printStackTrace(w);
                }
            } catch (Throwable ignored) { }
            if (def != null) def.uncaughtException(t, e);
            else System.exit(2);
        });
    }

    /** Llamar cuando el launcher lleva un rato funcionando bien. */
    static void markStable(Context c) {
        c.getSharedPreferences("crash", MODE_PRIVATE).edit().putInt("n", 0).apply();
    }
}
