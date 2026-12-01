package com.lite.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;

/**
 * Algunas TVs (sobre todo Google TV / TCL y TVs grandes) al encender buscan su
 * launcher de fábrica; si está desactivado, la pantalla queda en negro.
 * Este receptor espera unos segundos después del arranque y abre el launcher
 * (solo si es el predeterminado), como si apretaras INICIO.
 *
 * En Android 10+ el sistema solo lo permite si el launcher tiene el permiso
 * "Mostrar sobre otras apps" (ver README).
 */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(final Context ctx, Intent intent) {
        final Context c = ctx.getApplicationContext();
        final PendingResult pr = goAsync();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                if (isDefaultHome(c)) {
                    c.startActivity(new Intent(c, MainActivity.class)
                            .setAction(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_HOME)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
                }
            } catch (Throwable ignored) {
                // si el sistema no lo permite, no pasa nada
            } finally {
                pr.finish();
            }
        }, 3000);
    }

    static boolean isDefaultHome(Context c) {
        try {
            ResolveInfo ri = c.getPackageManager().resolveActivity(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && ri.activityInfo != null
                    && c.getPackageName().equals(ri.activityInfo.packageName);
        } catch (Throwable t) {
            return false;
        }
    }
}
