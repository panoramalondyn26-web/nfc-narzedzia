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

    public void rename(int index, String name) {
        List<Saved> l = all();
        if (index < 0 || index >= l.size()) return;
        Saved s = l.get(index);
        l.set(index, new Saved(name, s.ndef, s.time));
        saveAll(l);
    }
}
