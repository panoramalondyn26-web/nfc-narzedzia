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
import android.net.Uri;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.nfc.tech.MifareClassic;
import android.nfc.tech.Ndef;
import android.nfc.tech.NdefFormatable;
import android.nfc.tech.NfcA;
import android.nfc.tech.NfcB;
import android.nfc.tech.NfcF;
import android.nfc.tech.NfcV;
import android.nfc.tech.TagTechnology;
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
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements NfcAdapter.ReaderCallback {

    private enum Action {
        NONE, WRITE, ERASE, FORMAT, COPY_READ, COPY_WRITE, DUMP, LOCK,
        EDIT_PAGE, FORMAT_MEM, SET_PWD, REMOVE_PWD, ADVANCED, WRITE_DUMP
    }

    private interface NameCallback { void done(String name); }

    private static final int BLUE = 0xFF1565C0;
    private static final int LIGHT = 0xFFE3F2FD;
    private static final int RED = 0xFFC62828;
    private static final int GREEN = 0xFF2E7D32;
    private static final int GREY = 0xFF455A64;
    private static final int PURPLE = 0xFF6A1B9A;

    private NfcAdapter nfc;
    private Store store;
    private volatile Action action = Action.NONE;
    private TextView target; // gdzie pokazać wynik bieżącej akcji

    // Parametry oczekującej akcji
    private NdefMessage pendingMessage;
    private boolean pendingLock;
    private String pendingPwd = "";
    private int pendingPage;
    private byte[] pendingPageData;
    private boolean pendingProtectRead;
    private String pendingTech = "NfcA";
    private List<byte[]> pendingCommands;

    // Interfejs – wspólne
    private final Button[] tabs = new Button[5];
    private final View[] pages = new View[5];
    private LinearLayout waitBanner;
    private TextView waitText;
    private TextView nfcOffWarning;

    // Czytaj
    private TextView readInfo, readData;
    private String lastReadText = "";
    private NdefMessage lastReadMessage;

    // Zapisz
    private Spinner typeSpinner;
    private LinearLayout fieldsBox;
    private final List<EditText> edits = new ArrayList<>();
    private final List<Spinner> selects = new ArrayList<>();
    private LinearLayout recordsBox;
    private final List<NdefRecord> records = new ArrayList<>();
    private Button writeButton;
    private CheckBox lockAfterWrite;
    private EditText writePwd;
    private TextView writeResult;

    // Inne
    private EditText otherPwd;
    private TextView otherResult;
    private NdefMessage copyBuffer;
    private byte[] lastDump;
    private Spinner advTech;
    private EditText advCommands;

    // Wizytówka
    private Card myCard;
    private LinearLayout cardPreview;
    private final List<EditText> cardEdits = new ArrayList<>();
    private Spinner cardColor, cardIcon;
    private CheckBox cardWithVcard, cardInvertLogo;
    private TextView cardSize, cardResult;
    private LinearLayout readCardBox;
    private static final int PICK_LOGO = 42;

    // Moje tagi
    private LinearLayout savedBox;
    private TextView savedResult;

    private static final String[] TYPES = {
            "📝 Tekst", "🔗 Link / URL", "🧷 Własny URI", "📱 Aplikacja", "👥 Sieć społecznościowa",
            "🔍 Wyszukiwanie", "📁 Plik (link)", "✉️ E-mail", "👤 Kontakt (wizytówka)", "📞 Telefon",
            "💬 SMS", "📍 Lokalizacja (współrzędne)", "🏠 Adres", "🔵 Bluetooth", "📶 Sieć Wi-Fi", "📦 Dane (MIME)"};

    private static final String[] SOCIAL = {"Facebook", "Instagram", "TikTok", "X (Twitter)", "YouTube",
            "LinkedIn", "Snapchat", "Telegram", "WhatsApp (numer)", "GitHub"};
    private static final String[] SEARCH = {"Google", "YouTube", "Mapy Google", "Wikipedia (PL)", "DuckDuckGo"};
    private static final String[] WIFI_SEC = {"WPA2-Personal (AES)", "WPA/WPA2-Personal (AES/TKIP)", "Otwarta (bez hasła)"};
    private static final String[] TECHS = {"NfcA (ISO 14443-3A)", "IsoDep (ISO 14443-4)", "NfcB", "NfcF (FeliCa)", "NfcV (ISO 15693)"};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        nfc = NfcAdapter.getDefaultAdapter(this);
        store = new Store(this);
        buildUi();
        showTab(1);
        if (nfc == null) readInfo.setText("❌ Ten telefon nie ma NFC.");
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
        if (NfcAdapter.ACTION_NDEF_DISCOVERED.equals(intent.getAction())) {
            android.os.Parcelable[] raw = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES);
            if (raw != null && raw.length > 0) {
                NdefMessage m = (NdefMessage) raw[0];
                lastReadMessage = m;
                showCardFromMessage(m);
                readInfo.setText("Odczytano tag (otwarty przez system).");
                readData.setTextColor(Color.BLACK);
                readData.setText(NfcUtil.describeMessage(m));
                lastReadText = NfcUtil.describeMessage(m);
                showTab(1);
                return;
            }
        }
        Tag tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
        if (tag != null) {
            new Thread(() -> onTagDiscovered(tag)).start();
        }
    }

    private void showCardFromMessage(NdefMessage m) {
        readCardBox.removeAllViews();
        Card c = Card.find(m);
        if (c == null) return;
        readCardBox.addView(c.render(this, true), fullWidth(0));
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
                case EDIT_PAGE: doEditPage(tag); break;
                case FORMAT_MEM: doFormatMemory(tag); break;
                case SET_PWD: doSetPassword(tag); break;
                case REMOVE_PWD: doRemovePassword(tag); break;
                case ADVANCED: doAdvanced(tag); break;
                case WRITE_DUMP: doWriteDump(tag); break;
                default: doRead(tag);
            }
        } catch (NfcUtil.UserError e) {
            fail(e.getMessage());
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            fail("Błąd komunikacji z tagiem: " + msg
                    + "\nTrzymaj tag nieruchomo przy telefonie i spróbuj ponownie."
                    + (a != Action.NONE ? "\nJeśli tag ma hasło, wpisz je w polu „Hasło”." : ""));
        }
    }

    private static void close(TagTechnology t) {
        try { if (t != null) t.close(); } catch (Exception ignored) {}
    }

    /** Połączenie z tagiem Type 2 (NTAG/Ultralight) z opcjonalnym uwierzytelnieniem. */
    private NfcA openType2(Tag tag, String pwd, Type2.Chip[] chipOut) throws Exception {
        if (!Type2.isType2(tag)) throw new NfcUtil.UserError("Ta funkcja działa z tagami NTAG / MIFARE Ultralight.");
        NfcA a = NfcA.get(tag);
        a.connect();
        try {
            Type2.Chip c = Type2.identify(a);
            if (pwd != null && !pwd.isEmpty()) Type2.authenticate(a, Type2.passwordBytes(pwd));
            chipOut[0] = c;
            return a;
        } catch (Exception e) {
            close(a);
            throw e;
        }
    }

    private void doRead(Tag tag) throws Exception {
        StringBuilder info = new StringBuilder();
        if (Type2.isType2(tag)) {
            NfcA a = NfcA.get(tag);
            try {
                a.connect();
                Type2.Chip c = Type2.identify(a);
                Boolean prot = Type2.isProtected(a, c);
                info.append("🏷️ Układ: ").append(c.name).append('\n');
                info.append("🧠 Pamięć: ").append(c.totalPages * 4).append(" B : ").append(c.totalPages)
                    .append(" stron (po 4 B), dane: ").append(c.userBytes()).append(" B\n");
                info.append("🔑 Chroniony hasłem: ").append(prot == null ? "nie wiadomo" : prot ? "TAK" : "nie").append('\n');
            } catch (Exception ignored) {
            } finally {
                close(a);
            }
        }
        info.append(NfcUtil.describeTag(tag));

        String data;
        NdefMessage msg = null;
        Ndef ndef = Ndef.get(tag);
        if (ndef != null) {
            ndef.connect();
            try {
                msg = ndef.getNdefMessage();
                int used = msg == null ? 0 : msg.toByteArray().length;
                int max = ndef.getMaxSize();
                info.append("📊 Zajęte: ").append(used).append(" / ").append(max).append(" B (")
                    .append(max > 0 ? used * 100 / max : 0).append("%)\n");
            } finally {
                close(ndef);
            }
            StringBuilder d = new StringBuilder();
            if (msg == null) {
                d.append("📭 Tag jest pusty (brak danych NDEF).");
            } else {
                NdefRecord[] recs = msg.getRecords();
                if (recs.length == 1 && recs[0].getTnf() == NdefRecord.TNF_EMPTY) {
                    d.append("📭 Tag jest pusty (wyczyszczony).");
                } else {
                    d.append("Rekordów: ").append(recs.length).append('\n');
                    for (int i = 0; i < recs.length; i++) {
                        d.append("\n── Rekord ").append(i + 1).append(" ──\n").append(NfcUtil.describeRecordDetailed(recs[i]));
                    }
                }
            }
            data = d.toString();
        } else {
            data = "Brak danych NDEF do odczytania.\nSurową pamięć zobaczysz w zakładce „Inne” → „Czytaj pamięć”.";
        }
        final NdefMessage fMsg = msg;
        final String fData = data;
        final String fInfo = info.toString();
        lastReadText = fInfo + "\n" + data;
        runOnUiThread(() -> {
            lastReadMessage = fMsg;
            showCardFromMessage(fMsg);
            showTab(1);
            readInfo.setText(fInfo);
            readData.setTextColor(Color.BLACK);
            readData.setText(fData);
            vibrate(true);
        });
    }

    /** Zapis wiadomości: zwykłym NDEF albo (z hasłem) surowo stronami Type 2. */
    private void writeMessage(Tag tag, NdefMessage msg, String pwd) throws Exception {
        if (pwd != null && !pwd.isEmpty()) {
            Type2.Chip[] c = new Type2.Chip[1];
            NfcA a = openType2(tag, pwd, c);
            try { Type2.writeNdef(a, c[0], msg.toByteArray()); } finally { close(a); }
            return;
        }
        int size = msg.toByteArray().length;
        Ndef ndef = Ndef.get(tag);
        if (ndef != null) {
            ndef.connect();
            try {
                if (!ndef.isWritable()) throw new NfcUtil.UserError("Tag jest zablokowany – nie można na nim zapisać.");
                if (size > ndef.getMaxSize())
                    throw new NfcUtil.UserError("Za dużo danych: " + size + " B, a tag mieści " + ndef.getMaxSize() + " B.");
                ndef.writeNdefMessage(msg);
            } finally {
                close(ndef);
            }
            return;
        }
        NdefFormatable f = NdefFormatable.get(tag);
        if (f != null) {
            f.connect();
            try { f.format(msg); } finally { close(f); }
            return;
        }
        throw new NfcUtil.UserError("Ten tag nie obsługuje zapisu NDEF.");
    }

    private void lockTag(Tag tag) throws Exception {
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) throw new NfcUtil.UserError("Ten tag nie obsługuje blokady NDEF.");
        ndef.connect();
        try {
            if (!ndef.isWritable()) throw new NfcUtil.UserError("Ten tag jest już zablokowany.");
            if (!ndef.canMakeReadOnly()) throw new NfcUtil.UserError("Tego tagu nie da się zablokować.");
            if (!ndef.makeReadOnly()) throw new NfcUtil.UserError("Blokada nie powiodła się.");
        } finally {
            close(ndef);
        }
    }

    private void doWrite(Tag tag) throws Exception {
        writeMessage(tag, pendingMessage, pendingPwd);
        String msg = "✅ Zapisano " + pendingMessage.getRecords().length + " rekord(y), " + pendingMessage.toByteArray().length + " B.";
        if (pendingLock) {
            lockTag(tag);
            msg += "\n🔒 Tag zablokowany na stałe.";
        }
        ok(msg);
    }

    private void doErase(Tag tag) throws Exception {
        if (pendingPwd.isEmpty() && Ndef.get(tag) == null && NdefFormatable.get(tag) != null) {
            ok("✅ Tag jest już pusty (niesformatowany).");
            return;
        }
        writeMessage(tag, NfcUtil.emptyMessage(), pendingPwd);
        ok("✅ Tag wyczyszczony.");
    }

    private void doFormat(Tag tag) throws Exception {
        NdefFormatable f = NdefFormatable.get(tag);
        if (f == null) {
            if (Ndef.get(tag) != null) { ok("ℹ️ Tag jest już sformatowany (NDEF). Możesz od razu na nim zapisywać."); return; }
            throw new NfcUtil.UserError("Tego tagu nie da się sformatować do NDEF.");
        }
        f.connect();
        try { f.format(NfcUtil.emptyMessage()); } finally { close(f); }
        ok("✅ Tag sformatowany (NDEF). Możesz na nim zapisywać.");
    }

    private void doCopyRead(Tag tag) throws Exception {
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) throw new NfcUtil.UserError("Tag źródłowy nie zawiera danych NDEF – nie ma czego kopiować.");
        ndef.connect();
        NdefMessage m;
        try { m = ndef.getNdefMessage(); } finally { close(ndef); }
        if (m == null) throw new NfcUtil.UserError("Tag źródłowy jest pusty.");
        copyBuffer = m;
        action = Action.COPY_WRITE;
        runOnUiThread(() -> {
            vibrate(true);
            target.setTextColor(GREEN);
            target.setText("📋 Skopiowano " + m.getRecords().length + " rekord(y), " + m.toByteArray().length + " B.");
            showWait("Krok 2/2: zabierz tag źródłowy i zbliż tag DOCELOWY…");
        });
    }

    private void doCopyWrite(Tag tag) throws Exception {
        writeMessage(tag, copyBuffer, pendingPwd);
        ok("✅ Skopiowano dane na nowy tag.\nMożesz zbliżyć kolejny tag, żeby zrobić następną kopię, albo naciśnij Anuluj.", Action.COPY_WRITE);
    }

    private void doDump(Tag tag) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("UID: ").append(NfcUtil.hex(tag.getId())).append("\n");
        byte[] dumpBytes = null;
        MifareClassic mc = null;
        try { mc = MifareClassic.get(tag); } catch (Exception ignored) {}
        if (Type2.isType2(tag)) {
            Type2.Chip[] c = new Type2.Chip[1];
            NfcA a = openType2(tag, pendingPwd, c);
            try {
                dumpBytes = Type2.dump(a, c[0]);
            } finally { close(a); }
            sb.append("Układ: ").append(c[0].name).append("\n\n");
            int pagesRead = dumpBytes.length / 4;
            for (int p = 0; p < pagesRead; p++) {
                byte[] d = new byte[4];
                System.arraycopy(dumpBytes, p * 4, d, 0, 4);
                sb.append(String.format(Locale.ROOT, "%02X ", p)).append(NfcUtil.hexCompact(d, 4))
                  .append(' ').append(ascii(d)).append("  ").append(Type2.pageRole(c[0], p)).append('\n');
            }
            sb.append("\nOdczytano ").append(pagesRead).append(" z ").append(c[0].totalPages).append(" stron");
            if (pagesRead < c[0].totalPages) sb.append(" (reszta chroniona hasłem)");
            sb.append('.');
        } else if (mc != null) {
            mc.connect();
            try {
                byte[][] keys = {MifareClassic.KEY_DEFAULT, MifareClassic.KEY_NFC_FORUM,
                        MifareClassic.KEY_MIFARE_APPLICATION_DIRECTORY};
                int okSectors = 0;
                sb.append("MIFARE Classic, sektorów: ").append(mc.getSectorCount()).append("\n\n");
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
            sb.append("\nZrzut pamięci działa dla tagów NTAG / MIFARE Ultralight / MIFARE Classic.\n\n")
              .append(NfcUtil.describeTag(tag));
        }
        final byte[] fDump = dumpBytes;
        final String res = sb.toString();
        runOnUiThread(() -> {
            if (fDump != null) lastDump = fDump;
            hideWait();
            action = Action.NONE;
            vibrate(true);
            target.setTextColor(Color.BLACK);
            target.setText(res);
        });
    }

    private void doLock(Tag tag) throws Exception {
        lockTag(tag);
        ok("🔒 Tag zablokowany na stałe. Od teraz można go tylko czytać.");
    }

    private void doEditPage(Tag tag) throws Exception {
        Type2.Chip[] c = new Type2.Chip[1];
        NfcA a = openType2(tag, pendingPwd, c);
        try {
            if (pendingPage >= c[0].totalPages)
                throw new NfcUtil.UserError("Ten układ ma tylko " + c[0].totalPages + " stron (0–" + (c[0].totalPages - 1) + ").");
            Type2.writePage(a, pendingPage, pendingPageData);
            byte[] check = Type2.readPage(a, pendingPage);
            ok(String.format(Locale.ROOT, "✅ Zapisano stronę %02X: %s\nOdczyt kontrolny: %s",
                    pendingPage, NfcUtil.hexCompact(pendingPageData, 4), NfcUtil.hexCompact(check, 4)));
        } finally { close(a); }
    }

    private void doFormatMemory(Tag tag) throws Exception {
        Type2.Chip[] c = new Type2.Chip[1];
        NfcA a = openType2(tag, pendingPwd, c);
        try {
            Type2.formatMemory(a, c[0]);
        } finally { close(a); }
        ok("✅ Pamięć wyzerowana (" + c[0].userBytes() + " B), tag ma pustą wiadomość NDEF.");
    }

    private void doSetPassword(Tag tag) throws Exception {
        Type2.Chip[] c = new Type2.Chip[1];
        NfcA a = openType2(tag, null, c);
        try {
            Type2.setPassword(a, c[0], Type2.passwordBytes(pendingPwd), pendingProtectRead);
        } finally { close(a); }
        ok("🔑 Hasło ustawione (" + c[0].name + ").\n"
                + (pendingProtectRead ? "Bez hasła nie da się tagu ani czytać, ani zapisać." : "Tag da się czytać, ale zapis wymaga hasła.")
                + "\nZapamiętaj hasło – bez niego nie zmienisz zawartości tagu.");
    }

    private void doRemovePassword(Tag tag) throws Exception {
        Type2.Chip[] c = new Type2.Chip[1];
        NfcA a = openType2(tag, null, c);
        try {
            Type2.removePassword(a, c[0], Type2.passwordBytes(pendingPwd));
        } finally { close(a); }
        ok("🔓 Hasło usunięte. Tag jest znowu w pełni dostępny.");
    }

    private void doWriteDump(Tag tag) throws Exception {
        Type2.Chip[] c = new Type2.Chip[1];
        NfcA a = openType2(tag, pendingPwd, c);
        int n;
        try {
            n = Type2.writeUserPagesFromDump(a, c[0], lastDump);
        } finally { close(a); }
        ok("✅ Zapisano " + n + " stron danych ze zrzutu na " + c[0].name + ".");
    }

    private static byte[] tx(TagTechnology t, byte[] cmd) throws IOException {
        if (t instanceof NfcA) return ((NfcA) t).transceive(cmd);
        if (t instanceof IsoDep) return ((IsoDep) t).transceive(cmd);
        if (t instanceof NfcB) return ((NfcB) t).transceive(cmd);
        if (t instanceof NfcF) return ((NfcF) t).transceive(cmd);
        if (t instanceof NfcV) return ((NfcV) t).transceive(cmd);
        throw new IOException("Nieobsługiwana technologia");
    }

    private void doAdvanced(Tag tag) throws Exception {
        TagTechnology t;
        switch (pendingTech) {
            case "IsoDep": t = IsoDep.get(tag); break;
            case "NfcB": t = NfcB.get(tag); break;
            case "NfcF": t = NfcF.get(tag); break;
            case "NfcV": t = NfcV.get(tag); break;
            default: t = NfcA.get(tag);
        }
        if (t == null) throw new NfcUtil.UserError("Ten tag nie obsługuje technologii " + pendingTech + ".");
        StringBuilder sb = new StringBuilder("Technologia: " + pendingTech + "\n\n");
        t.connect();
        try {
            for (byte[] cmd : pendingCommands) {
                sb.append("→ ").append(NfcUtil.hexCompact(cmd, 64)).append('\n');
                try {
                    byte[] r = tx(t, cmd);
                    sb.append("← ").append(r.length == 0 ? "(pusta odpowiedź)" : NfcUtil.hexCompact(r, 256)).append("\n\n");
                } catch (IOException e) {
                    sb.append("✖ brak odpowiedzi / błąd: ").append(e.getMessage()).append("\n\n");
                }
            }
        } finally { close(t); }
        final String res = sb.toString();
        runOnUiThread(() -> {
            hideWait();
            action = Action.NONE;
            vibrate(true);
            target.setTextColor(Color.BLACK);
            target.setText(res);
        });
    }

    private static String ascii(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(x >= 32 && x < 127 ? (char) x : '.');
        return sb.toString();
    }

    private void ok(String message) { ok(message, Action.NONE); }

    private void ok(String message, Action next) {
        action = next;
        runOnUiThread(() -> {
            vibrate(true);
            if (next == Action.NONE) hideWait();
            if (target != null) {
                target.setTextColor(GREEN);
                target.setText(message);
            }
            Toast.makeText(this, message.split("\n")[0], Toast.LENGTH_SHORT).show();
        });
    }

    private void fail(String message) {
        runOnUiThread(() -> {
            vibrate(false);
            TextView t = action == Action.NONE || target == null ? readData : target;
            if (action == Action.NONE) showTab(1);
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
    //  Interfejs – elementy wspólne
    // =====================================================================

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
        String[] names = {"Wizytówka", "Czytaj", "Zapisz", "Inne", "Moje"};
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
            b.setText(names[i]);
            b.setAllCaps(false);
            b.setTextSize(13);
            b.setPadding(0, 0, 0, 0);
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
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(32));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        pages[0] = buildCardPage();
        pages[1] = buildReadPage();
        pages[2] = buildWritePage();
        pages[3] = buildOtherPage();
        pages[4] = buildSavedPage();
        for (View p : pages) content.addView(p);

        setContentView(root);
    }

    private void showTab(int idx) {
        for (int i = 0; i < 5; i++) {
            pages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            tabs[i].setTextColor(i == idx ? Color.WHITE : 0xAAFFFFFF);
            tabs[i].setTypeface(i == idx ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        if (idx == 4) refreshSaved();
    }

    private void showWait(String text) {
        waitText.setText("📲 " + text);
        waitBanner.setVisibility(View.VISIBLE);
    }

    private void hideWait() {
        waitBanner.setVisibility(View.GONE);
    }

    private void arm(Action a, String text, TextView resultView) {
        if (nfc != null && !nfc.isEnabled()) {
            Toast.makeText(this, "Najpierw włącz NFC.", Toast.LENGTH_LONG).show();
            return;
        }
        target = resultView;
        if (target != null) target.setText("");
        action = a;
        showWait(text);
    }

    private LinearLayout.LayoutParams fullWidth(int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMarginDp);
        return lp;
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
        parent.addView(t, fullWidth(10));
        return t;
    }

    private TextView section(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(BLUE);
        parent.addView(t, fullWidth(22));
        return t;
    }

    private TextView label(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14);
        t.setTextColor(0xFF555555);
        parent.addView(t, fullWidth(10));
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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        lp.topMargin = dp(10);
        parent.addView(b, lp);
        return b;
    }

    private Button smallButton(LinearLayout parent, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        parent.addView(b, fullWidth(6));
        return b;
    }

    private TextView result(LinearLayout parent) {
        TextView t = new TextView(this);
        t.setTextSize(14);
        t.setTextIsSelectable(true);
        parent.addView(t, fullWidth(12));
        return t;
    }

    private EditText edit(String hint, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(inputType);
        return e;
    }

    private void copyToClipboard(String s) {
        if (s == null || s.isEmpty()) { Toast.makeText(this, "Brak danych do skopiowania.", Toast.LENGTH_SHORT).show(); return; }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("NFC", s));
        Toast.makeText(this, "Skopiowano do schowka", Toast.LENGTH_SHORT).show();
    }

    private void share(String s) {
        if (s == null || s.isEmpty()) { Toast.makeText(this, "Brak danych do udostępnienia.", Toast.LENGTH_SHORT).show(); return; }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, s);
        startActivity(Intent.createChooser(i, "Udostępnij"));
    }

    private void askName(String title, String initial, NameCallback cb) {
        EditText e = edit("Nazwa", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setText(initial);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(e, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("Zapisz", (d, w) -> {
                    String n = e.getText().toString().trim();
                    cb.done(n.isEmpty() ? initial : n);
                })
                .setNegativeButton("Anuluj", null)
                .show();
    }

    private void confirm(String title, String msg, String yes, Runnable r) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton(yes, (d, w) -> r.run())
                .setNegativeButton("Anuluj", null)
                .show();
    }

    // =====================================================================
    //  Wizytówka
    // =====================================================================

    private View buildCardPage() {
        myCard = Card.load(this);
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);

        section(p, "PODGLĄD");
        cardPreview = new LinearLayout(this);
        cardPreview.setOrientation(LinearLayout.VERTICAL);
        cardPreview.setPadding(dp(4), dp(8), dp(4), dp(8));
        p.addView(cardPreview, fullWidth(4));

        section(p, "TWOJE DANE");
        String[] hints = {"Imię i nazwisko", "Firma / zawód (np. Hydraulik, Kowalski Sp. z o.o.)", "Telefon",
                "E-mail", "Adres", "Strona www (opcjonalnie)"};
        int[] types = {T_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME, T_TEXT, T_PHONE, T_MAIL, T_TEXT, T_URI};
        String[] vals = {myCard.name, myCard.title, myCard.phone, myCard.email, myCard.address, myCard.www};
        cardEdits.clear();
        for (int i = 0; i < 6; i++) {
            EditText e = edit(hints[i], types[i]);
            e.setText(vals[i]);
            e.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(android.text.Editable s) { updateCard(); }
            });
            p.addView(e, fullWidth(2));
            cardEdits.add(e);
        }

        section(p, "WYGLĄD");
        label(p, "Kolor wizytówki");
        cardColor = new Spinner(this);
        cardColor.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, Card.COLOR_NAMES));
        cardColor.setSelection(myCard.color);
        p.addView(cardColor, fullWidth(2));

        label(p, "Logo: ikona albo własny obrazek");
        String[] iconItems = new String[Card.ICONS.length + 1];
        for (int i = 0; i < Card.ICONS.length; i++) iconItems[i] = Card.ICONS[i] + "  ikona " + (i + 1);
        iconItems[Card.ICONS.length] = "🖼️  Własne logo (z galerii)";
        cardIcon = new Spinner(this);
        cardIcon.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, iconItems));
        cardIcon.setSelection(myCard.icon == Card.CUSTOM_LOGO ? Card.ICONS.length : myCard.icon);
        p.addView(cardIcon, fullWidth(2));

        AdapterView.OnItemSelectedListener upd = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) { updateCard(); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        };
        cardColor.setOnItemSelectedListener(upd);
        cardIcon.setOnItemSelectedListener(upd);

        smallButton(p, "🖼️ Wybierz logo z galerii", v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            try { startActivityForResult(Intent.createChooser(i, "Wybierz logo"), PICK_LOGO); }
            catch (Exception e) { Toast.makeText(this, "Brak galerii.", Toast.LENGTH_SHORT).show(); }
        });
        cardInvertLogo = new CheckBox(this);
        cardInvertLogo.setText("Odwróć kolory logo (gdy logo jest jasne na ciemnym tle)");
        p.addView(cardInvertLogo, fullWidth(2));
        label(p, "Własne logo zapisuje się na tagu jako mały, jednokolorowy obrazek 48×48 (ok. 290 B), "
                + "żeby zmieściło się bez internetu. Najlepiej wygląda proste logo lub sylwetka.");

        section(p, "ZAPIS NA TAG");
        cardWithVcard = new CheckBox(this);
        cardWithVcard.setText("Dołącz kontakt dla telefonów bez tej aplikacji (zalecane)");
        cardWithVcard.setChecked(true);
        cardWithVcard.setOnCheckedChangeListener((b, c) -> updateCard());
        p.addView(cardWithVcard, fullWidth(2));
        cardSize = label(p, "");
        bigButton(p, "🪪 Zapisz wizytówkę na tag", GREEN, v -> {
            updateCard();
            if (myCard.name.isEmpty()) { Toast.makeText(this, "Wpisz przynajmniej imię i nazwisko.", Toast.LENGTH_SHORT).show(); return; }
            pendingMessage = myCard.message(cardWithVcard.isChecked());
            pendingLock = false;
            pendingPwd = "";
            arm(Action.WRITE, "Zbliż tag, żeby zapisać wizytówkę (" + pendingMessage.toByteArray().length + " B)…", cardResult);
        });
        smallButton(p, "💾 Zapisz w „Moich tagach”", v -> {
            updateCard();
            store.add("Wizytówka: " + (myCard.name.isEmpty() ? "bez nazwy" : myCard.name), myCard.message(cardWithVcard.isChecked()));
            Toast.makeText(this, "Zapisano w „Moich tagach”", Toast.LENGTH_SHORT).show();
        });
        cardResult = result(p);
        updateCard();
        return p;
    }

    private void updateCard() {
        if (cardPreview == null || cardEdits.size() < 6 || cardColor == null || cardIcon == null) return;
        myCard.name = cardEdits.get(0).getText().toString().trim();
        myCard.title = cardEdits.get(1).getText().toString().trim();
        myCard.phone = cardEdits.get(2).getText().toString().trim();
        myCard.email = cardEdits.get(3).getText().toString().trim();
        myCard.address = cardEdits.get(4).getText().toString().trim();
        myCard.www = cardEdits.get(5).getText().toString().trim();
        myCard.color = cardColor.getSelectedItemPosition();
        int ic = cardIcon.getSelectedItemPosition();
        if (ic >= Card.ICONS.length) {
            myCard.icon = myCard.logo == null ? 0 : Card.CUSTOM_LOGO;
        } else {
            myCard.icon = ic;
        }
        myCard.save(this);
        cardPreview.removeAllViews();
        cardPreview.addView(myCard.render(this, false));
        if (cardSize != null && cardWithVcard != null) {
            int size = myCard.message(cardWithVcard.isChecked()).toByteArray().length + 4;
            String fits;
            if (size <= 137) fits = "zmieści się na każdym tagu NTAG213/215/216";
            else if (size <= 496) fits = "potrzebny tag NTAG215 lub NTAG216";
            else if (size <= 868) fits = "potrzebny tag NTAG216";
            else fits = "⚠️ za dużo nawet na NTAG216 – skróć dane albo wyłącz kontakt/logo";
            String note = (ic >= Card.ICONS.length && myCard.logo == null) ? "\n🖼️ Wybierz obrazek przyciskiem „Wybierz logo z galerii”." : "";
            cardSize.setText("📏 Rozmiar: ok. " + size + " B – " + fits + "." + note);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_LOGO || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = 4;
            android.graphics.Bitmap bmp;
            try (java.io.InputStream in = getContentResolver().openInputStream(data.getData())) {
                bmp = android.graphics.BitmapFactory.decodeStream(in, null, o);
            }
            if (bmp == null) throw new Exception("nie można odczytać obrazka");
            myCard.logo = Card.makeLogo(bmp, cardInvertLogo.isChecked());
            myCard.icon = Card.CUSTOM_LOGO;
            cardIcon.setSelection(Card.ICONS.length);
            updateCard();
            Toast.makeText(this, "Logo dodane", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Nie udało się wczytać logo: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // =====================================================================
    //  Czytaj
    // =====================================================================

    private View buildReadPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        label(p, "Zbliż tag NFC do tyłu telefonu – szczegóły pojawią się automatycznie.");
        readCardBox = new LinearLayout(this);
        readCardBox.setOrientation(LinearLayout.VERTICAL);
        p.addView(readCardBox, fullWidth(8));
        section(p, "SZCZEGÓŁY TAGU");
        readInfo = card(p, "Czekam na tag…");
        section(p, "ZAWARTOŚĆ");
        readData = card(p, "");

        smallButton(p, "💾 Zapisz w „Moich tagach”", v -> {
            if (lastReadMessage == null) { Toast.makeText(this, "Najpierw odczytaj tag z danymi.", Toast.LENGTH_SHORT).show(); return; }
            NdefMessage m = lastReadMessage;
            askName("Nazwa zapisanego tagu", "Tag " + new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(new Date()), n -> {
                store.add(n, m);
                Toast.makeText(this, "Zapisano w „Moich tagach”", Toast.LENGTH_SHORT).show();
            });
        });
        smallButton(p, "✏️ Edytuj i zapisz na innym tagu", v -> {
            if (lastReadMessage == null) { Toast.makeText(this, "Najpierw odczytaj tag z danymi.", Toast.LENGTH_SHORT).show(); return; }
            loadIntoWriter(lastReadMessage);
        });
        smallButton(p, "📋 Kopiuj do schowka", v -> copyToClipboard(lastReadText));
        smallButton(p, "📤 Udostępnij", v -> share(lastReadText));
        return p;
    }

    // =====================================================================
    //  Zapisz
    // =====================================================================

    private View buildWritePage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);

        section(p, "DODAJ REKORD");
        typeSpinner = new Spinner(this);
        typeSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, TYPES));
        p.addView(typeSpinner, fullWidth(6));

        fieldsBox = new LinearLayout(this);
        fieldsBox.setOrientation(LinearLayout.VERTICAL);
        p.addView(fieldsBox);
        typeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) { buildFields(pos); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        buildFields(0);

        bigButton(p, "➕ Dodaj rekord", BLUE, v -> addCurrentRecord());

        section(p, "REKORDY DO ZAPISANIA (stuknij, żeby przesunąć lub usunąć)");
        recordsBox = new LinearLayout(this);
        recordsBox.setOrientation(LinearLayout.VERTICAL);
        p.addView(recordsBox);

        section(p, "OPCJE");
        lockAfterWrite = new CheckBox(this);
        lockAfterWrite.setText("🔒 Zablokuj tag na stałe po zapisie (nieodwracalne)");
        p.addView(lockAfterWrite, fullWidth(4));
        writePwd = edit("🔑 Hasło tagu (tylko jeśli tag jest chroniony)", T_PWD);
        p.addView(writePwd, fullWidth(4));

        writeButton = bigButton(p, "✏️ Zapisz na tag", GREEN, v -> startWrite());
        smallButton(p, "💾 Zapisz zestaw w „Moich tagach”", v -> {
            if (records.isEmpty()) { Toast.makeText(this, "Najpierw dodaj rekordy.", Toast.LENGTH_SHORT).show(); return; }
            NdefMessage m = new NdefMessage(records.toArray(new NdefRecord[0]));
            askName("Nazwa zestawu", NfcUtil.shortLabel(records.get(0)), n -> {
                store.add(n, m);
                Toast.makeText(this, "Zapisano w „Moich tagach”", Toast.LENGTH_SHORT).show();
            });
        });
        smallButton(p, "🗑 Wyczyść listę", v -> { records.clear(); refreshRecords(); });
        writeResult = result(p);
        refreshRecords();
        return p;
    }

    private void startWrite() {
        if (records.isEmpty()) {
            if (!addCurrentRecord()) return;
        }
        pendingMessage = new NdefMessage(records.toArray(new NdefRecord[0]));
        pendingLock = lockAfterWrite.isChecked();
        pendingPwd = writePwd.getText().toString().trim();
        Runnable go = () -> arm(Action.WRITE, "Zbliż tag, żeby zapisać (" + pendingMessage.toByteArray().length + " B)…", writeResult);
        if (pendingLock) {
            confirm("⚠️ Blokada po zapisie",
                    "Po zapisie tag zostanie zablokowany NA ZAWSZE i nie da się go już zmienić ani skasować. Kontynuować?",
                    "Tak, zapisz i zablokuj", go);
        } else {
            go.run();
        }
    }

    private EditText field(String hint, int inputType) {
        EditText e = edit(hint, inputType);
        fieldsBox.addView(e, fullWidth(2));
        edits.add(e);
        return e;
    }

    private Spinner choice(String[] items) {
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items));
        fieldsBox.addView(s, fullWidth(6));
        selects.add(s);
        return s;
    }

    private static final int T_TEXT = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    private static final int T_PLAIN = InputType.TYPE_CLASS_TEXT;
    private static final int T_URI = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI;
    private static final int T_MAIL = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;
    private static final int T_PHONE = InputType.TYPE_CLASS_PHONE;
    private static final int T_NUM = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED;
    private static final int T_PWD = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;

    private void buildFields(int type) {
        fieldsBox.removeAllViews();
        edits.clear();
        selects.clear();
        switch (type) {
            case 0: field("Wpisz tekst", T_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE).setSingleLine(false); break;
            case 1: field("np. https://www.google.pl", T_URI); break;
            case 2: field("Dowolny URI, np. myapp://start albo spotify:playlist:…", T_URI); break;
            case 3: field("Nazwa pakietu, np. com.spotify.music", T_PLAIN); break;
            case 4: choice(SOCIAL); field("Nazwa użytkownika (bez @) lub numer", T_PLAIN); break;
            case 5: choice(SEARCH); field("Czego szukać?", T_TEXT); break;
            case 6: field("Link do pliku, np. https://…/plik.pdf", T_URI); break;
            case 7: field("Adres e-mail", T_MAIL); field("Temat (opcjonalnie)", T_TEXT); field("Treść (opcjonalnie)", T_TEXT); break;
            case 8:
                field("Imię i nazwisko", T_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME);
                field("Telefon", T_PHONE);
                field("E-mail", T_MAIL);
                field("Firma (opcjonalnie)", T_TEXT);
                field("Adres (opcjonalnie)", T_TEXT);
                field("Strona www (opcjonalnie)", T_URI);
                break;
            case 9: field("Numer telefonu, np. +48123456789", T_PHONE); break;
            case 10: field("Numer telefonu", T_PHONE); field("Treść SMS (opcjonalnie)", T_TEXT); break;
            case 11: field("Szerokość geogr., np. 52.2297", T_NUM); field("Długość geogr., np. 21.0122", T_NUM); break;
            case 12: field("Adres, np. ul. Marszałkowska 1, Warszawa", T_TEXT); break;
            case 13: field("Adres MAC, np. C5:A3:12:F2:54:42", T_PLAIN); break;
            case 14: field("Nazwa sieci (SSID)", T_PLAIN); choice(WIFI_SEC); field("Hasło Wi-Fi", T_PWD); break;
            case 15: field("Typ MIME, np. text/plain", T_PLAIN); field("Dane", T_TEXT); break;
            default: break;
        }
    }

    private String ev(int i) { return edits.get(i).getText().toString().trim(); }

    private boolean addCurrentRecord() {
        int type = typeSpinner.getSelectedItemPosition();
        try {
            if (edits.isEmpty() || ev(0).isEmpty()) throw new NfcUtil.UserError("Uzupełnij pierwsze pole.");
            NdefRecord r;
            String a = ev(0);
            switch (type) {
                case 0: r = NfcUtil.textRecord(edits.get(0).getText().toString()); break;
                case 1: case 6:
                    if (!a.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) a = "https://" + a;
                    r = NfcUtil.uriRecord(a); break;
                case 2: r = NfcUtil.uriRecord(a); break;
                case 3: r = NdefRecord.createApplicationRecord(a); break;
                case 4: r = NfcUtil.uriRecord(socialUrl(selects.get(0).getSelectedItemPosition(), a.replace("@", ""))); break;
                case 5: r = NfcUtil.uriRecord(searchUrl(selects.get(0).getSelectedItemPosition(), a)); break;
                case 7: {
                    StringBuilder u = new StringBuilder("mailto:" + a);
                    String sep = "?";
                    if (!ev(1).isEmpty()) { u.append(sep).append("subject=").append(Uri.encode(ev(1))); sep = "&"; }
                    if (!ev(2).isEmpty()) u.append(sep).append("body=").append(Uri.encode(ev(2)));
                    r = NfcUtil.uriRecord(u.toString()); break;
                }
                case 8: r = NfcUtil.vcardRecord(a, ev(1), ev(2), ev(3), ev(4), ev(5)); break;
                case 9: r = NfcUtil.uriRecord("tel:" + a.replace(" ", "")); break;
                case 10: r = NfcUtil.uriRecord("sms:" + a.replace(" ", "") + (ev(1).isEmpty() ? "" : "?body=" + Uri.encode(ev(1)))); break;
                case 11:
                    if (ev(1).isEmpty()) throw new NfcUtil.UserError("Podaj długość geograficzną.");
                    r = NfcUtil.uriRecord("geo:" + a.replace(',', '.') + "," + ev(1).replace(',', '.')); break;
                case 12: r = NfcUtil.uriRecord("geo:0,0?q=" + Uri.encode(a)); break;
                case 13: r = NfcUtil.bluetoothRecord(a); break;
                case 14: {
                    int sec = selects.get(0).getSelectedItemPosition();
                    int s = sec == 2 ? 0 : sec == 1 ? 2 : 1;
                    if (s != 0 && edits.get(1).getText().length() < 8) throw new NfcUtil.UserError("Hasło Wi-Fi musi mieć co najmniej 8 znaków.");
                    r = NfcUtil.wifiRecord(a, s == 0 ? "" : edits.get(1).getText().toString(), s); break;
                }
                case 15:
                    if (!a.contains("/")) throw new NfcUtil.UserError("Typ MIME ma postać typ/podtyp, np. text/plain.");
                    r = NfcUtil.mimeRecord(a, edits.get(1).getText().toString()); break;
                default: return false;
            }
            records.add(r);
            for (EditText e : edits) e.setText("");
            refreshRecords();
            return true;
        } catch (NfcUtil.UserError e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Błędne dane: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
        return false;
    }

    private static String socialUrl(int which, String user) {
        switch (which) {
            case 0: return "https://www.facebook.com/" + user;
            case 1: return "https://www.instagram.com/" + user;
            case 2: return "https://www.tiktok.com/@" + user;
            case 3: return "https://x.com/" + user;
            case 4: return "https://www.youtube.com/@" + user;
            case 5: return "https://www.linkedin.com/in/" + user;
            case 6: return "https://www.snapchat.com/add/" + user;
            case 7: return "https://t.me/" + user;
            case 8: return "https://wa.me/" + user.replaceAll("[^0-9]", "");
            default: return "https://github.com/" + user;
        }
    }

    private static String searchUrl(int which, String q) {
        String e = Uri.encode(q);
        switch (which) {
            case 1: return "https://www.youtube.com/results?search_query=" + e;
            case 2: return "https://www.google.com/maps/search/?api=1&query=" + e;
            case 3: return "https://pl.wikipedia.org/w/index.php?search=" + e;
            case 4: return "https://duckduckgo.com/?q=" + e;
            default: return "https://www.google.com/search?q=" + e;
        }
    }

    private void refreshRecords() {
        recordsBox.removeAllViews();
        if (records.isEmpty()) {
            TextView t = new TextView(this);
            t.setText("Brak rekordów. Dodaj rekord powyżej (albo od razu naciśnij „Zapisz na tag”).");
            t.setTextColor(0xFF888888);
            recordsBox.addView(t, fullWidth(6));
            writeButton.setText("✏️ Zapisz na tag");
            return;
        }
        for (int i = 0; i < records.size(); i++) {
            final int idx = i;
            TextView t = card(recordsBox, (i + 1) + ". " + NfcUtil.shortLabel(records.get(i))
                    + "   (" + new NdefMessage(records.get(i)).toByteArray().length + " B)");
            t.setTextIsSelectable(false);
            t.setOnClickListener(v -> recordMenu(idx));
        }
        int size = new NdefMessage(records.toArray(new NdefRecord[0])).toByteArray().length;
        writeButton.setText("✏️ Zapisz na tag / " + size + " B");
    }

    private void recordMenu(int idx) {
        String[] opts = {"⬆️ Przesuń w górę", "⬇️ Przesuń w dół", "🗑 Usuń", "🔎 Szczegóły"};
        new AlertDialog.Builder(this)
                .setTitle("Rekord " + (idx + 1))
                .setItems(opts, (d, w) -> {
                    if (w == 0 && idx > 0) {
                        records.add(idx - 1, records.remove(idx));
                    } else if (w == 1 && idx < records.size() - 1) {
                        records.add(idx + 1, records.remove(idx));
                    } else if (w == 2) {
                        records.remove(idx);
                    } else if (w == 3) {
                        new AlertDialog.Builder(this).setTitle("Rekord " + (idx + 1))
                                .setMessage(NfcUtil.describeRecordDetailed(records.get(idx)))
                                .setPositiveButton("OK", null).show();
                    }
                    refreshRecords();
                })
                .show();
    }

    private void loadIntoWriter(NdefMessage m) {
        records.clear();
        for (NdefRecord r : m.getRecords()) if (r.getTnf() != NdefRecord.TNF_EMPTY) records.add(r);
        refreshRecords();
        showTab(2);
        Toast.makeText(this, "Wczytano " + records.size() + " rekord(y) – możesz je edytować i zapisać.", Toast.LENGTH_SHORT).show();
    }

    // =====================================================================
    //  Inne
    // =====================================================================

    private View buildOtherPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);

        label(p, "Hasło (dla tagów chronionych hasłem oraz do ustawiania/usuwania hasła). "
                + "8 znaków hex (np. 1234ABCD) = dokładnie to hasło; inny tekst jest zamieniany na hasło automatycznie.");
        otherPwd = edit("🔑 Hasło (opcjonalnie)", T_PWD);
        p.addView(otherPwd, fullWidth(4));

        section(p, "TAG");
        bigButton(p, "🧹 Kasuj tag", RED, v -> confirm("Wyczyścić tag?",
                "Wszystkie dane na następnym zbliżonym tagu zostaną usunięte.", "Tak, wyczyść",
                () -> { pendingPwd = pwd(); arm(Action.ERASE, "Zbliż tag, który chcesz wyczyścić…", otherResult); }));
        bigButton(p, "📋 Kopiuj tag", BLUE, v -> {
            pendingPwd = pwd();
            arm(Action.COPY_READ, "Krok 1/2: zbliż tag ŹRÓDŁOWY (ten, który kopiujesz)…", otherResult);
        });
        bigButton(p, "🔒 Zablokuj tag", RED, v -> confirm("⚠️ Blokada na zawsze",
                "Po zablokowaniu tagu nigdy już nie zmienisz ani nie skasujesz jego zawartości. Na pewno?",
                "Rozumiem, dalej", () -> confirm("Ostatnie potwierdzenie",
                        "Następny zbliżony tag zostanie zablokowany NIEODWRACALNIE.", "ZABLOKUJ",
                        () -> arm(Action.LOCK, "Zbliż tag do ZABLOKOWANIA…", otherResult))));

        section(p, "PAMIĘĆ");
        bigButton(p, "🔍 Czytaj pamięć", GREY, v -> { pendingPwd = pwd(); arm(Action.DUMP, "Zbliż tag i trzymaj go nieruchomo…", otherResult); });
        bigButton(p, "✏️ Edytuj stronę pamięci", GREY, v -> editPageDialog());
        bigButton(p, "🧾 Formatuj pamięć (wyzeruj)", PURPLE, v -> confirm("Wyzerować pamięć?",
                "Wszystkie strony danych (od 4) zostaną wyzerowane, a tag dostanie pustą wiadomość NDEF. Działa z NTAG/Ultralight.",
                "Wyzeruj", () -> { pendingPwd = pwd(); arm(Action.FORMAT_MEM, "Zbliż tag do wyzerowania…", otherResult); }));
        bigButton(p, "📄 Formatuj nowy tag do NDEF", PURPLE, v -> arm(Action.FORMAT, "Zbliż pusty tag do sformatowania…", otherResult));
        bigButton(p, "💽 Zapisz zrzut na inny tag", GREY, v -> {
            if (lastDump == null) { Toast.makeText(this, "Najpierw zrób „Czytaj pamięć” tagu źródłowego.", Toast.LENGTH_LONG).show(); return; }
            confirm("Zapisać zrzut?", "Strony danych z ostatnio odczytanego zrzutu zostaną zapisane na następnym tagu (UID i strony systemowe zostają bez zmian).",
                    "Zapisz", () -> { pendingPwd = pwd(); arm(Action.WRITE_DUMP, "Zbliż tag DOCELOWY…", otherResult); });
        });

        section(p, "HASŁO (NTAG21x / Ultralight EV1)");
        bigButton(p, "🔑 Ustaw hasło", BLUE, v -> {
            String pw = pwd();
            if (pw.length() < 4) { Toast.makeText(this, "Wpisz hasło (min. 4 znaki) w polu na górze.", Toast.LENGTH_LONG).show(); return; }
            new AlertDialog.Builder(this)
                    .setTitle("Ustawić hasło „" + pw + "”?")
                    .setItems(new String[]{"Chroń tylko zapis (czytać może każdy)", "Chroń zapis i odczyt"}, (d, w) -> {
                        pendingPwd = pw;
                        pendingProtectRead = w == 1;
                        arm(Action.SET_PWD, "Zbliż tag, na którym ustawić hasło…", otherResult);
                    })
                    .setNegativeButton("Anuluj", null)
                    .show();
        });
        bigButton(p, "🔓 Usuń hasło", BLUE, v -> {
            String pw = pwd();
            if (pw.isEmpty()) { Toast.makeText(this, "Wpisz obecne hasło tagu w polu na górze.", Toast.LENGTH_LONG).show(); return; }
            pendingPwd = pw;
            arm(Action.REMOVE_PWD, "Zbliż tag, z którego usunąć hasło…", otherResult);
        });

        section(p, "ZAAWANSOWANE KOMENDY NFC");
        label(p, "Wpisz komendy w hex, każdą w osobnej linii (np. 60 = GET_VERSION, 30 04 = odczyt strony 4).");
        advTech = new Spinner(this);
        advTech.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, TECHS));
        p.addView(advTech, fullWidth(4));
        advCommands = edit("np.\n60\n30 00", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        advCommands.setSingleLine(false);
        advCommands.setMinLines(3);
        advCommands.setTypeface(Typeface.MONOSPACE);
        p.addView(advCommands, fullWidth(4));
        bigButton(p, "⚡ Wyślij komendy", GREY, v -> {
            List<byte[]> cmds = new ArrayList<>();
            try {
                for (String line : advCommands.getText().toString().split("\n")) {
                    if (line.trim().isEmpty()) continue;
                    byte[] b = NfcUtil.parseHex(line);
                    if (b.length > 0) cmds.add(b);
                }
            } catch (Exception e) {
                Toast.makeText(this, "Błędny zapis hex: " + e.getMessage(), Toast.LENGTH_LONG).show();
                return;
            }
            if (cmds.isEmpty()) { Toast.makeText(this, "Wpisz co najmniej jedną komendę.", Toast.LENGTH_SHORT).show(); return; }
            String[] techKeys = {"NfcA", "IsoDep", "NfcB", "NfcF", "NfcV"};
            pendingTech = techKeys[advTech.getSelectedItemPosition()];
            pendingCommands = cmds;
            arm(Action.ADVANCED, "Zbliż tag – wyślę " + cmds.size() + " komend(y)…", otherResult);
        });

        section(p, "WYNIK");
        otherResult = result(p);
        otherResult.setTypeface(Typeface.MONOSPACE);
        otherResult.setTextSize(12);
        smallButton(p, "📋 Kopiuj wynik", v -> copyToClipboard(otherResult.getText().toString()));
        smallButton(p, "📤 Udostępnij wynik", v -> share(otherResult.getText().toString()));
        return p;
    }

    private String pwd() { return otherPwd.getText().toString().trim(); }

    private void editPageDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText page = edit("Numer strony (np. 4 albo 0x04)", T_PLAIN);
        EditText data = edit("4 bajty hex, np. 01 02 03 04", T_PLAIN);
        box.addView(page);
        box.addView(data);
        new AlertDialog.Builder(this)
                .setTitle("Edytuj stronę pamięci (NTAG/Ultralight)")
                .setView(box)
                .setPositiveButton("Dalej", (d, w) -> {
                    int pg;
                    byte[] bytes;
                    try {
                        String ps = page.getText().toString().trim().toLowerCase(Locale.ROOT);
                        pg = ps.startsWith("0x") ? Integer.parseInt(ps.substring(2), 16) : Integer.parseInt(ps);
                        bytes = NfcUtil.parseHex(data.getText().toString());
                        if (bytes.length != 4) throw new IllegalArgumentException("strona ma dokładnie 4 bajty");
                    } catch (Exception e) {
                        Toast.makeText(this, "Błędne dane: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (pg < 2) { Toast.makeText(this, "Strony 0–1 (UID) są tylko do odczytu.", Toast.LENGTH_LONG).show(); return; }
                    final int fpg = pg;
                    final byte[] fb = bytes;
                    Runnable go = () -> {
                        pendingPage = fpg;
                        pendingPageData = fb;
                        pendingPwd = pwd();
                        arm(Action.EDIT_PAGE, String.format(Locale.ROOT, "Zbliż tag – zapis strony %02X…", fpg), otherResult);
                    };
                    if (pg <= 3) {
                        confirm("⚠️ Strona systemowa", "Strona " + pg + " zawiera bity blokady / OTP. Ustawionych bitów NIE DA SIĘ cofnąć i możesz trwale zablokować tag. Kontynuować?",
                                "Tak, zapisz", go);
                    } else {
                        go.run();
                    }
                })
                .setNegativeButton("Anuluj", null)
                .show();
    }

    // =====================================================================
    //  Moje tagi
    // =====================================================================

    private View buildSavedPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        label(p, "Zapisane zestawy rekordów. Stuknij, żeby zapisać na tag, edytować, zmienić nazwę lub usunąć.");
        savedBox = new LinearLayout(this);
        savedBox.setOrientation(LinearLayout.VERTICAL);
        p.addView(savedBox);
        savedResult = result(p);
        return p;
    }

    private void refreshSaved() {
        savedBox.removeAllViews();
        List<Store.Saved> list = store.all();
        if (list.isEmpty()) {
            card(savedBox, "Nic tu jeszcze nie ma.\n\nZapisz tag przyciskiem „💾 Zapisz w Moich tagach” w zakładce Czytaj albo zestaw rekordów w zakładce Zapisz.");
            return;
        }
        SimpleDateFormat f = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());
        for (int i = 0; i < list.size(); i++) {
            final int idx = i;
            Store.Saved s = list.get(i);
            int n = 0;
            String first = "";
            try {
                NdefRecord[] r = s.message().getRecords();
                n = r.length;
                first = NfcUtil.shortLabel(r[0]);
            } catch (Exception ignored) {}
            TextView t = card(savedBox, "🏷️ " + s.name + "\n" + n + " rekord(y), " + s.ndef.length + " B · " + f.format(new Date(s.time))
                    + (first.isEmpty() ? "" : "\n" + first));
            t.setTextIsSelectable(false);
            t.setOnClickListener(v -> savedMenu(idx));
        }
    }

    private void savedMenu(int idx) {
        List<Store.Saved> list = store.all();
        if (idx >= list.size()) return;
        Store.Saved s = list.get(idx);
        String[] opts = {"✏️ Zapisz na tag", "📝 Edytuj rekordy", "🔎 Pokaż zawartość", "🏷️ Zmień nazwę", "🗑 Usuń"};
        new AlertDialog.Builder(this)
                .setTitle(s.name)
                .setItems(opts, (d, w) -> {
                    try {
                        NdefMessage m = s.message();
                        switch (w) {
                            case 0:
                                pendingMessage = m;
                                pendingLock = false;
                                pendingPwd = "";
                                arm(Action.WRITE, "Zbliż tag, żeby zapisać „" + s.name + "”…", savedResult);
                                break;
                            case 1: loadIntoWriter(m); break;
                            case 2:
                                new AlertDialog.Builder(this).setTitle(s.name)
                                        .setMessage(NfcUtil.describeMessage(m))
                                        .setPositiveButton("OK", null).show();
                                break;
                            case 3:
                                askName("Nowa nazwa", s.name, n -> { store.rename(idx, n); refreshSaved(); });
                                break;
                            default:
                                confirm("Usunąć „" + s.name + "”?", "Zapisany zestaw zostanie usunięty z telefonu (tag się nie zmieni).",
                                        "Usuń", () -> { store.remove(idx); refreshSaved(); });
                                break;
                        }
                    } catch (Exception e) {
                        Toast.makeText(this, "Uszkodzony wpis: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .show();
    }
}
