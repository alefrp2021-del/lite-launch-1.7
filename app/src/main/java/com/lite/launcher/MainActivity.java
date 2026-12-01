package com.lite.launcher;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.LruCache;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Launcher liviano estilo PS3 (XMB) para Android TV / TV box.
 * Toda la interfaz la dibuja XmbView; esta Activity solo maneja datos y menús.
 */
public class MainActivity extends Activity implements XmbView.Listener {

    /** Fondo guardado en 1280x720 RGB_565 ≈ 1,8 MB de RAM. */
    private static final int WP_W = 1280;
    private static final int WP_H = 720;

    private static final int REQ_PERM = 1;
    private static final int REQ_DOC = 2;

    private static final String CAT_SETTINGS = "__settings";

    private static final String[] ENT_HINTS = {
            "netflix", "youtube", "disney", "primevideo", "amazon.avod", "hbo", "wbd.stream",
            "spotify", "twitch", "plex", "kodi", "stremio", "flow", "star", "paramount",
            "crunchyroll", "pluto", "tubi", "iptv", "smarters", "tivimate", "vlc", "mxtech",
            "deezer", "tidal", "music", "video", "movie", "game", "telefe", "dazn", "espn",
            "jellyfin", "emby", "magis", "cuevana", "dsports", "directv", "personal.tv"
    };

    static final String[] THEME_NAMES = {
            "Según el mes (como PS3)", "Azul clásico", "Rojo", "Verde", "Violeta",
            "Naranja", "Rosa", "Celeste", "Plata", "Negro"
    };
    static final int[] THEME_COLORS = {
            0, 0xFF2E6FC2, 0xFFB2333A, 0xFF3E8E3E, 0xFF8E5BB5,
            0xFFC9861F, 0xFFC77DA0, 0xFF2F9FB5, 0xFF8A8F99, 0xFF1A1A1E
    };
    /** Colores por mes, enero a diciembre, parecidos a los de la PS3. */
    static final int[] MONTH_COLORS = {
            0xFF9A9DA3, 0xFFB8A33A, 0xFF6E9A3A, 0xFFC77DA0, 0xFF3E8E3E, 0xFF8E5BB5,
            0xFF2F9FB5, 0xFF2E6FC2, 0xFF7A5AC8, 0xFFC9861F, 0xFF8A4B2B, 0xFFB2333A
    };

    static final class AppItem {
        String label;
        String pkg;
        ComponentName cn;
        boolean tv;
        boolean hidden;
        String autoSection;
    }

    private Store store;
    private XmbView xmb;
    private Sfx sfx;
    /** Todas las apps instaladas (incluidas las ocultas); se filtran al armar la pantalla. */
    private final List<AppItem> apps = new ArrayList<>();

    /** Hilo para consultar apps instaladas (lento en equipos viejos): nunca en el hilo de la pantalla. */
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    /** Hilo para íconos, con baja prioridad. */
    private final ExecutorService iconer = Executors.newSingleThreadExecutor();
    private int loadSeq = 0;
    private boolean firstLoad = true;
    private boolean liteNow = false;
    /** Tras errores repetidos: esta sesión arranca sin ola, fondo ni sonidos (no se guarda). */
    private boolean safe = false;
    private boolean lastAutoStart = false;

    private boolean showHidden = false;
    private boolean wallpaperShown = false;
    private boolean iconsDropped = false;
    private volatile int iconGen = 0;
    private int iconW, iconH;

    /** Íconos ya reducidos al tamaño de pantalla; tamaño según la RAM del equipo. */
    private LruCache<String, Bitmap> iconCache;

    private final BroadcastReceiver timeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            updateClock();
            applyTheme(); // por si cambió el mes
        }
    };

    private final BroadcastReceiver pkgReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            Uri d = i.getData();
            if (d != null) iconCache.remove(d.getSchemeSpecificPart());
            reload(null);
        }
    };

    // ============================================================ ciclo de vida

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);

        // Modo seguro: si el launcher se cerró con error varias veces seguidas,
        // arranca sin fondo, sin ola y sin sonidos para no dejar la TV en negro.
        safe = App.safeMode; // solo para esta sesión: no se borra ninguna configuración

        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        int cacheMb = Math.max(3, Math.min(10, am.getMemoryClass() / 10));
        iconCache = new LruCache<String, Bitmap>(cacheMb * 1024 * 1024) {
            @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
        };

        sfx = new Sfx(this);
        try { sfx.setEnabled(store.sounds() && !safe); } catch (Throwable t) { /* sin sonido, pero sigue */ }

        xmb = new XmbView(this);
        xmb.setListener(this);
        xmb.setSfx(sfx);
        setContentView(xmb);
        // La vista pinta toda la pantalla: sin fondo de ventana = menos trabajo por cuadro.
        getWindow().setBackgroundDrawable(null);

        // Tamaño de íconos según la pantalla real (referencia 960x540)
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float u = Math.min(Math.max(dm.widthPixels, dm.heightPixels) / 960f,
                Math.min(dm.widthPixels, dm.heightPixels) / 540f);
        u = Math.min(u, 2f);  // en TVs 4K los íconos se dibujan a 1080p: 4 veces menos RAM
        iconW = Math.round(120 * u);
        iconH = Math.round(68 * u);

        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addDataScheme("package");
        try { registerReceiver(pkgReceiver, pf); } catch (Throwable ignored) { }

        applyTheme();
        applyQuality();
        applyTextStyle();
        xmb.setWaves(store.waves() && !safe);
        reload(null);          // carga en segundo plano; la pantalla aparece al instante
        applyWallpaper();
        xmb.requestFocus();

        // Si funciona bien 30 segundos, se borra el contador de errores
        xmb.postDelayed(() -> App.markStable(this), 30_000);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!wallpaperShown) applyWallpaper();
        if (iconsDropped) {
            iconsDropped = false;
            loadIconsAsync();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter tf = new IntentFilter();
        tf.addAction(Intent.ACTION_TIME_TICK);
        tf.addAction(Intent.ACTION_TIME_CHANGED);
        tf.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        try { registerReceiver(timeReceiver, tf); } catch (Throwable ignored) { }
        updateClock();
        applyTheme();
        xmb.setRunning(true);
        xmb.requestFocus();
        xmb.invalidate();
        // actualizar el estado de "Abrir al encender" al volver de los ajustes
        boolean as = HomeWatcher.isEnabled(this);
        if (!firstLoad && as != lastAutoStart) rebuild(null);
        lastAutoStart = as;
    }

    @Override
    protected void onPause() {
        super.onPause();
        xmb.setRunning(false);
        try { unregisterReceiver(timeReceiver); } catch (Throwable ignored) { }
    }

    @Override
    protected void onDestroy() {
        iconGen++;
        loadSeq++;
        loader.shutdownNow();
        iconer.shutdownNow();
        sfx.release();
        try { unregisterReceiver(pkgReceiver); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    /** INICIO estando ya en el launcher: volver a la primera app. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        xmb.select(Math.min(1, xmb.cats().size() - 1), 0, true);
    }

    /** Al abrir otra app suelta el fondo; si el sistema aprieta más, también los íconos. */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            xmb.setWallpaper(null, 0);
            wallpaperShown = false;
        }
        if (level >= TRIM_MEMORY_BACKGROUND) {
            iconGen++;
            iconCache.evictAll();
            for (XmbView.Cat c : xmb.cats()) for (XmbView.Entry e : c.items) e.icon = null;
            iconsDropped = true;
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        // ATRÁS: salir del engranaje, o volver a la primera app de la sección actual
        sfx.play(Sfx.BACK);
        if (xmb.leaveTop()) return;
        XmbView.Cat c = xmb.selectedCat();
        if (c != null) xmb.select(xmb.cats().indexOf(c), 0, true);
    }

    // ============================================================ XMB eventos

    @Override
    public void onLaunch(XmbView.Cat c, XmbView.Entry e) {
        if (e.tag instanceof AppItem) {
            launch((AppItem) e.tag);
            return;
        }
        if (!(e.tag instanceof String)) {        // "Vacía"
            showSectionOptions(sectionIndex(c.id));
            return;
        }
        switch ((String) e.tag) {
            case "wp": showWallpaperMenu(); break;
            case "theme": chooseTheme(); break;
            case "waves":
                store.setWaves(!store.waves());
                xmb.setWaves(store.waves());
                rebuild(e.key);
                break;
            case "sounds":
                store.setSounds(!store.sounds());
                sfx.setEnabled(store.sounds());
                rebuild(e.key);
                break;
            case "quality": chooseQuality(); break;
            case "text": showTextMenu(); break;
            case "sections": showSectionsMenu(); break;
            case "hidden": showHidden = !showHidden; rebuild(e.key); break;
            case "android": openSettings(Settings.ACTION_SETTINGS); break;
            case "watch": setupWatcher(); break;
            default: break;
        }
    }

    @Override
    public void onOptions(XmbView.Cat c, XmbView.Entry e) {
        if (e != null && e.tag instanceof AppItem) {
            showAppOptions((AppItem) e.tag);
        } else if (CAT_SETTINGS.equals(c.id)) {
            showSectionsMenu();
        } else {
            showSectionOptions(sectionIndex(c.id));
        }
    }

    /** Botón de engranaje de arriba (o tecla AJUSTES del control). */
    @Override
    public void onSettingsButton() {
        List<String> opts = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        opts.add("Ajustes del launcher");
        acts.add(() -> xmb.select(0, 0, true));
        opts.add("Ajustes de Android");
        acts.add(() -> openSettings(Settings.ACTION_SETTINGS));
        opts.add("Wi-Fi y red");
        acts.add(() -> openSettings(Settings.ACTION_WIFI_SETTINGS));
        opts.add("Pantalla");
        acts.add(() -> openSettings(Settings.ACTION_DISPLAY_SETTINGS));
        opts.add("Sonido");
        acts.add(() -> openSettings(Settings.ACTION_SOUND_SETTINGS));
        opts.add("Aplicaciones instaladas");
        acts.add(() -> openSettings(Settings.ACTION_APPLICATION_SETTINGS));
        opts.add("Fecha y hora");
        acts.add(() -> openSettings(Settings.ACTION_DATE_SETTINGS));
        menu("Ajustes", opts, acts);
    }

    private void openSettings(String action) {
        try {
            startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ex) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ex2) { toast("No se pudo abrir Ajustes"); }
        }
    }

    // ================================================================ apps

    /** Vuelve a leer las apps instaladas en segundo plano y después redibuja. */
    private void reload(final String focusKey) {
        final int seq = ++loadSeq;
        loader.execute(() -> {
            final List<AppItem> list = queryApps();
            runOnUiThread(() -> {
                if (seq != loadSeq || isFinishing()) return;
                apps.clear();
                apps.addAll(list);
                if (firstLoad) {
                    firstLoad = false;
                    rebuild(null);
                    xmb.select(Math.min(1, xmb.cats().size() - 1), 0, false); // primera sección de apps
                } else {
                    rebuild(focusKey);
                }
            });
        });
    }

    /** Rearma las categorías con las apps ya cargadas (instantáneo) y mantiene la selección. */
    private void rebuild(String focusKey) {
        XmbView.Cat oldCat = xmb.selectedCat();
        XmbView.Entry oldEntry = xmb.selectedEntry();
        String keepCat = oldCat != null ? oldCat.id : null;
        String keepKey = focusKey != null ? focusKey : (oldEntry != null ? oldEntry.key : null);
        int oldCatIdx = oldCat != null ? xmb.cats().indexOf(oldCat) : 1;
        int oldItemIdx = oldCat != null ? oldCat.sel : 0;

        List<XmbView.Cat> cats = buildCats();

        // posición previa de cada categoría
        for (XmbView.Cat nc : cats) {
            for (XmbView.Cat oc : xmb.cats()) {
                if (oc.id.equals(nc.id)) {
                    nc.sel = Math.min(oc.sel, Math.max(0, nc.items.size() - 1));
                    nc.cur = nc.sel;
                }
            }
        }

        int catIdx = -1, itemIdx = 0;
        if (keepKey != null) {
            for (int i = 0; i < cats.size() && catIdx < 0; i++) {
                List<XmbView.Entry> it = cats.get(i).items;
                for (int j = 0; j < it.size(); j++) {
                    if (keepKey.equals(it.get(j).key)) { catIdx = i; itemIdx = j; break; }
                }
            }
        }
        if (catIdx < 0 && keepCat != null) {
            for (int i = 0; i < cats.size(); i++) if (cats.get(i).id.equals(keepCat)) { catIdx = i; itemIdx = oldItemIdx; }
        }
        if (catIdx < 0) { catIdx = Math.min(oldCatIdx, cats.size() - 1); itemIdx = oldItemIdx; }

        xmb.setCategories(cats, catIdx, true);
        xmb.select(catIdx, itemIdx, true);
        loadIconsAsync();
    }

    private List<XmbView.Cat> buildCats() {
        List<XmbView.Cat> list = new ArrayList<>();

        XmbView.Cat set = new XmbView.Cat(CAT_SETTINGS, "Ajustes", XmbView.G_SETTINGS);
        set.items.add(new XmbView.Entry("wp", "Fondo de pantalla",
                "image".equals(store.wpMode()) ? "Imagen propia" : "Tema de color", XmbView.G_PICTURE, "wp"));
        set.items.add(new XmbView.Entry("theme", "Tema de color", THEME_NAMES[themeIndex()], XmbView.G_PALETTE, "theme"));
        set.items.add(new XmbView.Entry("text", "Letras",
                WEIGHT_NAMES[clampIdx(store.textWeight(), 4)] + " · " + OUTLINE_NAMES[clampIdx(store.textOutline(), 4)]
                        + " · " + (store.darkText() ? "negras" : "blancas"), XmbView.G_TEXT, "text"));
        set.items.add(new XmbView.Entry("waves", "Ola animada",
                store.waves() ? "Activada" : "Desactivada (más liviano)", XmbView.G_WAVE, "waves"));
        set.items.add(new XmbView.Entry("sounds", "Sonidos de navegación",
                store.sounds() ? "Activados" : "Desactivados", XmbView.G_SOUND, "sounds"));
        set.items.add(new XmbView.Entry("quality", "Calidad gráfica", QUALITY_NAMES[store.quality()]
                + (store.quality() == 0 ? (isLowEnd() ? " · liviana" : " · alta") : ""), XmbView.G_SPEED, "quality"));
        set.items.add(new XmbView.Entry("sections", "Secciones", "Agregar, renombrar, ordenar o borrar", XmbView.G_LIST, "sections"));
        if (!store.hidden().isEmpty()) {
            set.items.add(new XmbView.Entry("hidden", showHidden ? "Esconder apps ocultas" : "Mostrar apps ocultas",
                    store.hidden().size() + " oculta(s)", XmbView.G_EYE, "hidden"));
        }
        set.items.add(new XmbView.Entry("watch", "Mantener como inicio (sin pantalla negra)",
                HomeWatcher.isEnabled(this) ? "Activado ✔" : "Tocá para activar · recomendado", XmbView.G_SETTINGS, "watch"));
        set.items.add(new XmbView.Entry("android", "Ajustes de Android", "Red, pantalla, sonido…", XmbView.G_SYSTEM, "android"));
        list.add(set);

        Set<String> hidden = store.hidden();
        LinkedHashMap<String, List<AppItem>> by = new LinkedHashMap<>();
        for (Store.Section s : store.sections) by.put(s.id, new ArrayList<AppItem>());
        for (AppItem a : apps) {
            a.hidden = hidden.contains(a.pkg);
            if (a.hidden && !showHidden) continue;
            by.get(sectionOf(a)).add(a);
        }

        for (Store.Section s : store.sections) {
            int glyph = Store.ENT.equals(s.id) ? XmbView.G_PLAY
                    : Store.APP.equals(s.id) ? XmbView.G_GRID
                    : Store.SYS.equals(s.id) ? XmbView.G_SYSTEM : XmbView.G_FOLDER;
            XmbView.Cat c = new XmbView.Cat(s.id, s.name, glyph);
            List<AppItem> l = by.get(s.id);
            sortSection(s.id, l);
            for (AppItem a : l) {
                XmbView.Entry e = new XmbView.Entry(a.pkg, a.label, null, XmbView.G_NONE, a);
                e.icon = iconCache.get(a.pkg);
                e.dim = a.hidden;
                c.items.add(e);
            }
            if (c.items.isEmpty()) {
                c.items.add(new XmbView.Entry("__empty_" + s.id, "Vacía",
                        "Usá MENÚ sobre una app para traerla acá", XmbView.G_EMPTY, null));
            }
            list.add(c);
        }
        return list;
    }

    /** Corre en segundo plano. */
    private List<AppItem> queryApps() {
        PackageManager pm = getPackageManager();
        LinkedHashMap<String, AppItem> map = new LinkedHashMap<>();
        try {
            addFrom(pm, Intent.CATEGORY_LEANBACK_LAUNCHER, true, map);
            addFrom(pm, Intent.CATEGORY_LAUNCHER, false, map);
        } catch (Exception ignored) { }
        return new ArrayList<>(map.values());
    }

    private void addFrom(PackageManager pm, String category, boolean tv,
                         LinkedHashMap<String, AppItem> map) {
        List<ResolveInfo> list = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(category), 0);
        String self = getPackageName();
        for (ResolveInfo ri : list) {
            ActivityInfo ai = ri.activityInfo;
            if (ai == null || self.equals(ai.packageName) || map.containsKey(ai.packageName)) continue;
            AppItem it = new AppItem();
            it.pkg = ai.packageName;
            it.cn = new ComponentName(ai.packageName, ai.name);
            it.label = String.valueOf(ri.loadLabel(pm));
            it.tv = tv;
            it.autoSection = autoSection(ai.applicationInfo, it.pkg);
            map.put(it.pkg, it);
        }
    }

    private static String autoSection(ApplicationInfo ai, String pkg) {
        String p = pkg.toLowerCase(Locale.ROOT);
        for (String h : ENT_HINTS) if (p.contains(h)) return Store.ENT;
        if (Build.VERSION.SDK_INT >= 26 && ai != null) {
            int c = ai.category;
            if (c == ApplicationInfo.CATEGORY_GAME || c == ApplicationInfo.CATEGORY_AUDIO
                    || c == ApplicationInfo.CATEGORY_VIDEO || c == ApplicationInfo.CATEGORY_IMAGE) {
                return Store.ENT;
            }
        }
        if (ai != null && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) return Store.SYS;
        return Store.APP;
    }

    private String sectionOf(AppItem it) {
        String sid = store.assign.get(it.pkg);
        if (store.find(sid) == null) sid = it.autoSection;
        if (store.find(sid) == null) sid = store.sections.get(0).id;
        return sid;
    }

    private int sectionIndex(String id) {
        for (int i = 0; i < store.sections.size(); i++) if (store.sections.get(i).id.equals(id)) return i;
        return 0;
    }

    private void sortSection(String sid, List<AppItem> list) {
        final List<String> ord = store.order.get(sid);
        Collections.sort(list, new Comparator<AppItem>() {
            @Override public int compare(AppItem a, AppItem b) {
                int ia = ord == null ? -1 : ord.indexOf(a.pkg);
                int ib = ord == null ? -1 : ord.indexOf(b.pkg);
                if (ia >= 0 && ib >= 0) return ia - ib;
                if (ia >= 0) return -1;
                if (ib >= 0) return 1;
                return a.label.compareToIgnoreCase(b.label);
            }
        });
    }

    private void launch(AppItem it) {
        try {
            startActivity(new Intent(Intent.ACTION_MAIN)
                    .addCategory(it.tv ? Intent.CATEGORY_LEANBACK_LAUNCHER : Intent.CATEGORY_LAUNCHER)
                    .setComponent(it.cn)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (Exception e) {
            toast("No se pudo abrir");
        }
    }

    // ================================================================ íconos

    private void loadIconsAsync() {
        final int gen = ++iconGen;
        final List<XmbView.Entry> todo = new ArrayList<>();
        // primero la categoría que se ve, después el resto
        XmbView.Cat sel = xmb.selectedCat();
        if (sel != null) todo.addAll(sel.items);
        for (XmbView.Cat c : xmb.cats()) if (c != sel) todo.addAll(c.items);

        iconer.execute(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            int n = 0;
            for (XmbView.Entry e : todo) {
                if (gen != iconGen) return;
                if (!(e.tag instanceof AppItem) || e.icon != null) continue;
                AppItem a = (AppItem) e.tag;
                Bitmap b = iconCache.get(a.pkg);
                if (b == null) {
                    b = renderIcon(a);
                    if (b == null) continue;
                    iconCache.put(a.pkg, b);
                }
                e.icon = b;
                if (++n % 4 == 0) xmb.postInvalidate(); // redibujar de a tandas, no por cada ícono
            }
            xmb.postInvalidate();
        });
    }

    private Bitmap renderIcon(AppItem it) {
        try {
            PackageManager pm = getPackageManager();
            Drawable d;
            try {
                ActivityInfo ai = pm.getActivityInfo(it.cn, 0);
                d = null;
                if (Build.VERSION.SDK_INT >= 20) {             // los banners de TV existen desde 4.4W/5.0
                    d = ai.loadBanner(pm);
                    if (d == null) d = ai.applicationInfo.loadBanner(pm);
                }
                if (d == null) d = ai.loadIcon(pm);
            } catch (PackageManager.NameNotFoundException e) {
                d = pm.getDefaultActivityIcon();
            }
            int bw = iconW, bh = iconH;
            int iw = d.getIntrinsicWidth(), ih = d.getIntrinsicHeight();
            if (iw > 0 && ih > 0) {
                float s = Math.min((float) bw / iw, (float) bh / ih);
                bw = Math.max(1, Math.round(iw * s));
                bh = Math.max(1, Math.round(ih * s));
            }
            Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, bw, bh);
            d.draw(new Canvas(b));
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    // ======================================================= menú de una app

    private void showAppOptions(final AppItem it) {
        final String sid = sectionOf(it);
        final List<String> pkgs = visiblePkgs(sid);
        final int idx = pkgs.indexOf(it.pkg);

        List<String> opts = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        opts.add("Mover a otra sección…");
        acts.add(() -> chooseSectionFor(it));
        if (idx > 0) {
            opts.add("▲  Subir en la lista");
            acts.add(() -> moveInSection(sid, idx, -1, it.pkg));
        }
        if (idx >= 0 && idx < pkgs.size() - 1) {
            opts.add("▼  Bajar en la lista");
            acts.add(() -> moveInSection(sid, idx, +1, it.pkg));
        }
        opts.add(it.hidden ? "Volver a mostrar" : "Ocultar");
        acts.add(() -> toggleHidden(it.pkg));
        opts.add("Info de la app / desinstalar");
        acts.add(() -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", it.pkg, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) { toast("No se pudo abrir"); }
        });
        opts.add("Opciones de la sección \"" + store.find(sid).name + "\"");
        acts.add(() -> showSectionOptions(sectionIndex(sid)));
        menu(it.label, opts, acts);
    }

    private List<String> visiblePkgs(String sid) {
        List<String> out = new ArrayList<>();
        for (XmbView.Cat c : xmb.cats()) {
            if (!c.id.equals(sid)) continue;
            for (XmbView.Entry e : c.items) if (e.tag instanceof AppItem) out.add(e.key);
        }
        return out;
    }

    private void chooseSectionFor(final AppItem it) {
        final String current = sectionOf(it);
        List<String> opts = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        for (final Store.Section s : store.sections) {
            opts.add((s.id.equals(current) ? "● " : "    ") + s.name);
            acts.add(() -> {
                store.assign.put(it.pkg, s.id);
                store.save();
                rebuild(it.pkg);
            });
        }
        opts.add("+ Nueva sección…");
        acts.add(() -> askText("Nombre de la nueva sección", "", name -> {
            store.addSection(name);
            store.assign.put(it.pkg, store.sections.get(store.sections.size() - 1).id);
            store.save();
            rebuild(it.pkg);
        }));
        menu("Mover \"" + it.label + "\" a…", opts, acts);
    }

    private void moveInSection(String sid, int idx, int dir, String pkg) {
        List<String> pkgs = visiblePkgs(sid);
        int to = idx + dir;
        if (to < 0 || to >= pkgs.size()) return;
        Collections.swap(pkgs, idx, to);
        List<String> old = store.order.get(sid);
        if (old != null) for (String p : old) if (!pkgs.contains(p)) pkgs.add(p);
        store.order.put(sid, pkgs);
        store.save();
        rebuild(pkg);
    }

    private void toggleHidden(String pkg) {
        Set<String> set = store.hidden();
        if (!set.remove(pkg)) set.add(pkg);
        store.setHidden(set);
        if (set.isEmpty()) showHidden = false;
        rebuild(null);
    }

    // ============================================================ secciones

    private void showSectionsMenu() {
        List<String> opts = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        for (int i = 0; i < store.sections.size(); i++) {
            final int idx = i;
            opts.add(store.sections.get(i).name);
            acts.add(() -> showSectionOptions(idx));
        }
        opts.add("+ Agregar sección");
        acts.add(() -> askText("Nombre de la sección", "", name -> {
            store.addSection(name);
            rebuild(null);
            showSectionsMenu();
        }));
        opts.add("Restablecer secciones de fábrica");
        acts.add(() -> new AlertDialog.Builder(this)
                .setTitle("¿Restablecer secciones?")
                .setMessage("Vuelven Entretenimiento, Aplicaciones y Sistema, y se pierde el orden que armaste.")
                .setPositiveButton("Restablecer", (d, w) -> { store.resetSections(); rebuild(null); })
                .setNegativeButton("Cancelar", null)
                .show());
        menu("Secciones", opts, acts);
    }

    private void showSectionOptions(final int idx) {
        if (idx < 0 || idx >= store.sections.size()) return;
        final Store.Section s = store.sections.get(idx);
        List<String> opts = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        opts.add("Renombrar");
        acts.add(() -> askText("Nuevo nombre", s.name, name -> {
            s.name = name;
            store.save();
            rebuild(null);
        }));
        if (idx > 0) {
            opts.add("◀  Mover a la izquierda");
            acts.add(() -> { store.moveSection(idx, -1); rebuild(null); showSectionOptions(idx - 1); });
        }
        if (idx < store.sections.size() - 1) {
            opts.add("Mover a la derecha  ▶");
            acts.add(() -> { store.moveSection(idx, +1); rebuild(null); showSectionOptions(idx + 1); });
        }
        if (store.sections.size() > 1) {
            opts.add("Eliminar");
            acts.add(() -> new AlertDialog.Builder(this)
                    .setTitle("¿Eliminar \"" + s.name + "\"?")
                    .setMessage("Las apps de esta sección se reubican solas en las otras.")
                    .setPositiveButton("Eliminar", (d, w) -> { store.removeSection(s.id); rebuild(null); })
                    .setNegativeButton("Cancelar", null)
                    .show());
        }
        menu(s.name, opts, acts);
    }

    // ============================================================= calidad

    static final String[] QUALITY_NAMES = {"Automática", "Alta", "Liviana (equipos lentos)"};

    /** Equipo de bajos recursos: poca RAM, Android "low RAM" o 2 núcleos o menos. */
    private boolean isLowEnd() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am.isLowRamDevice()) return true;
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        if (mi.totalMem < 1600L * 1024 * 1024 || Runtime.getRuntime().availableProcessors() <= 2) return true;
        // TV que dibuja la interfaz en 4K con menos de 3 GB: mejor liviano
        try {
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            if ((long) dm.widthPixels * dm.heightPixels > 2_500_000L && mi.totalMem < 3000L * 1024 * 1024) return true;
        } catch (Throwable ignored) { }
        return false;
    }

    // ============================================ mantener como inicio (definitivo)

    private void setupWatcher() {
        final String cmd1 = "adb shell settings put secure enabled_accessibility_services "
                + getPackageName() + "/" + HomeWatcher.class.getName();
        final String cmd2 = "adb shell settings put secure accessibility_enabled 1";
        if (HomeWatcher.isEnabled(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("Mantener como inicio")
                    .setMessage("Ya está activado. Lite Launcher aparece siempre al encender la TV y al apretar INICIO.")
                    .setPositiveButton("Aceptar", null)
                    .show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Mantener como inicio")
                .setMessage("En la próxima pantalla buscá \"Lite Launcher: mantener como inicio\" y activalo.\n\n"
                        + "Si no aparece o no deja activarlo, hacelo desde la PC con ADB:\n\n" + cmd1 + "\n" + cmd2)
                .setPositiveButton("Abrir ajustes", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Throwable t) {
                        toast("Esta TV no tiene esa pantalla: usá los comandos ADB");
                    }
                })
                .setNegativeButton("Cerrar", null)
                .show();
    }

    // ===================================================== arranque al encender

    /** En Android 10+ abrir solo al encender necesita "Mostrar sobre otras apps". */
    private boolean canAutoStart() {
        if (Build.VERSION.SDK_INT < 29) return true;
        try { return Settings.canDrawOverlays(this); } catch (Throwable t) { return false; }
    }

    private void setupAutoStart() {
        if (canAutoStart()) {
            new AlertDialog.Builder(this)
                    .setTitle("Abrir al encender la TV")
                    .setMessage("Ya está activado. Al encender, el launcher se abre solo unos segundos después del arranque.")
                    .setPositiveButton("Aceptar", null)
                    .show();
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            toast("Activá \"Lite Launcher\" en la lista y volvé con ATRÁS");
        } catch (Throwable t) {
            // Muchas TVs no tienen esa pantalla: se activa con un comando ADB
            new AlertDialog.Builder(this)
                    .setTitle("Activar desde la PC")
                    .setMessage("Esta TV no tiene la pantalla para dar el permiso. Conectate por ADB y escribí:\n\n"
                            + "adb shell appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow")
                    .setPositiveButton("Aceptar", null)
                    .show();
        }
    }

    private void applyQuality() {
        int q = store.quality();
        liteNow = safe || q == 2 || (q == 0 && isLowEnd());
        xmb.setLite(liteNow);
    }

    private void chooseQuality() {
        new AlertDialog.Builder(this).setTitle("Calidad gráfica")
                .setSingleChoiceItems(QUALITY_NAMES, store.quality(), (d, w) -> {
                    sfx.play(Sfx.OK);
                    store.setQuality(w);
                    applyQuality();
                    rebuild("quality");
                    d.dismiss();
                })
                .show();
    }

    // ============================================================== letras

    static final String[] WEIGHT_NAMES = {"Fina", "Normal", "Media", "Negrita"};
    static final String[] OUTLINE_NAMES = {"Sin contorno", "Suave", "Fuerte", "Máximo"};

    private static int clampIdx(int v, int n) { return v < 0 ? 0 : (v >= n ? n - 1 : v); }

    private void applyTextStyle() {
        xmb.setTextStyle(clampIdx(store.textWeight(), 4), clampIdx(store.textOutline(), 4), store.darkText());
    }

    private void showTextMenu() {
        List<String> opts = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        opts.add("Grosor: " + WEIGHT_NAMES[clampIdx(store.textWeight(), 4)]);
        acts.add(() -> pick("Grosor de las letras", WEIGHT_NAMES, store.textWeight(), w -> {
            store.setTextWeight(w);
            afterTextChange();
        }));
        opts.add("Contorno / intensidad: " + OUTLINE_NAMES[clampIdx(store.textOutline(), 4)]);
        acts.add(() -> pick("Contorno e intensidad", new String[]{
                "Sin contorno (lo más liviano)", "Suave (sombra)", "Fuerte (para fondos claros o con detalles)",
                "Máximo (se lee sobre cualquier imagen)"}, store.textOutline(), w -> {
            store.setTextOutline(w);
            afterTextChange();
        }));
        opts.add("Color: " + (store.darkText() ? "Negras" : "Blancas"));
        acts.add(() -> pick("Color de las letras", new String[]{"Blancas (contorno negro)", "Negras (contorno blanco)"},
                store.darkText() ? 1 : 0, w -> {
                    store.setDarkText(w == 1);
                    afterTextChange();
                }));
        opts.add("Restablecer letras");
        acts.add(() -> {
            store.setTextWeight(0);
            store.setTextOutline(1);
            store.setDarkText(false);
            afterTextChange();
        });
        menu("Letras", opts, acts);
    }

    private void afterTextChange() {
        applyTextStyle();
        rebuild("text");
        showTextMenu(); // volver al menú para seguir ajustando y ver el cambio al instante
    }

    interface IntCallback { void on(int v); }

    private void pick(String title, String[] names, int current, final IntCallback cb) {
        new AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(names, current, (d, w) -> {
                    sfx.play(Sfx.OK);
                    d.dismiss();
                    cb.on(w);
                })
                .setOnCancelListener(d -> sfx.play(Sfx.BACK))
                .show();
    }

    // ================================================================ tema

    private int themeIndex() {
        int t = store.theme();
        return t >= 0 && t < THEME_NAMES.length ? t : 0;
    }

    private void applyTheme() {
        int t = themeIndex();
        int color = t == 0 ? MONTH_COLORS[Calendar.getInstance().get(Calendar.MONTH)] : THEME_COLORS[t];
        xmb.setTheme(color);
    }

    private void chooseTheme() {
        new AlertDialog.Builder(this).setTitle("Tema de color")
                .setSingleChoiceItems(THEME_NAMES, themeIndex(), (d, w) -> {
                    sfx.play(Sfx.OK);
                    store.setTheme(w);
                    applyTheme();
                    rebuild("theme");
                    d.dismiss();
                })
                .show();
    }

    // ===================================================== fondo de pantalla

    private void showWallpaperMenu() {
        List<String> opts = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        opts.add("Elegir imagen del TV box (Descargas, Imágenes, USB)");
        acts.add(this::pickFromGallery);
        opts.add("Elegir con el explorador de archivos");
        acts.add(this::pickWithSystem);
        opts.add("Oscurecer imagen: " + store.wpDim() + "%");
        acts.add(this::chooseDim);
        opts.add("Quitar imagen (usar el tema de color)");
        acts.add(() -> {
            store.setWpMode("none");
            new File(getFilesDir(), "wallpaper.jpg").delete();
            applyWallpaper();
            rebuild("wp");
        });
        menu("Fondo de pantalla", opts, acts);
    }

    private void chooseDim() {
        final int[] vals = {0, 20, 35, 50, 65};
        String[] names = new String[vals.length];
        for (int i = 0; i < vals.length; i++) names[i] = vals[i] == 0 ? "Nada" : vals[i] + "%";
        new AlertDialog.Builder(this).setTitle("Oscurecer la imagen")
                .setItems(names, (d, w) -> { store.setWpDim(vals[w]); applyWallpaper(); })
                .show();
    }

    private void pickFromGallery() {
        String perm = Build.VERSION.SDK_INT >= 33
                ? "android.permission.READ_MEDIA_IMAGES"
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{perm}, REQ_PERM);
            return;
        }
        showImageList();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code != REQ_PERM) return;
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) showImageList();
        else toast("Sin permiso no puedo ver tus imágenes. Probá con el explorador de archivos.");
    }

    private void showImageList() {
        final List<Uri> uris = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        Uri base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String[] cols = {MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, "bucket_display_name"};
        try (Cursor c = getContentResolver().query(base, cols, null, null,
                MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (c != null) {
                while (c.moveToNext() && uris.size() < 300) {
                    long id = c.getLong(0);
                    String name = c.getString(1);
                    String folder = c.getString(2);
                    uris.add(ContentUris.withAppendedId(base, id));
                    names.add((folder != null ? folder + " / " : "") + (name != null ? name : ("imagen " + id)));
                }
            }
        } catch (Exception e) {
            toast("No pude leer las imágenes");
            return;
        }
        if (uris.isEmpty()) {
            toast("No encontré imágenes. Copiá una a Descargas o Imágenes (por ejemplo, con un pendrive).");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Elegí una imagen")
                .setItems(names.toArray(new String[0]), (d, w) -> importWallpaper(uris.get(w)))
                .show();
    }

    @SuppressWarnings("deprecation")
    private void pickWithSystem() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_DOC);
        } catch (ActivityNotFoundException e) {
            try {
                startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_DOC);
            } catch (ActivityNotFoundException e2) {
                toast("Este equipo no tiene explorador para elegir. Usá \"Elegir imagen del TV box\".");
            }
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == REQ_DOC && result == RESULT_OK && data != null && data.getData() != null) {
            importWallpaper(data.getData());
        }
    }

    /** Recorta la imagen a 16:9, la reduce a 1280x720 y la guarda dentro de la app. */
    private void importWallpaper(final Uri uri) {
        toast("Aplicando fondo…");
        new Thread(() -> {
            boolean ok;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(in, null, o);
                }
                if (o.outWidth <= 0 || o.outHeight <= 0) throw new IllegalStateException();
                int sample = 1;
                while (o.outWidth / (sample * 2) >= WP_W && o.outHeight / (sample * 2) >= WP_H) sample *= 2;

                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sample;
                Bitmap src;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    src = BitmapFactory.decodeStream(in, null, o2);
                }
                if (src == null) throw new IllegalStateException();

                Bitmap out = Bitmap.createBitmap(WP_W, WP_H, Bitmap.Config.RGB_565);
                float scale = Math.max((float) WP_W / src.getWidth(), (float) WP_H / src.getHeight());
                Matrix m = new Matrix();
                m.setScale(scale, scale);
                m.postTranslate((WP_W - src.getWidth() * scale) / 2f, (WP_H - src.getHeight() * scale) / 2f);
                new Canvas(out).drawBitmap(src, m, new Paint(Paint.FILTER_BITMAP_FLAG));
                src.recycle();

                File tmp = new File(getFilesDir(), "wallpaper.tmp");
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    out.compress(Bitmap.CompressFormat.JPEG, 90, fos);
                }
                out.recycle();
                File dst = new File(getFilesDir(), "wallpaper.jpg");
                dst.delete();
                ok = tmp.renameTo(dst);
            } catch (Exception | OutOfMemoryError e) {
                ok = false;
            }
            final boolean fok = ok;
            runOnUiThread(() -> {
                if (fok) {
                    store.setWpMode("image");
                    applyWallpaper();
                    rebuild("wp");
                } else {
                    toast("No se pudo usar esa imagen");
                }
            });
        }, "wallpaper").start();
    }

    private void applyWallpaper() {
        wallpaperShown = true;
        final File f = new File(getFilesDir(), "wallpaper.jpg");
        if (safe || !"image".equals(store.wpMode()) || !f.exists()) {
            xmb.setWallpaper(null, 0);
            return;
        }
        final int dimPct = store.wpDim();
        new Thread(() -> {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565; // la mitad de RAM que ARGB
            if (liteNow) o.inSampleSize = 2;             // modo liviano: 640x360, ~0,45 MB
            Bitmap b;
            try { b = BitmapFactory.decodeFile(f.getAbsolutePath(), o); } catch (OutOfMemoryError e) { b = null; }
            final Bitmap fb = b;
            runOnUiThread(() -> { if (fb != null) xmb.setWallpaper(fb, dimPct); });
        }, "wp-load").start();
    }

    // ============================================================= helpers

    private void updateClock() {
        long now = System.currentTimeMillis();
        String time = android.text.format.DateFormat.getTimeFormat(this).format(now);
        String d = android.text.format.DateFormat.format("EEEE d 'de' MMMM", now).toString();
        if (!d.isEmpty()) d = Character.toUpperCase(d.charAt(0)) + d.substring(1);
        xmb.setClock(time, d);
    }

    interface TextCallback { void on(String s); }

    private void askText(String title, String initial, final TextCallback cb) {
        final EditText et = new EditText(this);
        et.setSingleLine();
        et.setText(initial);
        et.setSelection(et.length());
        FrameLayout wrap = new FrameLayout(this);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        wrap.setPadding(pad, pad / 2, pad, 0);
        wrap.addView(et);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(wrap)
                .setPositiveButton("Aceptar", (d, w) -> {
                    String s = et.getText().toString().trim();
                    if (!s.isEmpty()) cb.on(s);
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void menu(String title, List<String> opts, final List<Runnable> acts) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(opts.toArray(new String[0]), (d, w) -> { sfx.play(Sfx.OK); acts.get(w).run(); })
                .setOnCancelListener(d -> sfx.play(Sfx.BACK))
                .show();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
