package pl.nfc.narzedzia;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.MifareClassic;
import android.nfc.tech.MifareUltralight;
import android.nfc.tech.Ndef;
import android.nfc.tech.NdefFormatable;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements NfcAdapter.ReaderCallback {

    private enum Action { NONE, WRITE, ERASE, FORMAT, COPY_READ, COPY_WRITE, DUMP, LOCK }

    private static final int BLUE = 0xFF1565C0;
    private static final int LIGHT = 0xFFE3F2FD;
    private static final int RED = 0xFFC62828;
    private static final int GREEN = 0xFF2E7D32;

    private NfcAdapter nfc;
    private volatile Action action = Action.NONE;

    // Wspólne elementy
    private LinearLayout content;
    private final Button[] tabs = new Button[4];
    private View[] pages = new View[4];
    private LinearLayout waitBanner;
    private TextView waitText;
    private TextView nfcOffWarning;

    // Czytaj
    private TextView readInfo;
    private TextView readData;
    private String lastReadText = "";

    // Zapisz
    private Spinner typeSpinner;
    private EditText field1, field2;
    private TextView recordsList;
    private final List<NdefRecord> records = new ArrayList<>();
    private final List<String> recordLabels = new ArrayList<>();

    // Więcej
    private TextView moreResult;
    private NdefMessage copyBuffer;
    private TextView eraseResult;

    private static final String[] TYPES = {"Tekst", "Link (URL)", "Telefon", "E-mail", "SMS", "Sieć Wi-Fi", "Lokalizacja (geo)", "Uruchom aplikację"};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        nfc = NfcAdapter.getDefaultAdapter(this);
        buildUi();
        showTab(0);
        if (nfc == null) {
            readInfo.setText("❌ Ten telefon nie ma NFC.");
        }
        handleIntent(getIntent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (nfc != null) {
            nfcOffWarning.setVisibility(nfc.isEnabled() ? View.GONE : View.VISIBLE);
            Bundle opts = new Bundle();
            opts.putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250);
            nfc.enableReaderMode(this, this,
                    NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B
                            | NfcAdapter.FLAG_READER_NFC_F | NfcAdapter.FLAG_READER_NFC_V
                            | NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS, opts);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (nfc != null) nfc.disableReaderMode(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        Tag tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
        if (tag != null) onTagDiscovered(tag);
    }

    // =====================================================================
    //  Obsługa tagu (wątek w tle)
    // =====================================================================

    @Override
    public void onTagDiscovered(Tag tag) {
        Action a = action;
        try {
            switch (a) {
                case WRITE: doWrite(tag); break;
                case ERASE: doErase(tag); break;
                case FORMAT: doFormat(tag); break;
                case COPY_READ: doCopyRead(tag); break;
                case COPY_WRITE: doCopyWrite(tag); break;
                case DUMP: doDump(tag); break;
                case LOCK: doLock(tag); break;
                default: doRead(tag);
            }
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            fail("Błąd komunikacji z tagiem: " + msg + "\nTrzymaj tag nieruchomo przy telefonie i spróbuj ponownie.");
        }
    }

    private void doRead(Tag tag) throws Exception {
        String info = NfcUtil.describeTag(tag);
        String data;
        Ndef ndef = Ndef.get(tag);
        if (ndef != null) {
            ndef.connect();
            try {
                NdefMessage m = ndef.getNdefMessage();
                data = NfcUtil.describeMessage(m);
            } finally {
                close(ndef);
            }
        } else {
            data = "Brak danych NDEF do odczytania.\nSurowy zrzut pamięci znajdziesz w zakładce „Więcej”.";
        }
        final String fData = data;
        lastReadText = info + "\n" + data;
        runOnUiThread(() -> {
            showTab(0);
            readInfo.setText(info);
            readData.setText(fData);
            vibrate(true);
        });
    }

    private void writeMessage(Tag tag, NdefMessage msg) throws Exception {
        int size = msg.toByteArray().length;
        Ndef ndef = Ndef.get(tag);
        if (ndef != null) {
            ndef.connect();
            try {
                if (!ndef.isWritable()) throw new UserError("Tag jest zablokowany – nie można na nim zapisać.");
                if (size > ndef.getMaxSize())
                    throw new UserError("Za dużo danych: " + size + " B, a tag mieści " + ndef.getMaxSize() + " B.");
                ndef.writeNdefMessage(msg);
            } finally {
                close(ndef);
            }
            return;
        }
        NdefFormatable f = NdefFormatable.get(tag);
        if (f != null) {
            f.connect();
            try {
                f.format(msg);
            } finally {
                close(f);
            }
            return;
        }
        throw new UserError("Ten tag nie obsługuje zapisu NDEF.");
    }

    private void doWrite(Tag tag) {
        if (records.isEmpty()) { fail("Brak danych do zapisania."); return; }
        try {
            NdefMessage msg = new NdefMessage(records.toArray(new NdefRecord[0]));
            writeMessage(tag, msg);
            ok(1, "✅ Zapisano " + records.size() + " rekord(y), " + msg.toByteArray().length + " B.");
        } catch (UserError e) {
            fail(e.getMessage());
        } catch (Exception e) {
            fail("Nie udało się zapisać: " + e.getMessage() + "\nTrzymaj tag dłużej przy telefonie.");
        }
    }

    private void doErase(Tag tag) {
        try {
            Ndef ndef = Ndef.get(tag);
            if (ndef == null && NdefFormatable.get(tag) != null) {
                ok(2, "✅ Tag jest już pusty (niesformatowany).");
                return;
            }
            writeMessage(tag, NfcUtil.emptyMessage());
            ok(2, "✅ Tag wyczyszczony.");
        } catch (UserError e) {
            fail(e.getMessage());
        } catch (Exception e) {
            fail("Nie udało się wyczyścić: " + e.getMessage());
        }
    }

    private void doFormat(Tag tag) {
        NdefFormatable f = NdefFormatable.get(tag);
        if (f == null) {
            if (Ndef.get(tag) != null) ok(3, "ℹ️ Tag jest już sformatowany (NDEF). Możesz od razu na nim zapisywać.");
            else fail("Tego tagu nie da się sformatować do NDEF.");
            return;
        }
        try {
            f.connect();
            try { f.format(NfcUtil.emptyMessage()); } finally { close(f); }
            ok(3, "✅ Tag sformatowany. Możesz na nim zapisywać.");
        } catch (Exception e) {
            fail("Formatowanie nie powiodło się: " + e.getMessage());
        }
    }

    private void doCopyRead(Tag tag) throws Exception {
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) { fail("Tag źródłowy nie zawiera danych NDEF – nie ma czego kopiować."); return; }
        ndef.connect();
        NdefMessage m;
        try { m = ndef.getNdefMessage(); } finally { close(ndef); }
        if (m == null) { fail("Tag źródłowy jest pusty."); return; }
        copyBuffer = m;
        action = Action.COPY_WRITE;
        runOnUiThread(() -> {
            vibrate(true);
            moreResult.setTextColor(GREEN);
            moreResult.setText("📋 Skopiowano " + m.getRecords().length + " rekord(y), " + m.toByteArray().length + " B.");
            showWait("Krok 2/2: zabierz tag źródłowy i zbliż tag DOCELOWY…");
        });
    }

    private void doCopyWrite(Tag tag) {
        try {
            writeMessage(tag, copyBuffer);
            ok(3, "✅ Skopiowano dane na nowy tag.\nMożesz zbliżyć kolejny tag, żeby zrobić następną kopię, albo naciśnij Anuluj.", Action.COPY_WRITE);
        } catch (UserError e) {
            fail(e.getMessage());
        } catch (Exception e) {
            fail("Nie udało się zapisać kopii: " + e.getMessage());
        }
    }

    private void doDump(Tag tag) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("UID: ").append(NfcUtil.hex(tag.getId())).append("\n\n");
        MifareUltralight mu = MifareUltralight.get(tag);
        MifareClassic mc = null;
        try { mc = MifareClassic.get(tag); } catch (Exception ignored) {}
        if (mu != null) {
            mu.connect();
            try {
                sb.append("Strona | Dane (4 B)       | ASCII\n");
                int page = 0;
                outer:
                while (page < 256) {
                    byte[] d;
                    try { d = mu.readPages(page); } catch (Exception e) { break; }
                    for (int k = 0; k < 4; k++) {
                        byte[] p = new byte[4];
                        System.arraycopy(d, k * 4, p, 0, 4);
                        sb.append(String.format(Locale.ROOT, "%3d    | ", page + k))
                          .append(NfcUtil.hexCompact(p, 4)).append(" | ").append(ascii(p)).append('\n');
                    }
                    page += 4;
                    if (d.length < 16) break outer;
                }
                sb.append("\nOdczytano ").append(page).append(" stron (").append(page * 4).append(" B).");
            } finally { close(mu); }
        } else if (mc != null) {
            mc.connect();
            try {
                byte[][] keys = {MifareClassic.KEY_DEFAULT, MifareClassic.KEY_NFC_FORUM,
                        MifareClassic.KEY_MIFARE_APPLICATION_DIRECTORY};
                int okSectors = 0;
                for (int s = 0; s < mc.getSectorCount(); s++) {
                    boolean auth = false;
                    for (byte[] k : keys) {
                        if (mc.authenticateSectorWithKeyA(s, k) || mc.authenticateSectorWithKeyB(s, k)) { auth = true; break; }
                    }
                    sb.append("Sektor ").append(s).append(auth ? "" : "  🔒 (nieznany klucz)").append('\n');
                    if (!auth) continue;
                    okSectors++;
                    int first = mc.sectorToBlock(s);
                    for (int b = 0; b < mc.getBlockCountInSector(s); b++) {
                        byte[] d = mc.readBlock(first + b);
                        sb.append(String.format(Locale.ROOT, "  %3d: ", first + b)).append(NfcUtil.hexCompact(d, 16)).append('\n');
                    }
                }
                sb.append("\nOdczytano ").append(okSectors).append("/").append(mc.getSectorCount())
                  .append(" sektorów (domyślnymi kluczami).");
            } finally { close(mc); }
        } else {
            sb.append("Zrzut pamięci działa dla tagów NTAG / MIFARE Ultralight / MIFARE Classic.\n")
              .append("Ten tag to: ").append(NfcUtil.describeTag(tag));
        }
        String res = sb.toString();
        lastReadText = res;
        runOnUiThread(() -> {
            hideWait();
            action = Action.NONE;
            vibrate(true);
            moreResult.setTextColor(Color.BLACK);
            moreResult.setText(res);
        });
    }

    private void doLock(Tag tag) {
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) { fail("Ten tag nie obsługuje blokady NDEF."); return; }
        try {
            ndef.connect();
            try {
                if (!ndef.isWritable()) throw new UserError("Ten tag jest już zablokowany.");
                if (!ndef.canMakeReadOnly()) throw new UserError("Tego tagu nie da się zablokować.");
                if (!ndef.makeReadOnly()) throw new UserError("Blokada nie powiodła się.");
            } finally { close(ndef); }
            ok(3, "🔒 Tag zablokowany na stałe. Od teraz można go tylko czytać.");
        } catch (UserError e) {
            fail(e.getMessage());
        } catch (Exception e) {
            fail("Blokada nie powiodła się: " + e.getMessage());
        }
    }

    private static String ascii(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(x >= 32 && x < 127 ? (char) x : '.');
        return sb.toString();
    }

    private static void close(android.nfc.tech.TagTechnology t) {
        try { t.close(); } catch (Exception ignored) {}
    }

    private static class UserError extends Exception {
        UserError(String m) { super(m); }
    }

    private void ok(int tab, String message) { ok(tab, message, Action.NONE); }

    private void ok(int tab, String message, Action next) {
        action = next;
        runOnUiThread(() -> {
            vibrate(true);
            if (next == Action.NONE) hideWait();
            TextView target = currentResultFor(tab);
            if (target != null) {
                target.setTextColor(GREEN);
                target.setText(message);
            }
            Toast.makeText(this, message.split("\n")[0], Toast.LENGTH_SHORT).show();
        });
    }

    private TextView currentResultFor(int tab) {
        if (tab == 3) return moreResult;
        if (tab == 2) return eraseResult;
        return writeResult;
    }

    private void fail(String message) {
        runOnUiThread(() -> {
            vibrate(false);
            TextView t = action == Action.WRITE ? writeResult
                    : action == Action.ERASE ? eraseResult
                    : action == Action.NONE ? readData : moreResult;
            if (action == Action.NONE) showTab(0);
            t.setTextColor(RED);
            t.setText("❌ " + message);
            Toast.makeText(this, message.split("\n")[0], Toast.LENGTH_LONG).show();
        });
    }

    private void vibrate(boolean success) {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(success ? VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE)
                        : VibrationEffect.createWaveform(new long[]{0, 120, 80, 120}, -1));
            } else {
                v.vibrate(success ? 80 : 300);
            }
        } catch (Exception ignored) {}
    }

    // =====================================================================
    //  Interfejs
    // =====================================================================

    private TextView writeResult;

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("📶 NFC Narzędzia");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setBackgroundColor(BLUE);
        title.setPadding(dp(16), dp(18), dp(16), dp(14));
        root.addView(title);

        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setBackgroundColor(BLUE);
        String[] names = {"Czytaj", "Zapisz", "Kasuj", "Więcej"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
            b.setText(names[i]);
            b.setAllCaps(false);
            b.setTextSize(15);
            b.setOnClickListener(v -> showTab(idx));
            tabBar.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            tabs[i] = b;
        }
        root.addView(tabBar);

        nfcOffWarning = new TextView(this);
        nfcOffWarning.setText("⚠️ NFC jest wyłączone – stuknij tutaj, żeby je włączyć.");
        nfcOffWarning.setBackgroundColor(0xFFFFF3E0);
        nfcOffWarning.setTextColor(0xFFE65100);
        nfcOffWarning.setPadding(dp(16), dp(12), dp(16), dp(12));
        nfcOffWarning.setVisibility(View.GONE);
        nfcOffWarning.setOnClickListener(v -> {
            try { startActivity(new Intent(Settings.ACTION_NFC_SETTINGS)); }
            catch (Exception e) { startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)); }
        });
        root.addView(nfcOffWarning);

        waitBanner = new LinearLayout(this);
        waitBanner.setOrientation(LinearLayout.HORIZONTAL);
        waitBanner.setGravity(Gravity.CENTER_VERTICAL);
        waitBanner.setBackgroundColor(0xFFFFF8E1);
        waitBanner.setPadding(dp(16), dp(8), dp(8), dp(8));
        waitText = new TextView(this);
        waitText.setTextSize(15);
        waitText.setTextColor(0xFF5D4037);
        waitBanner.addView(waitText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button cancel = new Button(this);
        cancel.setText("Anuluj");
        cancel.setAllCaps(false);
        cancel.setOnClickListener(v -> { action = Action.NONE; hideWait(); });
        waitBanner.addView(cancel);
        waitBanner.setVisibility(View.GONE);
        root.addView(waitBanner);

        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(12), dp(16), dp(24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        pages[0] = buildReadPage();
        pages[1] = buildWritePage();
        pages[2] = buildErasePage();
        pages[3] = buildMorePage();
        for (View p : pages) content.addView(p);

        setContentView(root);
    }

    private void showTab(int idx) {
        for (int i = 0; i < 4; i++) {
            pages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            tabs[i].setTextColor(i == idx ? Color.WHITE : 0xAAFFFFFF);
            tabs[i].setTypeface(i == idx ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private void showWait(String text) {
        waitText.setText("📲 " + text);
        waitBanner.setVisibility(View.VISIBLE);
    }

    private void hideWait() {
        waitBanner.setVisibility(View.GONE);
    }

    private void arm(Action a, String text) {
        if (nfc != null && !nfc.isEnabled()) {
            Toast.makeText(this, "Najpierw włącz NFC.", Toast.LENGTH_LONG).show();
            return;
        }
        action = a;
        showWait(text);
    }

    private TextView card(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(15);
        t.setTextColor(Color.BLACK);
        t.setTextIsSelectable(true);
        t.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(LIGHT);
        bg.setCornerRadius(dp(10));
        t.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        parent.addView(t, lp);
        return t;
    }

    private TextView label(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14);
        t.setTextColor(0xFF555555);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        parent.addView(t, lp);
        return t;
    }

    private Button bigButton(LinearLayout parent, String text, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(10));
        b.setBackground(bg);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        lp.topMargin = dp(12);
        parent.addView(b, lp);
        return b;
    }

    private TextView result(LinearLayout parent) {
        TextView t = new TextView(this);
        t.setTextSize(15);
        t.setTextIsSelectable(true);
        t.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        parent.addView(t, lp);
        return t;
    }

    // ---------- Czytaj ----------

    private View buildReadPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        label(p, "Zbliż tag NFC do tyłu telefonu – informacje pojawią się automatycznie.");
        readInfo = card(p, "Czekam na tag…");
        readData = card(p, "");
        readData.setTextColor(Color.BLACK);
        Button copy = new Button(this);
        copy.setText("📋 Kopiuj wynik do schowka");
        copy.setAllCaps(false);
        copy.setOnClickListener(v -> copyToClipboard(lastReadText));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        p.addView(copy, lp);
        return p;
    }

    private void copyToClipboard(String s) {
        if (s == null || s.isEmpty()) { Toast.makeText(this, "Najpierw odczytaj tag.", Toast.LENGTH_SHORT).show(); return; }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("NFC", s));
        Toast.makeText(this, "Skopiowano do schowka", Toast.LENGTH_SHORT).show();
    }

    // ---------- Zapisz ----------

    private View buildWritePage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);

        label(p, "Co chcesz zapisać?");
        typeSpinner = new Spinner(this);
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, TYPES);
        typeSpinner.setAdapter(ad);
        p.addView(typeSpinner);

        field1 = new EditText(this);
        field2 = new EditText(this);
        p.addView(field1);
        p.addView(field2);
        typeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) { updateFields(pos); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        updateFields(0);

        Button add = new Button(this);
        add.setText("➕ Dodaj do listy (kilka rekordów na jednym tagu)");
        add.setAllCaps(false);
        add.setOnClickListener(v -> {
            if (addCurrentRecord()) { field1.setText(""); field2.setText(""); }
        });
        p.addView(add);

        recordsList = card(p, "");
        recordsList.setVisibility(View.GONE);

        Button clear = new Button(this);
        clear.setText("🗑 Wyczyść listę");
        clear.setAllCaps(false);
        clear.setOnClickListener(v -> { records.clear(); recordLabels.clear(); refreshRecords(); });
        p.addView(clear);

        bigButton(p, "✏️ Zapisz na tag", BLUE, v -> {
            if (records.isEmpty() && !addCurrentRecord()) return;
            int size = new NdefMessage(records.toArray(new NdefRecord[0])).toByteArray().length;
            writeResult.setText("");
            arm(Action.WRITE, "Zbliż tag, żeby zapisać (" + size + " B)…");
        });
        writeResult = result(p);
        return p;
    }

    private void updateFields(int pos) {
        field2.setVisibility(View.GONE);
        field1.setText("");
        field2.setText("");
        field1.setSingleLine(true);
        switch (pos) {
            case 0:
                field1.setHint("Wpisz tekst");
                field1.setSingleLine(false);
                field1.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                break;
            case 1:
                field1.setHint("np. https://www.google.pl");
                field1.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
                break;
            case 2:
                field1.setHint("Numer telefonu, np. +48123456789");
                field1.setInputType(InputType.TYPE_CLASS_PHONE);
                break;
            case 3:
                field1.setHint("Adres e-mail");
                field1.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
                field2.setVisibility(View.VISIBLE);
                field2.setHint("Temat (opcjonalnie)");
                field2.setInputType(InputType.TYPE_CLASS_TEXT);
                break;
            case 4:
                field1.setHint("Numer telefonu");
                field1.setInputType(InputType.TYPE_CLASS_PHONE);
                field2.setVisibility(View.VISIBLE);
                field2.setHint("Treść SMS (opcjonalnie)");
                field2.setInputType(InputType.TYPE_CLASS_TEXT);
                break;
            case 5:
                field1.setHint("Nazwa sieci Wi-Fi (SSID)");
                field1.setInputType(InputType.TYPE_CLASS_TEXT);
                field2.setVisibility(View.VISIBLE);
                field2.setHint("Hasło (puste = sieć otwarta)");
                field2.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
                break;
            case 6:
                field1.setHint("Szerokość, np. 52.2297");
                field1.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
                field2.setVisibility(View.VISIBLE);
                field2.setHint("Długość, np. 21.0122");
                field2.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
                break;
            case 7:
                field1.setHint("Nazwa pakietu, np. com.spotify.music");
                field1.setInputType(InputType.TYPE_CLASS_TEXT);
                break;
        }
    }

    private boolean addCurrentRecord() {
        String a = field1.getText().toString().trim();
        String b = field2.getText().toString().trim();
        int pos = typeSpinner.getSelectedItemPosition();
        if (a.isEmpty()) {
            Toast.makeText(this, "Uzupełnij pole.", Toast.LENGTH_SHORT).show();
            return false;
        }
        NdefRecord r;
        String lbl;
        try {
            switch (pos) {
                case 0: r = NfcUtil.textRecord(field1.getText().toString()); lbl = "📝 " + a; break;
                case 1:
                    if (!a.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) a = "https://" + a;
                    r = NfcUtil.uriRecord(a); lbl = "🔗 " + a; break;
                case 2: r = NfcUtil.uriRecord("tel:" + a.replace(" ", "")); lbl = "📞 " + a; break;
                case 3: {
                    String u = "mailto:" + a + (b.isEmpty() ? "" : "?subject=" + android.net.Uri.encode(b));
                    r = NfcUtil.uriRecord(u); lbl = "✉️ " + a; break;
                }
                case 4: {
                    String u = "sms:" + a.replace(" ", "") + (b.isEmpty() ? "" : "?body=" + android.net.Uri.encode(b));
                    r = NfcUtil.uriRecord(u); lbl = "💬 " + a; break;
                }
                case 5: r = NfcUtil.wifiRecord(a, b); lbl = "📶 Wi-Fi: " + a; break;
                case 6:
                    if (b.isEmpty()) { Toast.makeText(this, "Podaj długość geograficzną.", Toast.LENGTH_SHORT).show(); return false; }
                    r = NfcUtil.uriRecord("geo:" + a.replace(',', '.') + "," + b.replace(',', '.'));
                    lbl = "📍 " + a + ", " + b; break;
                default: r = NdefRecord.createApplicationRecord(a); lbl = "📱 " + a;
            }
        } catch (Exception e) {
            Toast.makeText(this, "Błędne dane: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
        records.add(r);
        recordLabels.add(lbl);
        refreshRecords();
        return true;
    }

    private void refreshRecords() {
        if (records.isEmpty()) {
            recordsList.setVisibility(View.GONE);
            return;
        }
        StringBuilder sb = new StringBuilder("Do zapisania:\n");
        for (int i = 0; i < recordLabels.size(); i++) sb.append(i + 1).append(". ").append(recordLabels.get(i)).append('\n');
        sb.append("Razem: ").append(new NdefMessage(records.toArray(new NdefRecord[0])).toByteArray().length).append(" B");
        recordsList.setText(sb.toString());
        recordsList.setVisibility(View.VISIBLE);
    }

    // ---------- Kasuj ----------

    private View buildErasePage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        label(p, "Kasowanie usuwa wszystkie dane (tekst, linki itp.) z tagu. Tag można potem zapisać na nowo.");
        bigButton(p, "🧹 Wyczyść tag", RED, v -> new AlertDialog.Builder(this)
                .setTitle("Wyczyścić tag?")
                .setMessage("Wszystkie dane na następnym zbliżonym tagu zostaną usunięte.")
                .setPositiveButton("Tak, wyczyść", (d, w) -> { eraseResult.setText(""); arm(Action.ERASE, "Zbliż tag, który chcesz wyczyścić…"); })
                .setNegativeButton("Anuluj", null)
                .show());
        eraseResult = result(p);
        return p;
    }

    // ---------- Więcej ----------

    private View buildMorePage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);

        label(p, "Skopiuj zawartość jednego tagu na drugi.");
        bigButton(p, "📋 Kopiuj tag", BLUE, v -> {
            moreResult.setText("");
            arm(Action.COPY_READ, "Krok 1/2: zbliż tag ŹRÓDŁOWY (ten, który kopiujesz)…");
        });

        label(p, "Pokaż surową zawartość pamięci (hex) – NTAG, Ultralight, MIFARE Classic.");
        bigButton(p, "🔍 Zrzut pamięci", 0xFF455A64, v -> {
            moreResult.setText("");
            arm(Action.DUMP, "Zbliż tag i trzymaj go nieruchomo…");
        });

        label(p, "Przygotuj nowy, pusty tag do zapisu (formatowanie NDEF).");
        bigButton(p, "🧾 Formatuj tag", 0xFF6A1B9A, v -> {
            moreResult.setText("");
            arm(Action.FORMAT, "Zbliż tag do sformatowania…");
        });

        label(p, "Zablokuj tag na zawsze – tylko do odczytu. Tego NIE DA SIĘ cofnąć!");
        bigButton(p, "🔒 Zablokuj na stałe", RED, v -> new AlertDialog.Builder(this)
                .setTitle("⚠️ Blokada na zawsze")
                .setMessage("Po zablokowaniu tagu nigdy już nie zmienisz ani nie skasujesz jego zawartości. Na pewno?")
                .setPositiveButton("Rozumiem, dalej", (d, w) -> new AlertDialog.Builder(this)
                        .setTitle("Ostatnie potwierdzenie")
                        .setMessage("Następny zbliżony tag zostanie zablokowany NIEODWRACALNIE.")
                        .setPositiveButton("ZABLOKUJ", (d2, w2) -> { moreResult.setText(""); arm(Action.LOCK, "Zbliż tag do ZABLOKOWANIA…"); })
                        .setNegativeButton("Anuluj", null)
                        .show())
                .setNegativeButton("Anuluj", null)
                .show());

        moreResult = result(p);
        moreResult.setTextSize(13);

        Button copy = new Button(this);
        copy.setText("📋 Kopiuj wynik do schowka");
        copy.setAllCaps(false);
        copy.setOnClickListener(v -> copyToClipboard(moreResult.getText().toString()));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        p.addView(copy, lp);
        return p;
    }
}
