package pl.nfc.narzedzia;

import android.content.Context;
import android.content.SharedPreferences;
import android.nfc.NdefMessage;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Zapisane zestawy rekordów („Moje tagi”), trzymane w pamięci telefonu. */
public final class Store {

    public static final class Saved {
        public final String name;
        public final byte[] ndef;
        public final long time;

        Saved(String name, byte[] ndef, long time) { this.name = name; this.ndef = ndef; this.time = time; }

        public NdefMessage message() throws Exception { return new NdefMessage(ndef); }
    }

    private static final String PREFS = "zapisane_tagi";
    private static final String KEY = "lista";

    private final SharedPreferences prefs;

    public Store(Context c) {
        prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public List<Saved> all() {
        List<Saved> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Saved(o.getString("n"), Base64.decode(o.getString("d"), Base64.NO_WRAP), o.optLong("t")));
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void saveAll(List<Saved> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Saved s : list) {
                JSONObject o = new JSONObject();
                o.put("n", s.name);
                o.put("d", Base64.encodeToString(s.ndef, Base64.NO_WRAP));
                o.put("t", s.time);
                arr.put(o);
            }
        } catch (Exception ignored) {}
        prefs.edit().putString(KEY, arr.toString()).apply();
    }

    public void add(String name, NdefMessage msg) {
        List<Saved> l = all();
        l.add(0, new Saved(name, msg.toByteArray(), System.currentTimeMillis()));
        saveAll(l);
    }

    public void remove(int index) {
        List<Saved> l = all();
        if (index >= 0 && index < l.size()) l.remove(index);
        saveAll(l);
    }

    // ---------------- Eksport / import ----------------

    /** Wszystkie profile jako JSON (do pliku). */
    public String exportJson() {
        return prefs.getString(KEY, "[]");
    }

    /** Dodaje profile z JSON-a. Zwraca liczbę zaimportowanych. */
    public int importJson(String json) throws Exception {
        JSONArray arr = new JSONArray(json);
        List<Saved> l = all();
        int n = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            byte[] d = Base64.decode(o.getString("d"), Base64.NO_WRAP);
            new NdefMessage(d); // sprawdzenie poprawności
            l.add(new Saved(o.getString("n"), d, o.optLong("t", System.currentTimeMillis())));
            n++;
        }
        saveAll(l);
        return n;
    }

    // ---------------- Historia odczytów ----------------

    public static final class Hist {
        public final long time;
        public final String uid, chip, summary;
        public final byte[] ndef; // może być null

        Hist(long time, String uid, String chip, String summary, byte[] ndef) {
            this.time = time; this.uid = uid; this.chip = chip; this.summary = summary; this.ndef = ndef;
        }
    }

    public List<Hist> history() {
        List<Hist> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("historia", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String d = o.optString("d", "");
                out.add(new Hist(o.optLong("t"), o.optString("u"), o.optString("c"), o.optString("s"),
                        d.isEmpty() ? null : Base64.decode(d, Base64.NO_WRAP)));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void addHistory(String uid, String chip, String summary, NdefMessage msg) {
        JSONArray arr = new JSONArray();
        try {
            JSONObject o = new JSONObject();
            o.put("t", System.currentTimeMillis());
            o.put("u", uid);
            o.put("c", chip);
            o.put("s", summary);
            o.put("d", msg == null ? "" : Base64.encodeToString(msg.toByteArray(), Base64.NO_WRAP));
            arr.put(o);
            JSONArray old = new JSONArray(prefs.getString("historia", "[]"));
            for (int i = 0; i < old.length() && i < 99; i++) arr.put(old.get(i));
        } catch (Exception ignored) {}
        prefs.edit().putString("historia", arr.toString()).apply();
    }

    public void clearHistory() {
        prefs.edit().remove("historia").apply();
    }

    public void rename(int index, String name) {
        List<Saved> l = all();
        if (index < 0 || index >= l.size()) return;
        Saved s = l.get(index);
        l.set(index, new Saved(name, s.ndef, s.time));
        saveAll(l);
    }
}
