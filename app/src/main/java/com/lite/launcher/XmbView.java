package com.lite.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Interfaz estilo consola (XMB) dibujada a mano en un solo View.
 *
 * Optimizaciones:
 *  - Todo con Canvas, sin layouts; no se crean objetos mientras se dibuja.
 *  - Las medidas se escalan al tamaño real de pantalla (se ve igual en 720p y 1080p).
 *  - La ola se dibuja con líneas (drawLines), que la GPU procesa rápido incluso en
 *    TV boxes viejos; los caminos rellenos son lentos en Android 5–7.
 *  - Solo redibuja cuando algo se mueve; la ola va a 30 fps (20 fps en modo liviano)
 *    y se pausa cuando el launcher no se ve.
 */
final class XmbView extends View {

    static final int G_NONE = 0, G_SETTINGS = 1, G_PLAY = 2, G_GRID = 3, G_SYSTEM = 4, G_FOLDER = 5,
            G_PICTURE = 6, G_PALETTE = 7, G_WAVE = 8, G_EYE = 9, G_LIST = 10, G_EMPTY = 11,
            G_SOUND = 12, G_SPEED = 13, G_TEXT = 14;

    interface Listener {
        void onLaunch(Cat c, Entry e);
        void onOptions(Cat c, Entry e);
        void onSettingsButton();
    }

    static final class Cat {
        final String id;
        final String name;
        final int glyph;
        final List<Entry> items = new ArrayList<>();
        int sel;
        float cur;
        Cat(String id, String name, int glyph) { this.id = id; this.name = name; this.glyph = glyph; }
    }

    static final class Entry {
        final String key;
        final String title;
        final String subtitle;
        final int glyph;
        final Object tag;
        volatile Bitmap icon;
        boolean dim;
        CharSequence ell;
        Entry(String key, String title, String subtitle, int glyph, Object tag) {
            this.key = key; this.title = title; this.subtitle = subtitle; this.glyph = glyph; this.tag = tag;
        }
    }

    private final List<Cat> cats = new ArrayList<>();
    private int catSel;
    private float catCur;
    private Listener listener;
    private Sfx sfx;

    private final Paint bgPaint = new Paint();
    private final Paint waveLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hlPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint small = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint measure = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    /** Pincel para el contorno de las letras (modo fuerte/máximo). */
    private final TextPaint outline = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    // Estilo de letras elegido por el usuario
    private int textWeight = 0;      // 0 fina, 1 normal, 2 media, 3 negrita
    private int textOutline = 1;     // 0 nada, 1 suave, 2 fuerte, 3 máximo
    private boolean darkText = false;
    private int fg = Color.WHITE;
    private float glyphWeight = 1f;
    private final Path gpath = new Path();
    private final RectF rf = new RectF();

    private int themeColor = 0xFF2E6FC2;
    private boolean waves = true;
    private boolean running = true;
    private boolean lite = false;
    private float phase;
    private long lastT;

    private Bitmap wallpaper;
    private int dimColor;

    private String clockText = "", dateText = "";
    private boolean centerDown, longFired;
    private boolean topFocus;

    // Medidas: u = 1 "punto" de una pantalla de referencia de 960x540
    private int w, h;
    private float u = 1f;
    private float catX, barY, catGap, itemGap, belowY, aboveY, extra, boxW, boxH, textX, textAvail;
    private float gearX, gearY;

    // Buffers de la ola (se reservan una vez)
    private float waveStep;
    private int cols;
    private float[] topY = new float[0], botY = new float[0], pts = new float[0];

    private final Runnable waveTick = new Runnable() {
        @Override public void run() { invalidate(); }
    };

    XmbView(Context c) {
        super(c);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setSoundEffectsEnabled(false); // usamos nuestros propios sonidos

        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeJoin(Paint.Join.ROUND);
        applyTextStyle();

        glyphPaint.setStyle(Paint.Style.STROKE);
        glyphPaint.setStrokeCap(Paint.Cap.ROUND);
        glyphPaint.setStrokeJoin(Paint.Join.ROUND);

        hlPaint.setColor(Color.WHITE);

        waveLine.setColor(Color.WHITE);
        waveLine.setStyle(Paint.Style.STROKE);
        waveLine.setStrokeCap(Paint.Cap.ROUND);
    }

    // ================================================================ API

    void setListener(Listener l) { listener = l; }

    void setSfx(Sfx s) { sfx = s; }

    List<Cat> cats() { return cats; }

    Cat selectedCat() { return cats.isEmpty() ? null : cats.get(catSel); }

    Entry selectedEntry() {
        Cat c = selectedCat();
        return c == null || c.items.isEmpty() ? null : c.items.get(c.sel);
    }

    void setCategories(List<Cat> list, int catIndex, boolean animate) {
        cats.clear();
        cats.addAll(list);
        catSel = clamp(catIndex, 0, Math.max(0, cats.size() - 1));
        if (!animate) catCur = catSel;
        invalidate();
    }

    void select(int cat, int item, boolean animate) {
        if (cats.isEmpty()) return;
        catSel = clamp(cat, 0, cats.size() - 1);
        Cat c = cats.get(catSel);
        c.sel = clamp(item, 0, Math.max(0, c.items.size() - 1));
        if (!animate) { catCur = catSel; c.cur = c.sel; }
        topFocus = false;
        invalidate();
    }

    /** Si el botón de ajustes de arriba tiene el foco, lo suelta. */
    boolean leaveTop() {
        if (!topFocus) return false;
        topFocus = false;
        invalidate();
        return true;
    }

    void setTheme(int color) {
        if (color == themeColor) return;
        themeColor = color;
        updateShader();
        invalidate();
    }

    void setWaves(boolean on) { waves = on; removeCallbacks(waveTick); invalidate(); }

    /** Grosor (0-3), contorno/intensidad (0-3) y color (blanco o negro) de las letras. */
    void setTextStyle(int weight, int outlineLevel, boolean dark) {
        textWeight = weight;
        textOutline = outlineLevel;
        darkText = dark;
        applyTextStyle();
        for (Cat c : cats) for (Entry e : c.items) e.ell = null;
        invalidate();
    }

    private void applyTextStyle() {
        Typeface tf;
        switch (textWeight) {
            case 1: tf = Typeface.create("sans-serif", Typeface.NORMAL); glyphWeight = 1.1f; break;
            case 2: tf = Typeface.create("sans-serif-medium", Typeface.NORMAL); glyphWeight = 1.25f; break;
            case 3: tf = Typeface.create("sans-serif", Typeface.BOLD); glyphWeight = 1.45f; break;
            default: tf = Typeface.create("sans-serif-light", Typeface.NORMAL); glyphWeight = 1f; break;
        }
        title.setTypeface(tf);
        small.setTypeface(tf);
        measure.setTypeface(tf);
        outline.setTypeface(tf);

        fg = darkText ? Color.BLACK : Color.WHITE;
        int halo = darkText ? Color.WHITE : Color.BLACK;
        title.setColor(fg);
        small.setColor(fg);
        glyphPaint.setColor(fg);
        outline.setColor(halo);

        // Sombra: suave = sombra difusa; fuerte/máximo = sombra + contorno
        int sh;
        float rad;
        switch (textOutline) {
            case 0: sh = 0; rad = 0; break;
            case 1: sh = lite ? 0 : 0x80; rad = 3; break;     // en modo liviano, la suave se omite
            case 2: sh = 0xC0; rad = 4; break;
            default: sh = 0xF0; rad = 5; break;
        }
        if (sh == 0) {
            title.clearShadowLayer();
            small.clearShadowLayer();
        } else {
            int col = (sh << 24) | (halo & 0x00FFFFFF);
            title.setShadowLayer(rad * u, 0, u, col);
            small.setShadowLayer(rad * u, 0, u, col);
        }
        outline.setStrokeWidth(textOutline >= 3 ? 3.2f * u : 2f * u);
    }

    /** Dibuja texto con contorno si está activado (fuerte o máximo). */
    private void text(Canvas c, CharSequence s, float x, float y, TextPaint p) {
        if (textOutline >= 2) {
            outline.setTextSize(p.getTextSize());
            outline.setTextAlign(p.getTextAlign());
            outline.setAlpha(Math.min(255, (int) (p.getAlpha() * (textOutline >= 3 ? 1f : 0.75f))));
            c.drawText(s, 0, s.length(), x, y, outline);
        }
        c.drawText(s, 0, s.length(), x, y, p);
    }

    void setLite(boolean l) {
        lite = l;
        applySizes();
        invalidate();
    }

    void setRunning(boolean r) {
        running = r;
        if (!r) removeCallbacks(waveTick);
        else { lastT = 0; invalidate(); }
    }

    void setWallpaper(Bitmap b, int dimPercent) {
        wallpaper = b;
        dimColor = Color.argb(dimPercent * 255 / 100, 0, 0, 0);
        invalidate();
    }

    void setClock(String time, String date) {
        clockText = time;
        dateText = date;
        invalidate();
    }

    // ============================================================= medidas

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        w = nw;
        h = nh;
        applySizes();
        updateShader();
    }

    private void applySizes() {
        if (w <= 0 || h <= 0) return;
        u = Math.min(w / 960f, h / 540f);
        catX = w * 0.22f;
        barY = h * 0.30f;
        catGap = 150 * u;
        itemGap = 84 * u;
        boxW = 120 * u;
        boxH = 68 * u;
        belowY = barY + 118 * u;
        aboveY = barY - 100 * u;
        extra = 22 * u;
        textX = boxW * 0.5f + 20 * u;
        measure.setTextSize(22 * u);
        small.setTextSize(14 * u);
        textAvail = w - (catX + textX) - 48 * u;
        waveLine.setStrokeWidth(Math.max(1f, 1.3f * u));

        applyTextStyle();

        waveStep = (lite ? 32 : 20) * u;
        cols = (int) (w / waveStep) + 3;
        topY = new float[cols];
        botY = new float[cols];
        pts = new float[(cols - 1) * 4];

        for (Cat c : cats) for (Entry e : c.items) e.ell = null;
    }

    private void updateShader() {
        if (h <= 0) return;
        bgPaint.setShader(new LinearGradient(0, 0, w * 0.25f, h,
                new int[]{mix(themeColor, Color.WHITE, 0.18f), themeColor, mix(themeColor, Color.BLACK, 0.62f)},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
    }

    // ============================================================== dibujo

    @Override
    protected void onDraw(Canvas canvas) {
        try {
            drawFrame(canvas);
        } catch (RuntimeException e) {
            // Nunca cerrar el launcher por un error de dibujo: al menos fondo liso
            canvas.drawColor(0xFF101418);
        }
    }

    private void drawFrame(Canvas canvas) {
        if (w <= 0) return;
        long now = SystemClock.uptimeMillis();
        long dt = now - lastT;
        if (lastT == 0 || dt <= 0 || dt > 100) dt = 16;
        lastT = now;

        boolean anim = step(dt);
        if (waves && running) phase += dt * 0.00045f;

        if (wallpaper != null) {
            rf.set(0, 0, w, h);
            bmpPaint.setAlpha(255);
            canvas.drawBitmap(wallpaper, null, rf, bmpPaint);
            if (Color.alpha(dimColor) > 0) canvas.drawColor(dimColor);
        } else {
            canvas.drawRect(0, 0, w, h, bgPaint);
        }
        if (waves) drawWaves(canvas);

        drawItems(canvas);
        drawCategories(canvas);
        drawTopBar(canvas);

        if (anim) {
            postInvalidateOnAnimation();
        } else if (waves && running) {
            removeCallbacks(waveTick);
            postDelayed(waveTick, lite ? 50 : 33);
        }
    }

    private boolean step(long dt) {
        float k = 1f - (float) Math.exp(-dt / 70.0);
        boolean anim = false;
        float d = catSel - catCur;
        if (Math.abs(d) > 0.002f) { catCur += d * k; anim = true; } else catCur = catSel;
        for (int i = 0; i < cats.size(); i++) {
            Cat c = cats.get(i);
            float e = c.sel - c.cur;
            if (Math.abs(e) > 0.002f) { c.cur += e * k; anim = true; } else c.cur = c.sel;
        }
        return anim;
    }

    /** Ola: cintas hechas de hilos finos que se tuercen, como la de la consola. */
    private void drawWaves(Canvas canvas) {
        int waveCount = lite ? 2 : 3;
        int lines = lite ? 5 : 9;
        for (int wv = 0; wv < waveCount; wv++) {
            float base = h * (0.58f + wv * 0.05f);
            float amp = h * (0.055f - wv * 0.012f);
            float k = (float) (2 * Math.PI / (w * (1.15f + wv * 0.4f)));
            float ph = phase * (1f + wv * 0.55f) + wv * 1.7f;
            float thick = h * (0.035f + wv * 0.012f);
            for (int i = 0; i < cols; i++) {
                float x = i * waveStep;
                topY[i] = base + amp * (float) Math.sin(x * k + ph);
                botY[i] = base + thick + amp * 0.75f * (float) Math.sin(x * k * 1.12f + ph * 1.3f + 0.9f);
            }
            for (int l = 0; l < lines; l++) {
                float t = (float) l / (lines - 1);
                float edge = Math.abs(t - 0.5f) * 2f;
                waveLine.setAlpha((int) (16 + 44 * edge * edge));
                int n = 0;
                for (int i = 0; i < cols - 1; i++) {
                    pts[n++] = i * waveStep;
                    pts[n++] = topY[i] + (botY[i] - topY[i]) * t;
                    pts[n++] = (i + 1) * waveStep;
                    pts[n++] = topY[i + 1] + (botY[i + 1] - topY[i + 1]) * t;
                }
                canvas.drawLines(pts, 0, n, waveLine);
            }
        }
    }

    private void drawCategories(Canvas canvas) {
        float gs = 44 * u;
        title.setTextAlign(Paint.Align.CENTER);
        title.setTextSize(16 * u);
        for (int i = 0; i < cats.size(); i++) {
            float off = i - catCur;
            float x = catX + off * catGap;
            if (x < -catGap || x > w + catGap) continue;
            float s = clamp01(1f - Math.abs(off));
            float scale = 0.78f + 0.36f * s;
            int a = (int) ((150 + 105 * s) * (topFocus ? 0.6f : 1f));
            drawGlyph(canvas, cats.get(i).glyph, x, barY, gs * scale, a);
            if (s > 0.02f) {
                title.setAlpha((int) (255 * s));
                text(canvas, cats.get(i).name, x, barY + gs * 0.62f + 22 * u, title);
            }
        }
    }

    private float itemY(float d) {
        if (d >= 0) return belowY + d * itemGap + extra * Math.min(d, 1f);
        if (d >= -1) return belowY + d * (belowY - aboveY);
        return aboveY + (d + 1) * itemGap;
    }

    private void drawItems(Canvas canvas) {
        title.setTextAlign(Paint.Align.LEFT);
        for (int i = 0; i < cats.size(); i++) {
            float off = i - catCur;
            if (Math.abs(off) >= 1f) continue;
            float ca = (1f - Math.abs(off)) * (topFocus ? 0.6f : 1f);
            float x = catX + off * catGap;
            Cat c = cats.get(i);
            int from = Math.max(0, (int) Math.floor(c.cur) - 5);
            int to = Math.min(c.items.size() - 1, (int) Math.ceil(c.cur) + 8);
            for (int j = from; j <= to; j++) {
                Entry e = c.items.get(j);
                float d = j - c.cur;
                float y = itemY(d);
                if (y < -boxH || y > h + boxH) continue;
                float s = clamp01(1f - Math.abs(d));
                float scale = 0.7f + 0.3f * s;
                int alpha = (int) ((e.dim ? 0.45f : 1f) * ca * (140 + 115 * s));

                Bitmap icon = e.icon;
                if (icon != null) {
                    float bw = boxW * scale, bh = boxH * scale;
                    float f = Math.min(bw / icon.getWidth(), bh / icon.getHeight());
                    float iw = icon.getWidth() * f * 0.5f, ih = icon.getHeight() * f * 0.5f;
                    rf.set(x - iw, y - ih, x + iw, y + ih);
                    bmpPaint.setAlpha(alpha);
                    canvas.drawBitmap(icon, null, rf, bmpPaint);
                } else if (e.glyph != G_NONE) {
                    drawGlyph(canvas, e.glyph, x, y, 40 * u * scale, alpha);
                }

                if (e.ell == null) e.ell = TextUtils.ellipsize(e.title, measure, textAvail, TextUtils.TruncateAt.END);
                float tx = x + textX * scale;
                title.setTextSize((17 + 5 * s) * u);
                title.setAlpha(alpha);
                if (e.subtitle != null && s > 0.05f) {
                    text(canvas, e.ell, tx, y - 2 * u, title);
                    small.setAlpha((int) (alpha * s * 0.85f));
                    text(canvas, e.subtitle, tx, y + 20 * u, small);
                } else {
                    text(canvas, e.ell, tx, y + title.getTextSize() * 0.35f, title);
                }
            }
        }
    }

    /** Reloj, fecha, botón de ajustes (engranaje) y ayudas de botones. */
    private void drawTopBar(Canvas canvas) {
        float rx = w - 48 * u;
        title.setTextAlign(Paint.Align.RIGHT);
        title.setTextSize(28 * u);
        title.setAlpha(255);
        text(canvas, clockText, rx, 58 * u, title);
        small.setTextAlign(Paint.Align.RIGHT);
        small.setAlpha(200);
        text(canvas, dateText, rx, 80 * u, small);

        float cw = title.measureText(clockText);
        gearX = rx - cw - 40 * u;
        gearY = 48 * u;
        if (topFocus) {
            hlPaint.setAlpha(70);
            canvas.drawCircle(gearX, gearY, 24 * u, hlPaint);
        }
        drawGlyph(canvas, G_SETTINGS, gearX, gearY, (topFocus ? 38 : 32) * u, topFocus ? 255 : 200);

        small.setAlpha(150);
        text(canvas, topFocus ? "OK  Abrir ajustes      ▼  Volver"
                        : "OK  Abrir      MENÚ  Opciones      ▲  Ajustes",
                rx, h - 28 * u, small);
        small.setTextAlign(Paint.Align.LEFT);
    }

    // ============================================================== íconos

    private void drawGlyph(Canvas c, int g, float cx, float cy, float size, int alpha) {
        Paint p = glyphPaint;
        p.setAlpha(alpha);
        p.setStrokeWidth(Math.max(2f, size * 0.065f * glyphWeight));
        float r = size * 0.5f;
        switch (g) {
            case G_SETTINGS: {
                c.drawCircle(cx, cy, r * 0.32f, p);
                c.drawCircle(cx, cy, r * 0.62f, p);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    float co = (float) Math.cos(a), si = (float) Math.sin(a);
                    c.drawLine(cx + co * r * 0.62f, cy + si * r * 0.62f, cx + co * r * 0.92f, cy + si * r * 0.92f, p);
                }
                break;
            }
            case G_PLAY: {
                c.drawCircle(cx, cy, r * 0.9f, p);
                gpath.rewind();
                gpath.moveTo(cx - r * 0.28f, cy - r * 0.42f);
                gpath.lineTo(cx + r * 0.45f, cy);
                gpath.lineTo(cx - r * 0.28f, cy + r * 0.42f);
                gpath.close();
                c.drawPath(gpath, p);
                break;
            }
            case G_GRID: {
                float q = r * 0.38f, gap = r * 0.12f, rad = r * 0.1f;
                for (int i = 0; i < 4; i++) {
                    float ox = (i % 2 == 0) ? -gap - q * 2 : gap;
                    float oy = (i < 2) ? -gap - q * 2 : gap;
                    rf.set(cx + ox, cy + oy, cx + ox + q * 2, cy + oy + q * 2);
                    c.drawRoundRect(rf, rad, rad, p);
                }
                break;
            }
            case G_SYSTEM: {
                rf.set(cx - r * 0.5f, cy - r * 0.5f, cx + r * 0.5f, cy + r * 0.5f);
                c.drawRoundRect(rf, r * 0.08f, r * 0.08f, p);
                rf.set(cx - r * 0.2f, cy - r * 0.2f, cx + r * 0.2f, cy + r * 0.2f);
                c.drawRect(rf, p);
                for (int i = -1; i <= 1; i++) {
                    float o = i * r * 0.28f;
                    c.drawLine(cx + o, cy - r * 0.5f, cx + o, cy - r * 0.8f, p);
                    c.drawLine(cx + o, cy + r * 0.5f, cx + o, cy + r * 0.8f, p);
                    c.drawLine(cx - r * 0.5f, cy + o, cx - r * 0.8f, cy + o, p);
                    c.drawLine(cx + r * 0.5f, cy + o, cx + r * 0.8f, cy + o, p);
                }
                break;
            }
            case G_FOLDER: {
                gpath.rewind();
                gpath.moveTo(cx - r * 0.85f, cy - r * 0.55f);
                gpath.lineTo(cx - r * 0.3f, cy - r * 0.55f);
                gpath.lineTo(cx - r * 0.15f, cy - r * 0.38f);
                gpath.lineTo(cx + r * 0.85f, cy - r * 0.38f);
                gpath.lineTo(cx + r * 0.85f, cy + r * 0.6f);
                gpath.lineTo(cx - r * 0.85f, cy + r * 0.6f);
                gpath.close();
                c.drawPath(gpath, p);
                break;
            }
            case G_PICTURE: {
                rf.set(cx - r * 0.85f, cy - r * 0.62f, cx + r * 0.85f, cy + r * 0.62f);
                c.drawRoundRect(rf, r * 0.08f, r * 0.08f, p);
                gpath.rewind();
                gpath.moveTo(cx - r * 0.7f, cy + r * 0.45f);
                gpath.lineTo(cx - r * 0.2f, cy - r * 0.1f);
                gpath.lineTo(cx + r * 0.15f, cy + r * 0.25f);
                gpath.lineTo(cx + r * 0.35f, cy + r * 0.05f);
                gpath.lineTo(cx + r * 0.7f, cy + r * 0.45f);
                c.drawPath(gpath, p);
                c.drawCircle(cx + r * 0.4f, cy - r * 0.3f, r * 0.12f, p);
                break;
            }
            case G_PALETTE: {
                c.drawCircle(cx, cy, r * 0.85f, p);
                c.drawCircle(cx - r * 0.35f, cy - r * 0.25f, r * 0.13f, p);
                c.drawCircle(cx + r * 0.1f, cy - r * 0.45f, r * 0.13f, p);
                c.drawCircle(cx + r * 0.42f, cy - r * 0.05f, r * 0.13f, p);
                c.drawCircle(cx - r * 0.15f, cy + r * 0.38f, r * 0.18f, p);
                break;
            }
            case G_WAVE: {
                gpath.rewind();
                for (int i = 0; i <= 20; i++) {
                    float t = i / 20f;
                    float x = cx - r * 0.9f + t * r * 1.8f;
                    float y = cy + (float) Math.sin(t * Math.PI * 2) * r * 0.35f;
                    if (i == 0) gpath.moveTo(x, y); else gpath.lineTo(x, y);
                }
                c.drawPath(gpath, p);
                break;
            }
            case G_EYE: {
                gpath.rewind();
                gpath.moveTo(cx - r * 0.9f, cy);
                gpath.quadTo(cx, cy - r * 0.9f, cx + r * 0.9f, cy);
                gpath.quadTo(cx, cy + r * 0.9f, cx - r * 0.9f, cy);
                c.drawPath(gpath, p);
                c.drawCircle(cx, cy, r * 0.25f, p);
                break;
            }
            case G_LIST: {
                for (int i = -1; i <= 1; i++) {
                    float y = cy + i * r * 0.5f;
                    c.drawCircle(cx - r * 0.7f, y, r * 0.06f, p);
                    c.drawLine(cx - r * 0.4f, y, cx + r * 0.8f, y, p);
                }
                break;
            }
            case G_SOUND: {
                gpath.rewind();
                gpath.moveTo(cx - r * 0.8f, cy - r * 0.25f);
                gpath.lineTo(cx - r * 0.45f, cy - r * 0.25f);
                gpath.lineTo(cx - r * 0.05f, cy - r * 0.6f);
                gpath.lineTo(cx - r * 0.05f, cy + r * 0.6f);
                gpath.lineTo(cx - r * 0.45f, cy + r * 0.25f);
                gpath.lineTo(cx - r * 0.8f, cy + r * 0.25f);
                gpath.close();
                c.drawPath(gpath, p);
                rf.set(cx - r * 0.25f, cy - r * 0.45f, cx + r * 0.45f, cy + r * 0.45f);
                c.drawArc(rf, -50, 100, false, p);
                rf.set(cx - r * 0.35f, cy - r * 0.8f, cx + r * 0.85f, cy + r * 0.8f);
                c.drawArc(rf, -50, 100, false, p);
                break;
            }
            case G_SPEED: {
                rf.set(cx - r * 0.85f, cy - r * 0.75f, cx + r * 0.85f, cy + r * 0.95f);
                c.drawArc(rf, 180, 180, false, p);
                c.drawLine(cx, cy + r * 0.1f, cx + r * 0.5f, cy - r * 0.4f, p);
                c.drawCircle(cx, cy + r * 0.1f, r * 0.08f, p);
                break;
            }
            case G_TEXT: {
                // letra "A" con subrayado
                c.drawLine(cx - r * 0.55f, cy + r * 0.45f, cx, cy - r * 0.7f, p);
                c.drawLine(cx, cy - r * 0.7f, cx + r * 0.55f, cy + r * 0.45f, p);
                c.drawLine(cx - r * 0.3f, cy, cx + r * 0.3f, cy, p);
                c.drawLine(cx - r * 0.8f, cy + r * 0.75f, cx + r * 0.8f, cy + r * 0.75f, p);
                break;
            }
            case G_EMPTY: {
                c.drawCircle(cx, cy, r * 0.5f, p);
                break;
            }
            default:
                break;
        }
    }

    // ============================================================ controles

    @Override
    public boolean onKeyDown(int code, KeyEvent ev) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (topFocus) leaveTop();
                moveCat(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (topFocus) leaveTop();
                moveCat(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP: {
                if (topFocus) return true;
                Cat c = selectedCat();
                if (c == null || c.sel == 0) {
                    if (ev.getRepeatCount() == 0) {   // solo con un toque, no al mantener
                        topFocus = true;
                        play(Sfx.MOVE);
                        invalidate();
                    }
                } else {
                    moveItem(-1);
                }
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (topFocus) {
                    topFocus = false;
                    play(Sfx.MOVE);
                    invalidate();
                } else {
                    moveItem(1);
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BUTTON_SELECT:
                if (ev.getRepeatCount() == 0) {
                    centerDown = true;
                    longFired = false;
                } else if (centerDown && !longFired && ev.getEventTime() - ev.getDownTime() >= 550) {
                    longFired = true;
                    fireOptions();
                }
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_BUTTON_Y:
                if (ev.getRepeatCount() == 0) fireOptions();
                return true;
            case KeyEvent.KEYCODE_SETTINGS:
                if (ev.getRepeatCount() == 0) fireSettings();
                return true;
            default:
                return super.onKeyDown(code, ev);
        }
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent ev) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BUTTON_SELECT:
                if (centerDown && !longFired) {
                    if (topFocus) fireSettings(); else fireLaunch();
                }
                centerDown = false;
                return true;
            default:
                return super.onKeyUp(code, ev);
        }
    }

    /** Toque o mouse aéreo. */
    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev.getAction() != MotionEvent.ACTION_UP) return true;
        float x = ev.getX(), y = ev.getY();
        if (Math.hypot(x - gearX, y - gearY) < 34 * u) { fireSettings(); return true; }
        if (Math.abs(y - barY) < 50 * u) {
            int idx = Math.round((x - catX) / catGap + catCur);
            if (idx >= 0 && idx < cats.size() && idx != catSel) {
                catSel = idx;
                topFocus = false;
                play(Sfx.CAT);
                invalidate();
            }
            return true;
        }
        Cat c = selectedCat();
        if (c == null || c.items.isEmpty()) return true;
        int best = -1;
        float bestD = itemGap * 0.5f;
        for (int j = 0; j < c.items.size(); j++) {
            float dd = Math.abs(itemY(j - c.cur) - y);
            if (dd < bestD) { bestD = dd; best = j; }
        }
        if (best < 0) return true;
        topFocus = false;
        if (best == c.sel) performClick();
        else { c.sel = best; play(Sfx.MOVE); invalidate(); }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        fireLaunch();
        return true;
    }

    private void moveCat(int dir) {
        int n = clamp(catSel + dir, 0, cats.size() - 1);
        if (n == catSel) return;
        catSel = n;
        play(Sfx.CAT);
        invalidate();
    }

    private void moveItem(int dir) {
        Cat c = selectedCat();
        if (c == null) return;
        int n = clamp(c.sel + dir, 0, c.items.size() - 1);
        if (n == c.sel) return;
        c.sel = n;
        play(Sfx.MOVE);
        invalidate();
    }

    private void fireLaunch() {
        Entry e = selectedEntry();
        if (e != null && listener != null) {
            play(Sfx.OK);
            listener.onLaunch(selectedCat(), e);
        }
    }

    private void fireOptions() {
        if (topFocus) { fireSettings(); return; }
        Cat c = selectedCat();
        if (c != null && listener != null) {
            play(Sfx.MENU);
            listener.onOptions(c, selectedEntry());
        }
    }

    private void fireSettings() {
        if (listener != null) {
            play(Sfx.OK);
            listener.onSettingsButton();
        }
    }

    private void play(int s) { if (sfx != null) sfx.play(s); }

    // ============================================================= helpers

    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }

    private static float clamp01(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }

    private static int mix(int a, int b, float t) {
        int r = (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t);
        int g = (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t);
        int bl = (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
        return Color.rgb(r, g, bl);
    }
}
