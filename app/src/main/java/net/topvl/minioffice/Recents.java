package net.topvl.minioffice;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Recently opened files, stored in SharedPreferences. */
public final class Recents {
    private Recents() {
    }

    private static final int MAX = 40;

    public static final class Item {
        public String uri, name, kind;
        public long time;
    }

    public static List<Item> load(Context c) {
        List<Item> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(Ui.prefs(c).getString("recent", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Item it = new Item();
                it.uri = o.getString("u");
                it.name = o.optString("n");
                it.kind = o.optString("k", FileKind.UNKNOWN.name());
                it.time = o.optLong("t");
                out.add(it);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void store(Context c, List<Item> items) {
        JSONArray a = new JSONArray();
        try {
            for (Item it : items) {
                JSONObject o = new JSONObject();
                o.put("u", it.uri);
                o.put("n", it.name);
                o.put("k", it.kind);
                o.put("t", it.time);
                a.put(o);
            }
        } catch (Exception ignored) {
        }
        Ui.prefs(c).edit().putString("recent", a.toString()).apply();
    }

    public static void add(Context c, Uri uri, String name, FileKind kind) {
        if (uri == null) return;
        List<Item> items = load(c);
        String u = uri.toString();
        for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).uri.equals(u)) items.remove(i);
        Item it = new Item();
        it.uri = u;
        it.name = name;
        it.kind = kind.name();
        it.time = System.currentTimeMillis();
        items.add(0, it);
        while (items.size() > MAX) items.remove(items.size() - 1);
        store(c, items);
    }

    public static void remove(Context c, String uri) {
        List<Item> items = load(c);
        for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).uri.equals(uri)) items.remove(i);
        store(c, items);
    }

    public static void clear(Context c) {
        store(c, new ArrayList<>());
    }
}
