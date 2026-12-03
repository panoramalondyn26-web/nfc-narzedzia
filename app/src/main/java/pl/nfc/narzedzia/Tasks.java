package pl.nfc.narzedzia;

import android.app.Activity;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Zadania wykonywane po przyłożeniu tagu (jak „Tasks” w innych aplikacjach).
 * Na tagu: rekord zewnętrzny "pl.nfc.narzedzia:tasks", treść: zadania w liniach, pola rozdzielone znakiem \u001F.
 */
public final class Tasks {

    public static final String TYPE = "tasks";

    /** Wynik wykonania zadania: komunikat + ile ms poczekać przed następnym. */
    public static final class Result {
        final String msg; final long delay;
        Result(String msg, long delay) { this.msg = msg; this.delay = delay; }
    }

    public interface Runner { Result run(Activity a, String[] v) throws Exception; }

    public static final class Type {
        public final String id, category, emoji, name, desc;
        public final Field[] fields;
        public final Runner runner;

        Type(String id, String category, String emoji, String name, String desc, Runner r, Field... f) {
            this.id = id; this.category = category; this.emoji = emoji; this.name = name; this.desc = desc; this.runner = r; this.fields = f;
        }
    }

    /** Jedno zadanie na liście: typ + wartości pól. */
    public static final class Task {
        public final String id;
        public final String[] values;
        public Task(String id, String[] values) { this.id = id; this.values = values; }

        public Type type() { return byId(id); }

        public String label() {
            Type t = type();
            if (t == null) return "❔ Nieznane zadanie (" + id + ")";
            StringBuilder sb = new StringBuilder(t.emoji + " " + t.name);
            List<String> parts = new ArrayList<>();
            for (int i = 0; i < t.fields.length && i < values.length; i++) {
                Field f = t.fields[i];
                String v = values[i];
                if (v == null || v.isEmpty()) continue;
                if (f.kind == Field.CHOICE) {
                    try { v = f.options[Integer.parseInt(v)]; } catch (Exception ignored) {}
                }
                parts.add(v.length() > 30 ? v.substring(0, 30) + "…" : v);
            }
            if (!parts.isEmpty()) sb.append(": ").append(android.text.TextUtils.join(", ", parts));
            return sb.toString();
        }
    }

    public static final List<Type> ALL = new ArrayList<>();

    private static boolean torchOn = false;
    private static TextToSpeech tts;

    static {
        String D = "Dźwięk i multimedia", E = "Ekran", N = "Sieci i połączenia", U = "Urządzenie",
                A = "Aplikacje i internet", T = "Telefon i wiadomości", R = "Różne";

        add("ringer", D, "🔔", "Tryb dzwonka", "Normalny, wibracje lub cichy", (a, v) -> {
            AudioManager am = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
            int[] modes = {AudioManager.RINGER_MODE_NORMAL, AudioManager.RINGER_MODE_VIBRATE, AudioManager.RINGER_MODE_SILENT};
            int m = modes[Integer.parseInt(v[0])];
            try {
                am.setRingerMode(m);
            } catch (SecurityException e) {
                return needDnd(a);
            }
            return ok("Tryb dzwonka: " + new String[]{"normalny", "wibracje", "cichy"}[Integer.parseInt(v[0])]);
        }, Field.choice("Tryb", "Normalny", "Wibracje", "Cichy"));

        add("volume", D, "🔊", "Głośność", "Ustawia głośność w procentach", (a, v) -> {
            AudioManager am = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
            int[] streams = {AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_ALARM};
            int s = streams[Integer.parseInt(v[0])];
            int pct = clamp(parseInt(v[1], 50), 0, 100);
            try {
                am.setStreamVolume(s, Math.round(am.getStreamMaxVolume(s) * pct / 100f), 0);
            } catch (SecurityException e) {
                return needDnd(a);
            }
            return ok("Głośność ustawiona na " + pct + "%");
        }, Field.choice("Co?", "Multimedia", "Dzwonek", "Powiadomienia", "Alarm"), Field.edit("Procent 0–100", Field.INT));

        add("media", D, "⏯️", "Sterowanie muzyką", "Odtwórz/pauza, następny, poprzedni", (a, v) -> {
            AudioManager am = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
            int[] keys = {KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_STOP};
            int k = keys[Integer.parseInt(v[0])];
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, k));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, k));
            return ok("Wysłano polecenie do odtwarzacza");
        }, Field.choice("Polecenie", "Odtwórz / pauza", "Następny utwór", "Poprzedni utwór", "Stop"));

        add("dnd", D, "🌙", "Nie przeszkadzać", "Włącza lub wyłącza tryb Nie przeszkadzać", (a, v) -> {
            NotificationManager nm = (NotificationManager) a.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT < 23) return ok("Wymaga Androida 6 lub nowszego");
            if (!nm.isNotificationPolicyAccessGranted()) return needDnd(a);
            int[] f = {NotificationManager.INTERRUPTION_FILTER_PRIORITY, NotificationManager.INTERRUPTION_FILTER_NONE, NotificationManager.INTERRUPTION_FILTER_ALL};
            nm.setInterruptionFilter(f[Integer.parseInt(v[0])]);
            return ok("Nie przeszkadzać: " + new String[]{"tylko priorytetowe", "całkowita cisza", "wyłączone"}[Integer.parseInt(v[0])]);
        }, Field.choice("Tryb", "Włącz (tylko priorytetowe)", "Włącz (całkowita cisza)", "Wyłącz"));

        add("brightness", E, "☀️", "Jasność ekranu", "Ustawia jasność w procentach", (a, v) -> {
            if (!canWrite(a)) return needWrite(a);
            int pct = clamp(parseInt(v[0], 50), 1, 100);
            Settings.System.putInt(a.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(a.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, Math.round(255 * pct / 100f));
            WindowManager.LayoutParams lp = a.getWindow().getAttributes();
            lp.screenBrightness = pct / 100f;
            a.getWindow().setAttributes(lp);
            return ok("Jasność: " + pct + "%");
        }, Field.edit("Procent 1–100", Field.INT));

        add("autobright", E, "🔆", "Jasność automatyczna", "Włącza lub wyłącza", (a, v) -> {
            if (!canWrite(a)) return needWrite(a);
            boolean on = "0".equals(v[0]);
            Settings.System.putInt(a.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                    on ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            return ok("Jasność automatyczna: " + (on ? "włączona" : "wyłączona"));
        }, Field.choice("Stan", "Włącz", "Wyłącz"));

        add("timeout", E, "⏲️", "Wygaszanie ekranu", "Po jakim czasie gaśnie ekran", (a, v) -> {
            if (!canWrite(a)) return needWrite(a);
            int[] ms = {15000, 30000, 60000, 120000, 300000, 600000};
            Settings.System.putInt(a.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, ms[Integer.parseInt(v[0])]);
            return ok("Wygaszanie ustawione");
        }, Field.choice("Czas", "15 sekund", "30 sekund", "1 minuta", "2 minuty", "5 minut", "10 minut"));

        add("wifi", N, "📶", "Wi-Fi", "Włącz / wyłącz Wi-Fi", (a, v) -> {
            if (Build.VERSION.SDK_INT >= 29) {
                a.startActivity(new Intent(Settings.Panel.ACTION_WIFI));
                return ok("Android 10+ nie pozwala aplikacjom samym przełączać Wi-Fi – otworzyłem panel Wi-Fi");
            }
            WifiManager wm = (WifiManager) a.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            int c = Integer.parseInt(v[0]);
            boolean on = c == 0 || (c == 2 && !wm.isWifiEnabled());
            wm.setWifiEnabled(on);
            return ok("Wi-Fi " + (on ? "włączone" : "wyłączone"));
        }, Field.choice("Stan", "Włącz", "Wyłącz", "Przełącz"));

        add("bluetooth", N, "🔵", "Bluetooth", "Włącz / wyłącz Bluetooth", (a, v) -> {
            if (Build.VERSION.SDK_INT >= 31) {
                a.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                return ok("Nowy Android nie pozwala aplikacjom samym przełączać Bluetooth – otworzyłem ustawienia");
            }
            BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
            if (bt == null) return ok("Brak Bluetooth w telefonie");
            int c = Integer.parseInt(v[0]);
            boolean on = c == 0 || (c == 2 && !bt.isEnabled());
            if (on) bt.enable(); else bt.disable();
            return ok("Bluetooth " + (on ? "włączony" : "wyłączony"));
        }, Field.choice("Stan", "Włącz", "Wyłącz", "Przełącz"));

        add("settings", N, "⚙️", "Otwórz ustawienia", "Wi-Fi, dane, tryb samolotowy, hotspot…", (a, v) -> {
            String[] actions = {Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_BLUETOOTH_SETTINGS,
                    Build.VERSION.SDK_INT >= 29 ? Settings.Panel.ACTION_INTERNET_CONNECTIVITY : Settings.ACTION_DATA_ROAMING_SETTINGS,
                    Settings.ACTION_AIRPLANE_MODE_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_LOCATION_SOURCE_SETTINGS,
                    Settings.ACTION_NFC_SETTINGS, Settings.ACTION_SOUND_SETTINGS, Settings.ACTION_DISPLAY_SETTINGS,
                    Intent.ACTION_POWER_USAGE_SUMMARY};
            a.startActivity(new Intent(actions[Integer.parseInt(v[0])]));
            return ok("Otwarto ustawienia");
        }, Field.choice("Które?", "Wi-Fi", "Bluetooth", "Dane komórkowe", "Tryb samolotowy", "Hotspot / udostępnianie",
                "Lokalizacja (GPS)", "NFC", "Dźwięk", "Wyświetlacz", "Bateria"));

        add("torch", U, "🔦", "Latarka", "Włącz, wyłącz lub przełącz latarkę", (a, v) -> {
            CameraManager cm = (CameraManager) a.getSystemService(Context.CAMERA_SERVICE);
            String id = null;
            for (String c : cm.getCameraIdList()) {
                Boolean f = cm.getCameraCharacteristics(c).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (f != null && f) { id = c; break; }
            }
            if (id == null) return ok("Telefon nie ma latarki");
            int c = Integer.parseInt(v[0]);
            boolean on = c == 0 || (c == 2 && !torchOn);
            cm.setTorchMode(id, on);
            torchOn = on;
            return ok("Latarka " + (on ? "włączona" : "wyłączona"));
        }, Field.choice("Stan", "Włącz", "Wyłącz", "Przełącz"));

        add("vibrate", U, "📳", "Wibracja", "Wibruje przez podany czas", (a, v) -> {
            Vibrator vb = (Vibrator) a.getSystemService(Context.VIBRATOR_SERVICE);
            long ms = clamp(parseInt(v[0], 500), 50, 5000);
            if (Build.VERSION.SDK_INT >= 26) vb.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            else vb.vibrate(ms);
            return ok("Wibracja " + ms + " ms");
        }, Field.edit("Czas w ms, np. 500", Field.INT));

        add("alarm", U, "⏰", "Ustaw budzik", "Dodaje budzik na podaną godzinę", (a, v) -> {
            Intent i = new Intent(AlarmClock.ACTION_SET_ALARM);
            i.putExtra(AlarmClock.EXTRA_HOUR, clamp(parseInt(v[0], 7), 0, 23));
            i.putExtra(AlarmClock.EXTRA_MINUTES, clamp(parseInt(v[1], 0), 0, 59));
            if (!v[2].isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, v[2]);
            i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            a.startActivity(i);
            return ok("Budzik ustawiony na " + v[0] + ":" + (v[1].length() == 1 ? "0" + v[1] : v[1]));
        }, Field.edit("Godzina 0–23", Field.INT), Field.edit("Minuty 0–59", Field.INT), Field.opt("Opis (opcjonalnie)", Field.TEXT));

        add("timer", U, "⏳", "Minutnik", "Odlicza podany czas", (a, v) -> {
            Intent i = new Intent(AlarmClock.ACTION_SET_TIMER);
            i.putExtra(AlarmClock.EXTRA_LENGTH, clamp(parseInt(v[0], 60), 1, 86400));
            if (!v[1].isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, v[1]);
            i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            a.startActivity(i);
            return ok("Minutnik: " + v[0] + " s");
        }, Field.edit("Czas w sekundach", Field.INT), Field.opt("Opis (opcjonalnie)", Field.TEXT));

        add("app", A, "📱", "Otwórz aplikację", "Uruchamia wybraną aplikację", (a, v) -> {
            Intent i = a.getPackageManager().getLaunchIntentForPackage(v[0].trim());
            if (i == null) return ok("Nie znaleziono aplikacji " + v[0]);
            a.startActivity(i);
            return ok("Uruchomiono " + v[0]);
        }, Field.app("Nazwa pakietu albo wybierz z listy"));

        add("url", A, "🔗", "Otwórz stronę", "Otwiera link w przeglądarce", (a, v) -> {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Records.web(v[0]))));
            return ok("Otwarto stronę");
        }, Field.edit("Adres strony", Field.URI));

        add("navigate", A, "🧭", "Nawiguj do", "Uruchamia nawigację do adresu", (a, v) -> {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(v[0]))));
            return ok("Uruchomiono nawigację");
        }, Field.edit("Adres celu", Field.TEXT));

        add("call", T, "📞", "Zadzwoń", "Otwiera wybieranie numeru", (a, v) -> {
            a.startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + v[0].replace(" ", ""))));
            return ok("Otwarto wybieranie numeru");
        }, Field.edit("Numer telefonu", Field.PHONE));

        add("sms", T, "💬", "Napisz SMS", "Przygotowuje SMS do wysłania", (a, v) -> {
            Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + v[0].replace(" ", "")));
            if (!v[1].isEmpty()) i.putExtra("sms_body", v[1]);
            a.startActivity(i);
            return ok("Przygotowano SMS");
        }, Field.edit("Numer telefonu", Field.PHONE), Field.opt("Treść", Field.TEXT));

        add("mail", T, "✉️", "Napisz e-mail", "Przygotowuje wiadomość e-mail", (a, v) -> {
            a.startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse(Records.mailto(v[0], v[1], v[2]))));
            return ok("Przygotowano e-mail");
        }, Field.edit("Adres e-mail", Field.MAIL), Field.opt("Temat", Field.TEXT), Field.opt("Treść", Field.TEXT));

        add("toast", R, "💡", "Pokaż komunikat", "Wyświetla krótki napis na ekranie", (a, v) -> {
            Toast.makeText(a, v[0], Toast.LENGTH_LONG).show();
            return ok("Pokazano komunikat");
        }, Field.edit("Treść komunikatu", Field.TEXT));

        add("speak", R, "🗣️", "Powiedz tekst", "Telefon czyta tekst na głos", (a, v) -> {
            final String text = v[0];
            if (tts != null) { try { tts.shutdown(); } catch (Exception ignored) {} }
            tts = new TextToSpeech(a.getApplicationContext(), status -> {
                if (status == TextToSpeech.SUCCESS) {
                    tts.setLanguage(new Locale("pl", "PL"));
                    tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nfc");
                }
            });
            return new Result("Czytam tekst na głos", 300);
        }, Field.edit("Tekst do przeczytania", Field.TEXT));

        add("wait", R, "⌛", "Poczekaj", "Przerwa przed kolejnym zadaniem", (a, v) -> {
            long s = clamp(parseInt(v[0], 2), 1, 60);
            return new Result("Czekam " + s + " s", s * 1000);
        }, Field.edit("Sekundy (1–60)", Field.INT));

        add("clipboard", R, "📋", "Kopiuj do schowka", "Wkleja tekst do schowka", (a, v) -> {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("NFC", v[0]));
            return ok("Skopiowano do schowka");
        }, Field.edit("Tekst", Field.TEXT));

        add("share", R, "📤", "Udostępnij tekst", "Otwiera menu udostępniania", (a, v) -> {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, v[0]);
            a.startActivity(Intent.createChooser(i, "Udostępnij"));
            return ok("Otwarto udostępnianie");
        }, Field.edit("Tekst", Field.TEXT));
    }

    private static void add(String id, String cat, String emoji, String name, String desc, Runner r, Field... f) {
        ALL.add(new Type(id, cat, emoji, name, desc, r, f));
    }

    public static Type byId(String id) {
        for (Type t : ALL) if (t.id.equals(id)) return t;
        return null;
    }

    private static Result ok(String m) { return new Result("✅ " + m, 150); }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
    private static long clamp(long v, long lo, long hi) { return Math.max(lo, Math.min(hi, v)); }

    private static boolean canWrite(Context c) {
        return Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(c);
    }

    private static Result needWrite(Activity a) {
        Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + a.getPackageName()));
        a.startActivity(i);
        return new Result("⚠️ Potrzebna zgoda „Modyfikowanie ustawień systemu” – włącz ją i przyłóż tag ponownie", 0);
    }

    private static Result needDnd(Activity a) {
        a.startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
        return new Result("⚠️ Potrzebny dostęp do „Nie przeszkadzać” – włącz go dla NFC Narzędzia i przyłóż tag ponownie", 0);
    }

    // ---------------- Zapis / odczyt z tagu ----------------

    public static byte[] encode(List<Task> tasks) {
        StringBuilder sb = new StringBuilder();
        for (Task t : tasks) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(t.id);
            for (String v : t.values) sb.append('\u001F').append(v.replace('\n', ' ').replace('\u001F', ' '));
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static List<Task> decode(byte[] p) {
        List<Task> out = new ArrayList<>();
        String s = new String(p, StandardCharsets.UTF_8);
        for (String line : s.split("\n")) {
            if (line.isEmpty()) continue;
            String[] parts = line.split("\u001F", -1);
            String[] vals = new String[parts.length - 1];
            System.arraycopy(parts, 1, vals, 0, vals.length);
            Type t = byId(parts[0]);
            if (t != null && vals.length < t.fields.length) {
                String[] full = new String[t.fields.length];
                for (int i = 0; i < full.length; i++) full[i] = i < vals.length ? vals[i] : "";
                vals = full;
            }
            out.add(new Task(parts[0], vals));
        }
        return out;
    }

    public static NdefRecord record(List<Task> tasks) {
        return NdefRecord.createExternal(Card.DOMAIN, TYPE, encode(tasks));
    }

    /** Tag z zadaniami: rekord zadań + rekord aplikacji (Android otworzy NFC Narzędzia). */
    public static NdefMessage message(List<Task> tasks) {
        return new NdefMessage(record(tasks), NdefRecord.createApplicationRecord("pl.nfc.narzedzia"));
    }

    public static boolean isTasksRecord(NdefRecord r) {
        return r.getTnf() == NdefRecord.TNF_EXTERNAL_TYPE
                && new String(r.getType(), StandardCharsets.US_ASCII).equalsIgnoreCase(Card.DOMAIN + ":" + TYPE);
    }

    public static List<Task> find(NdefMessage m) {
        if (m == null) return null;
        for (NdefRecord r : m.getRecords()) if (isTasksRecord(r)) return decode(r.getPayload());
        return null;
    }

    // ---------------- Wykonanie ----------------

    public interface Done { void done(String log); }

    /** Wykonuje zadania po kolei (na wątku UI), z przerwami tam, gdzie trzeba. */
    public static void runAll(Activity a, List<Task> tasks, Done done) {
        Handler h = new Handler(Looper.getMainLooper());
        StringBuilder log = new StringBuilder();
        step(a, h, tasks, 0, log, done);
    }

    private static void step(Activity a, Handler h, List<Task> tasks, int i, StringBuilder log, Done done) {
        if (i >= tasks.size()) { done.done(log.toString().trim()); return; }
        Task t = tasks.get(i);
        Type type = t.type();
        long delay = 0;
        if (type == null) {
            log.append("❔ Nieznane zadanie: ").append(t.id).append('\n');
        } else {
            try {
                Result r = type.runner.run(a, t.values);
                log.append(type.emoji).append(' ').append(r.msg).append('\n');
                delay = r.delay;
            } catch (Exception e) {
                log.append("❌ ").append(type.name).append(": ").append(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()).append('\n');
            }
        }
        h.postDelayed(() -> step(a, h, tasks, i + 1, log, done), delay);
    }
}
