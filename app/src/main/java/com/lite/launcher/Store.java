package com.lite.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Guarda secciones, asignación de apps, orden, apps ocultas y fondo. */
final class Store {

    static final String ENT = "ent";
    static final String APP = "app";
    static final String SYS = "sys";

    static final class Section {
        final String id;
        String name;
        Section(String id, String name) { this.id = id; this.name = name; }
    }

    private final SharedPreferences p;
    final List<Section> sections = new ArrayList<>();
    /** paquete -> id de sección (solo las apps que moviste a mano) */
    final Map<String, String> assign = new HashMap<>();
    /** id de sección -> orden de paquetes elegido a mano */
    final Map<String, List<String>> order = new HashMap<>();

    Store(Context c) {
        p = c.getSharedPreferences("lite", Context.MODE_PRIVATE);
        load();
    }

    // ------------------------------------------------------------ secciones

    private void defaults() {
        sections.clear();
        sections.add(new Section(ENT, "Entretenimiento"));
        sections.add(new Section(APP, "Aplicaciones"));
        sections.add(new Section(SYS, "Sistema"));
    }

    private void load() {
        sections.clear();
        assign.clear();
        order.clear();
        try {
            String s = p.getString("sections", null);
            if (s != null) {
                JSONArray a = new JSONArray(s);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    sections.add(new Section(o.getString("id"), o.getString("name")));
                }
            }
            JSONObject as = new JSONObject(p.getString("assign", "{}"));
            for (Iterator<String> it = as.keys(); it.hasNext(); ) {
                String k = it.next();
                assign.put(k, as.getString(k));
            }
            JSONObject or = new JSONObject(p.getString("order", "{}"));
            for (Iterator<String> it = or.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONArray arr = or.getJSONArray(k);
                List<String> l = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) l.add(arr.getString(i));
                order.put(k, l);
            }
        } catch (Exception e) {
            sections.clear();
            assign.clear();
            order.clear();
        }
        if (sections.isEmpty()) defaults();
    }

    void save() {
        try {
            JSONArray a = new JSONArray();
            for (Section s : sections) {
                a.put(new JSONObject().put("id", s.id).put("name", s.name));
            }
            JSONObject as = new JSONObject();
            for (Map.Entry<String, String> e : assign.entrySet()) as.put(e.getKey(), e.getValue());
            JSONObject or = new JSONObject();
            for (Map.Entry<String, List<String>> e : order.entrySet()) {
                or.put(e.getKey(), new JSONArray(e.getValue()));
            }
            p.edit()
                    .putString("sections", a.toString())
                    .putString("assign", as.toString())
                    .putString("order", or.toString())
                    .apply();
        } catch (Exception ignored) { }
    }

    Section find(String id) {
        if (id == null) return null;
        for (Section s : sections) if (s.id.equals(id)) return s;
        return null;
    }

    void addSection(String name) {
        sections.add(new Section("s" + System.currentTimeMillis(), name));
        save();
    }

    void moveSection(int index, int dir) {
        int to = index + dir;
        if (index < 0 || to < 0 || to >= sections.size()) return;
        Collections.swap(sections, index, to);
        save();
    }

    /** Borra la sección; sus apps vuelven a su sección automática. */
    boolean removeSection(String id) {
        if (sections.size() <= 1) return false;
        Section s = find(id);
        if (s == null) return false;
        sections.remove(s);
        for (Iterator<Map.Entry<String, String>> it = assign.entrySet().iterator(); it.hasNext(); ) {
            if (id.equals(it.next().getValue())) it.remove();
        }
        order.remove(id);
        save();
        return true;
    }

    void resetSections() {
        defaults();
        assign.clear();
        order.clear();
        save();
    }

    // ------------------------------------------------------------- ocultas

    Set<String> hidden() {
        return new HashSet<>(p.getStringSet("hidden", Collections.<String>emptySet()));
    }

    void setHidden(Set<String> s) {
        p.edit().putStringSet("hidden", s).apply();
    }

    // --------------------------------------------------------------- fondo

    /** "none" (usa el tema de color) o "image" */
    String wpMode() { return p.getString("wp_mode", "none"); }
    void setWpMode(String m) { p.edit().putString("wp_mode", m).apply(); }

    /** 0 = según el mes (como PS3); 1..n = color fijo */
    int theme() { return p.getInt("theme", 0); }
    void setTheme(int t) { p.edit().putInt("theme", t).apply(); }

    boolean waves() { return p.getBoolean("waves", true); }
    void setWaves(boolean on) { p.edit().putBoolean("waves", on).apply(); }

    boolean sounds() { return p.getBoolean("sounds", true); }
    void setSounds(boolean on) { p.edit().putBoolean("sounds", on).apply(); }

    /** Letras: grosor 0-3 (fina, normal, media, negrita) */
    int textWeight() { return p.getInt("text_weight", 0); }
    void setTextWeight(int v) { p.edit().putInt("text_weight", v).apply(); }

    /** Letras: contorno/intensidad 0-3 (nada, suave, fuerte, máximo) */
    int textOutline() { return p.getInt("text_outline", 1); }
    void setTextOutline(int v) { p.edit().putInt("text_outline", v).apply(); }

    /** Letras: false = blancas, true = negras */
    boolean darkText() { return p.getBoolean("text_dark", false); }
    void setDarkText(boolean v) { p.edit().putBoolean("text_dark", v).apply(); }

    /** 0 = automática, 1 = alta, 2 = liviana */
    int quality() { return p.getInt("quality", 0); }
    void setQuality(int q) { p.edit().putInt("quality", q).apply(); }

    /** Oscurecimiento del fondo en %, para que se lean los textos. */
    int wpDim() { return p.getInt("wp_dim", 35); }
    void setWpDim(int d) { p.edit().putInt("wp_dim", d).apply(); }
}
