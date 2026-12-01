package com.lite.launcher;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Solución definitiva a la pantalla negra y al "launcher de fábrica que vuelve".
 *
 * En vez de desactivar el launcher de fábrica (eso causa la pantalla negra al
 * encender en muchas TVs), lo dejamos activo y este servicio lo vigila: cada vez
 * que aparece (al encender, al apretar INICIO, cuando el sistema lo fuerza),
 * abre Lite Launcher encima al instante.
 *
 * Es la misma técnica que usan launchers comerciales en Google TV.
 * No lee contenido de pantalla: solo qué app pasa a primer plano.
 */
public final class HomeWatcher extends AccessibilityService {

    private final Set<String> stockHomes = new HashSet<>();
    private long lastRefresh;
    private long lastLaunch;

    @Override
    protected void onServiceConnected() {
        refreshHomes();
        // Recién encendida la TV (primeros 3 minutos): mostrar el launcher ya.
        if (SystemClock.elapsedRealtime() < 180_000) launchLite();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence cs = e.getPackageName();
        if (cs == null) return;
        String pkg = cs.toString();
        if (pkg.equals(getPackageName())) return;
        if (SystemClock.uptimeMillis() - lastRefresh > 60_000) refreshHomes();
        if (stockHomes.contains(pkg)) launchLite();
    }

    @Override
    public void onInterrupt() { }

    private void launchLite() {
        long now = SystemClock.uptimeMillis();
        if (now - lastLaunch < 800) return; // evitar rebotes
        lastLaunch = now;
        try {
            startActivity(new Intent(this, MainActivity.class)
                    .setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (Throwable ignored) { }
    }

    /** Todos los launchers instalados menos el nuestro y las pantallas del sistema. */
    private void refreshHomes() {
        lastRefresh = SystemClock.uptimeMillis();
        Set<String> s = new HashSet<>();
        try {
            List<ResolveInfo> list = getPackageManager().queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
            for (ResolveInfo ri : list) {
                if (ri.activityInfo == null) continue;
                String p = ri.activityInfo.packageName;
                String low = p.toLowerCase(Locale.ROOT);
                if (p.equals(getPackageName()) || p.equals("android")
                        || low.contains("settings") || low.contains("setup")
                        || low.contains("provision") || low.contains("packageinstaller")) {
                    continue; // nunca tapar ajustes, configuración inicial ni instaladores
                }
                s.add(p);
            }
        } catch (Throwable ignored) { }
        stockHomes.clear();
        stockHomes.addAll(s);
    }

    /** ¿Está activado este servicio? */
    static boolean isEnabled(Context c) {
        try {
            String on = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return on != null && on.contains(c.getPackageName() + "/");
        } catch (Throwable t) {
            return false;
        }
    }
}
