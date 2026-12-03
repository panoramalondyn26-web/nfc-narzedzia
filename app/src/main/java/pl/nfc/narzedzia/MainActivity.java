package pl.nfc.narzedzia;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.cardemulation.CardEmulation;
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
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements NfcAdapter.ReaderCallback {

    // ======================================================================
    //  Stan
    // ======================================================================

    private enum Action {
        NONE, WRITE, ERASE, FORMAT, COPY_READ, COPY_WRITE, DUMP, LOCK, EDIT_PAGE, FORMAT_MEM,
        SET_PWD, REMOVE_PWD, ADVANCED, WRITE_DUMP, IMPORT_READ
    }

    private interface Builder { void build(LinearLayout body); }
    private interface Values { void got(String[] v); }
    private interface NameCallback { void done(String name); }

    private static final class Screen {
        final String id, title; final Builder builder;
        Screen(String id, String title, Builder b) { this.id = id; this.title = title; this.builder = b; }
    }

    private static final int PICK_LOGO = 42, EXPORT_PROFILES = 43, IMPORT_PROFILES = 44, EXPORT_BIN = 45, IMPORT_BIN = 46;

    private NfcAdapter nfc;
    private Store store;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile Action action = Action.NONE;

    // Parametry oczekującej akcji
    private NdefMessage pendingMessage;
    private boolean pendingLock;
    private String pendingPwd = "";
    private int pendingPage;
    private byte[] pendingPageData;
    private boolean pendingProtectRead;
    private String pendingTech = "NfcA";
    private List<byte[]> pendingCommands;
    private NdefMessage copyBuffer;
    private byte[] lastDump;

    // Dane robocze
    private final List<NdefRecord> records = new ArrayList<>();
    private final List<Tasks.Task> tasks = new ArrayList<>();
    private boolean optLock = false;
    private String optPwd = "";
    private String toolPwd = "";
    private Card myCard;

    // Ostatni odczyt
    private List<String[]> lastRows = new ArrayList<>();
    private NdefMessage lastMsg;

    // Kolory (jasny / ciemny)
    private boolean dark;
    private int cBg, cSurf, cText, cSub, cLine, cAcc, cAccSoft, cBar;
    private static final int GREEN = 0xFF2E7D32, RED = 0xFFC62828, ORANGE = 0xFFEF6C00, GREY = 0xFF546E7A;

    // Szkielet
    private final List<Screen> stack = new ArrayList<>();
    private TextView barTitle, barBack;
    private LinearLayout body;
    private ScrollView scroll;

    // Okienko skanowania
    private Dialog sheet;
    private TextView sheetIcon, sheetTitle, sheetText;
    private Button sheetBtn;
    private ObjectAnimator pulse;

    // Wizytówka – edytor
    private LinearLayout cardPreview;
    private final List<EditText> cardEdits = new ArrayList<>();
    private Spinner cardColor, cardIcon;
    private CheckBox cardWithVcard, cardInvertLogo;
    private TextView cardSize;

    // Emulacja
    private TextView emuStatus;
    private final Runnable emuTick = new Runnable() {
        @Override public void run() {
            if (emuStatus != null && EmulatorService.isActive()) {
                emuStatus.setText("📲 Telefon działa teraz jak tag NFC.\nPrzyłóż drugi telefon tyłem do tyłu tego telefonu.\n\nOdczytano: "
                        + EmulatorService.readCount + " raz(y)");
                ui.postDelayed(this, 1000);
            }
        }
    };

    // ======================================================================
    //  Cykl życia
    // ======================================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        nfc = NfcAdapter.getDefaultAdapter(this);
        store = new Store(this);
        myCard = Card.load(this);
        setupColors();
        buildShell();
        go("home", "NFC Narzędzia", this::buildHome);
        handleIntent(getIntent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateReader();
        if (current() != null && "home".equals(current().id)) rebuild();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (nfc != null) {
            try { nfc.disableReaderMode(this); } catch (Exception ignored) {}
            try { CardEmulation.getInstance(nfc).unsetPreferredService(this); } catch (Exception ignored) {}
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    @Override
    public void onBackPressed() {
        if (stack.size() > 1) back();
        else super.onBackPressed();
    }

    private void updateReader() {
        if (nfc == null) return;
        boolean emu = current() != null && "emu".equals(current().id);
        try {
            if (emu) {
                nfc.disableReaderMode(this);
                CardEmulation.getInstance(nfc).setPreferredService(this, new ComponentName(this, EmulatorService.class));
            } else {
                Bundle opts = new Bundle();
                opts.putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250);
                nfc.enableReaderMode(this, this,
                        NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B | NfcAdapter.FLAG_READER_NFC_F
                                | NfcAdapter.FLAG_READER_NFC_V | NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS, opts);
            }
        } catch (Exception ignored) {}
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        if (NfcAdapter.ACTION_NDEF_DISCOVERED.equals(intent.getAction())) {
            Parcelable[] raw = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES);
            if (raw != null && raw.length > 0) {
                NdefMessage m = (NdefMessage) raw[0];
                Tag tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
                String uid = tag != null ? NfcUtil.hex(tag.getId()) : "";
                lastMsg = m;
                lastRows = new ArrayList<>();
                if (!uid.isEmpty()) lastRows.add(new String[]{"🔢", "Numer seryjny (UID)", uid});
                store.addHistory(uid, "", summary(m), m);
                List<Tasks.Task> ts = Tasks.find(m);
                if (ts != null && !ts.isEmpty()) {
                    Tasks.runAll(this, ts, log -> {
                        toast("⚡ Wykonano zadania z tagu");
                        showResult("Wykonane zadania", log);
                    });
                    return;
                }
                openReadResult();
                return;
            }
        }
        Tag tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
        if (tag != null) new Thread(() -> onTagDiscovered(tag)).start();
    }

    // ======================================================================
    //  Kolory i szkielet
    // ======================================================================

    private void setupColors() {
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            cBg = 0xFF121212; cSurf = 0xFF1E1E1E; cText = 0xFFEDEDED; cSub = 0xFFA0A0A0; cLine = 0xFF2C2C2C;
            cAcc = 0xFF64B5F6; cAccSoft = 0xFF1A2A3A; cBar = 0xFF1E1E1E;
        } else {
            cBg = 0xFFF4F6FA; cSurf = 0xFFFFFFFF; cText = 0xFF1B1F24; cSub = 0xFF6B7280; cLine = 0xFFE5E7EB;
            cAcc = 0xFF1565C0; cAccSoft = 0xFFE3F0FD; cBar = 0xFF1565C0;
        }
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private void ripple(View v) {
        if (Build.VERSION.SDK_INT >= 23) {
            TypedValue tv = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
            v.setForeground(getDrawable(tv.resourceId));
        }
        v.setClickable(true);
    }

    private void buildShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(cBar);
        bar.setPadding(dp(6), dp(10), dp(16), dp(10));
        barBack = new TextView(this);
        barBack.setText("←");
        barBack.setTextSize(24);
        barBack.setTextColor(Color.WHITE);
        barBack.setGravity(Gravity.CENTER);
        barBack.setOnClickListener(v -> back());
        ripple(barBack);
        bar.addView(barBack, new LinearLayout.LayoutParams(dp(48), dp(48)));
        barTitle = new TextView(this);
        barTitle.setTextColor(Color.WHITE);
        barTitle.setTextSize(20);
        barTitle.setTypeface(Typeface.DEFAULT_BOLD);
        barTitle.setSingleLine(true);
        barTitle.setPadding(dp(8), 0, 0, 0);
        bar.addView(barTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(bar);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(12), dp(16), dp(40));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    private Screen current() { return stack.isEmpty() ? null : stack.get(stack.size() - 1); }

    private void go(String id, String title, Builder b) {
        stack.add(new Screen(id, title, b));
        render();
    }

    private void replace(String id, String title, Builder b) {
        if (!stack.isEmpty()) stack.remove(stack.size() - 1);
        go(id, title, b);
    }

    private void back() {
        if (stack.size() <= 1) return;
        Screen leaving = stack.remove(stack.size() - 1);
        if ("emu".equals(leaving.id)) stopEmulation();
        render();
    }

    private void backTo(String id) {
        while (stack.size() > 1 && !id.equals(current().id)) {
            Screen leaving = stack.remove(stack.size() - 1);
            if ("emu".equals(leaving.id)) stopEmulation();
        }
        render();
    }

    private void rebuild() {
        int y = scroll.getScrollY();
        render();
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void render() {
        Screen s = current();
        barTitle.setText(s.title);
        barBack.setVisibility(stack.size() > 1 ? View.VISIBLE : View.GONE);
        body.removeAllViews();
        cardPreview = null;
        emuStatus = null;
        s.builder.build(body);
        scroll.scrollTo(0, 0);
        updateReader();
    }

    // ======================================================================
    //  Elementy interfejsu
    // ======================================================================

    private LinearLayout.LayoutParams mw(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private TextView text(LinearLayout p, String t, int sizeSp, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sizeSp);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        p.addView(v, mw(6));
        return v;
    }

    private TextView section(LinearLayout p, String t) {
        TextView v = new TextView(this);
        v.setText(t.toUpperCase(Locale.ROOT));
        v.setTextSize(12);
        v.setLetterSpacing(0.08f);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(cAcc);
        p.addView(v, mw(22));
        return v;
    }

    private TextView hint(LinearLayout p, String t) {
        return text(p, t, 14, cSub, false);
    }

    private LinearLayout cardBox(LinearLayout p) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(cSurf, 14));
        c.setElevation(dp(1));
        p.addView(c, mw(10));
        return c;
    }

    private TextView emojiBadge(String emoji, int bg, int sizeDp) {
        TextView e = new TextView(this);
        e.setText(emoji);
        e.setTextSize(sizeDp / 2.2f);
        e.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(bg);
        e.setBackground(g);
        return e;
    }

    /** Wiersz listy: ikona, tytuł, opis, strzałka. */
    private LinearLayout row(LinearLayout parent, String emoji, String title, String sub, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(12), dp(12), dp(12));
        r.addView(emojiBadge(emoji, cAccSoft, 44), new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(14), 0, dp(8), 0);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTextColor(cText);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextSize(13);
            s.setTextColor(cSub);
            texts.addView(s);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (click != null) {
            TextView ch = new TextView(this);
            ch.setText("›");
            ch.setTextSize(24);
            ch.setTextColor(cSub);
            r.addView(ch);
            r.setOnClickListener(click);
            ripple(r);
        }
        parent.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return r;
    }

    private void divider(LinearLayout p) {
        View d = new View(this);
        d.setBackgroundColor(cLine);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.leftMargin = dp(72);
        p.addView(d, lp);
    }

    private void infoRow(LinearLayout p, String emoji, String label, String value) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(10), dp(14), dp(10));
        r.addView(emojiBadge(emoji, cAccSoft, 40), new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(14), 0, 0, 0);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(13);
        l.setTextColor(cSub);
        texts.addView(l);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(16);
        v.setTextColor(cText);
        v.setTextIsSelectable(true);
        texts.addView(v);
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        p.addView(r);
    }

    private Button button(LinearLayout p, String t, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(rounded(color, 14));
        b.setOnClickListener(l);
        b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        lp.topMargin = dp(12);
        p.addView(b, lp);
        return b;
    }

    private Button softButton(LinearLayout p, String t, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(cAcc);
        b.setBackground(rounded(cAccSoft, 14));
        b.setOnClickListener(l);
        b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        lp.topMargin = dp(8);
        p.addView(b, lp);
        return b;
    }

    private EditText edit(String hint, int input) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(input);
        e.setTextColor(cText);
        e.setHintTextColor(cSub);
        if ((input & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0) {
            e.setSingleLine(false);
            e.setMinLines(2);
        }
        return e;
    }

    private Spinner spinner(String[] items) {
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items));
        return s;
    }

    private LinearLayout collapsible(LinearLayout p, String title, boolean open) {
        LinearLayout box = cardBox(p);
        TextView head = new TextView(this);
        head.setText((open ? "▾  " : "▸  ") + title);
        head.setTextSize(16);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(cText);
        head.setPadding(dp(16), dp(14), dp(16), dp(14));
        ripple(head);
        box.addView(head);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(4), 0, dp(4), dp(8));
        content.setVisibility(open ? View.VISIBLE : View.GONE);
        box.addView(content);
        head.setOnClickListener(v -> {
            boolean show = content.getVisibility() != View.VISIBLE;
            content.setVisibility(show ? View.VISIBLE : View.GONE);
            head.setText((show ? "▾  " : "▸  ") + title);
        });
        return content;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private void copyToClipboard(String s) {
        if (s == null || s.isEmpty()) { toast("Brak danych do skopiowania."); return; }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("NFC", s));
        toast("Skopiowano do schowka");
    }

    private void share(String s) {
        if (s == null || s.isEmpty()) { toast("Brak danych do udostępnienia."); return; }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, s);
        startActivity(Intent.createChooser(i, "Udostępnij"));
    }

    private void confirm(String title, String msg, String yes, Runnable r) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton(yes, (d, w) -> r.run())
                .setNegativeButton("Anuluj", null)
                .show();
    }

    private void askName(String title, String initial, NameCallback cb) {
        EditText e = edit("Nazwa", Field.TEXT);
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

    private void vibrate(boolean success) {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(success ? VibrationEffect.createOneShot(70, VibrationEffect.DEFAULT_AMPLITUDE)
                        : VibrationEffect.createWaveform(new long[]{0, 120, 80, 120}, -1));
            } else {
                v.vibrate(success ? 70 : 300);
            }
        } catch (Exception ignored) {}
    }

    private TextWatcher watcher(Runnable r) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { r.run(); }
        };
    }

    // ======================================================================
    //  Okienko skanowania (z dołu ekranu)
    // ======================================================================

    private void buildSheet() {
        sheet = new Dialog(this);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(24), dp(14), dp(24), dp(28));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cSurf);
        float r = dp(26);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        c.setBackground(bg);

        View grip = new View(this);
        grip.setBackground(rounded(cLine, 3));
        c.addView(grip, new LinearLayout.LayoutParams(dp(40), dp(5)));

        sheetTitle = new TextView(this);
        sheetTitle.setTextSize(22);
        sheetTitle.setTypeface(Typeface.DEFAULT_BOLD);
        sheetTitle.setTextColor(cText);
        sheetTitle.setGravity(Gravity.CENTER);
        c.addView(sheetTitle, mw(16));

        sheetIcon = new TextView(this);
        sheetIcon.setTextSize(60);
        sheetIcon.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(cAccSoft);
        sheetIcon.setBackground(circle);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(130), dp(130));
        ip.topMargin = dp(18);
        c.addView(sheetIcon, ip);

        sheetText = new TextView(this);
        sheetText.setTextSize(16);
        sheetText.setTextColor(cSub);
        sheetText.setGravity(Gravity.CENTER);
        c.addView(sheetText, mw(18));

        sheetBtn = new Button(this);
        sheetBtn.setText("Anuluj");
        sheetBtn.setAllCaps(false);
        sheetBtn.setTextSize(16);
        sheetBtn.setTextColor(Color.WHITE);
        sheetBtn.setBackground(rounded(cAcc, 26));
        sheetBtn.setStateListAnimator(null);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        bp.topMargin = dp(22);
        c.addView(sheetBtn, bp);
        sheetBtn.setOnClickListener(v -> sheet.cancel());

        sheet.setContentView(c);
        sheet.setOnCancelListener(d -> action = Action.NONE);
        sheet.setOnDismissListener(d -> { if (pulse != null) pulse.cancel(); });
        Window w = sheet.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        pulse = ObjectAnimator.ofFloat(sheetIcon, "scaleX", 1f, 1.12f);
        pulse.setDuration(700);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.addUpdateListener(a -> sheetIcon.setScaleY((Float) a.getAnimatedValue()));
    }

    private void arm(Action a, String text) {
        if (nfc == null) { toast("Ten telefon nie ma NFC."); return; }
        if (!nfc.isEnabled()) { toast("Najpierw włącz NFC."); openNfcSettings(); return; }
        if (sheet == null) buildSheet();
        action = a;
        sheetTitle.setText("Gotowy do skanowania");
        sheetIcon.setText("📲");
        sheetText.setTextColor(cSub);
        sheetText.setText(text);
        sheetBtn.setText("Anuluj");
        sheetBtn.setBackground(rounded(cAcc, 26));
        sheet.show();
        Window w = sheet.getWindow();
        if (w != null) w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pulse.start();
    }

    private void sheetStep(String text) {
        if (sheet == null || !sheet.isShowing()) return;
        sheetIcon.setText("📲");
        sheetText.setTextColor(GREEN);
        sheetText.setText(text);
    }

    private void sheetSuccess(String msg, boolean close) {
        vibrate(true);
        if (sheet == null || !sheet.isShowing()) { toast(msg.split("\n")[0]); return; }
        sheetIcon.setText("✅");
        sheetTitle.setText("Gotowe");
        sheetText.setTextColor(GREEN);
        sheetText.setText(msg);
        if (close) {
            pulse.cancel();
            sheetIcon.setScaleX(1f);
            sheetIcon.setScaleY(1f);
            sheetBtn.setText("OK");
            ui.postDelayed(() -> { if (sheet != null && sheet.isShowing() && action == Action.NONE) sheet.dismiss(); }, 1800);
        }
    }

    private void sheetError(String msg) {
        vibrate(false);
        if (sheet == null || !sheet.isShowing()) { toast(msg.split("\n")[0]); return; }
        pulse.cancel();
        sheetIcon.setScaleX(1f);
        sheetIcon.setScaleY(1f);
        sheetIcon.setText("⚠️");
        sheetTitle.setText("Nie udało się");
        sheetText.setTextColor(RED);
        sheetText.setText(msg + "\n\nMożesz przyłożyć tag jeszcze raz.");
        sheetBtn.setText("Zamknij");
        sheetBtn.setBackground(rounded(GREY, 26));
    }

    private void closeSheet() {
        if (sheet != null && sheet.isShowing()) sheet.dismiss();
    }

    private void openNfcSettings() {
        try { startActivity(new Intent(Settings.ACTION_NFC_SETTINGS)); }
        catch (Exception e) { startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)); }
    }

    // ======================================================================
    //  Obsługa tagu (wątek w tle)
    // ======================================================================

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
                case LOCK: lockTag(tag); ok("🔒 Tag zablokowany na stałe. Od teraz można go tylko czytać."); break;
                case EDIT_PAGE: doEditPage(tag); break;
                case FORMAT_MEM: doFormatMemory(tag); break;
                case SET_PWD: doSetPassword(tag); break;
                case REMOVE_PWD: doRemovePassword(tag); break;
                case ADVANCED: doAdvanced(tag); break;
                case WRITE_DUMP: doWriteDump(tag); break;
                case IMPORT_READ: doImportRead(tag); break;
                default: doRead(tag);
            }
        } catch (NfcUtil.UserError e) {
            fail(e.getMessage());
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            fail("Błąd komunikacji z tagiem (" + msg + ").\nTrzymaj tag nieruchomo przy telefonie."
                    + (a != Action.NONE ? "\nJeśli tag ma hasło, wpisz je w opcjach." : ""));
        }
    }

    private void ok(String message) { ok(message, Action.NONE); }

    private void ok(String message, Action next) {
        action = next;
        ui.post(() -> sheetSuccess(message, next == Action.NONE));
    }

    private void fail(String message) {
        ui.post(() -> {
            if (action == Action.NONE) { vibrate(false); toast("❌ " + message.split("\n")[0]); }
            else sheetError(message);
        });
    }

    private static void close(TagTechnology t) {
        try { if (t != null) t.close(); } catch (Exception ignored) {}
    }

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

    private static String standard(Tag tag) {
        List<String> t = Arrays.asList(tag.getTechList());
        String s;
        if (t.contains(NfcA.class.getName())) s = "ISO 14443-3A";
        else if (t.contains(NfcB.class.getName())) s = "ISO 14443-3B";
        else if (t.contains(NfcF.class.getName())) s = "JIS 6319-4 (FeliCa)";
        else if (t.contains(NfcV.class.getName())) s = "ISO 15693 (NFC-V)";
        else s = "nieznany";
        if (t.contains(IsoDep.class.getName())) s += " / ISO 14443-4";
        return s;
    }

    private void doRead(Tag tag) throws Exception {
        List<String[]> rows = new ArrayList<>();
        String uid = NfcUtil.hex(tag.getId());
        String chipName = "";
        Type2.Chip chip = null;
        Boolean prot = null;
        if (Type2.isType2(tag)) {
            NfcA a = NfcA.get(tag);
            try {
                a.connect();
                chip = Type2.identify(a);
                prot = Type2.isProtected(a, chip);
                chipName = chip.name;
            } catch (Exception ignored) {
            } finally { close(a); }
        }
        MifareClassic mc = null;
        try { mc = MifareClassic.get(tag); } catch (Exception ignored) {}
        if (mc != null && chipName.isEmpty()) chipName = "NXP – MIFARE Classic " + (mc.getSize() / 1024) + "K";
        if (chipName.isEmpty() && IsoDep.get(tag) != null) chipName = "Karta procesorowa (np. płatnicza, legitymacja)";

        rows.add(new String[]{"🏷️", "Typ tagu", standard(tag) + (chipName.isEmpty() ? "" : "\n" + chipName)});
        StringBuilder techs = new StringBuilder();
        for (String t : tag.getTechList()) {
            if (techs.length() > 0) techs.append(", ");
            techs.append(t.substring(t.lastIndexOf('.') + 1));
        }
        rows.add(new String[]{"ℹ️", "Dostępne technologie", techs.toString()});
        rows.add(new String[]{"🔢", "Numer seryjny (UID)", uid});
        NfcA nfcA = NfcA.get(tag);
        if (nfcA != null) {
            rows.add(new String[]{"🅰️", "ATQA", "0x" + NfcUtil.hex(nfcA.getAtqa()).replace(":", "")});
            rows.add(new String[]{"🔣", "SAK", String.format(Locale.ROOT, "0x%02X", nfcA.getSak())});
        }
        if (chip != null) {
            rows.add(new String[]{"🔑", "Chroniony hasłem", prot == null ? "Nie wiadomo" : prot ? "Tak" : "Nie"});
            rows.add(new String[]{"🧠", "Pamięć", (chip.totalPages * 4) + " B : " + chip.totalPages + " stron (po 4 B)"});
        } else if (mc != null) {
            rows.add(new String[]{"🧠", "Pamięć", mc.getSize() + " B : " + mc.getSectorCount() + " sektorów, " + mc.getBlockCount() + " bloków"});
        }

        NdefMessage msg = null;
        Ndef ndef = Ndef.get(tag);
        if (ndef != null) {
            ndef.connect();
            try {
                msg = ndef.getNdefMessage();
                int used = msg == null ? 0 : msg.toByteArray().length;
                int max = ndef.getMaxSize();
                rows.add(new String[]{"📄", "Format danych", NfcUtil.ndefType(ndef.getType())});
                rows.add(new String[]{"📊", "Rozmiar", used + " / " + max + " B (" + (max > 0 ? used * 100 / max : 0) + "%)"});
                rows.add(new String[]{"✏️", "Zapisywalny", ndef.isWritable() ? "Tak" : "Nie (zablokowany)"});
                rows.add(new String[]{"🔐", "Można zablokować na stałe", ndef.canMakeReadOnly() ? "Tak" : "Nie"});
            } finally { close(ndef); }
        } else if (NdefFormatable.get(tag) != null) {
            rows.add(new String[]{"📄", "Format danych", "Niesformatowany (pusty) – przygotuj go w Narzędziach"});
        } else {
            rows.add(new String[]{"📄", "Format danych", "Brak NDEF – na tym tagu nie zapiszesz tekstu ani linku"});
        }

        final NdefMessage fMsg = msg;
        final String fChip = chipName;
        ui.post(() -> {
            lastRows = rows;
            lastMsg = fMsg;
            store.addHistory(uid, fChip, summary(fMsg), fMsg);
            vibrate(true);
            openReadResult();
        });
    }

    private String summary(NdefMessage m) {
        if (m == null) return "Pusty tag";
        NdefRecord[] r = m.getRecords();
        if (r.length == 0 || (r.length == 1 && r[0].getTnf() == NdefRecord.TNF_EMPTY)) return "Pusty tag";
        Card c = Card.find(m);
        if (c != null) return "🪪 Wizytówka: " + c.name;
        List<Tasks.Task> ts = Tasks.find(m);
        if (ts != null) return "⚡ Zadania: " + ts.size();
        return NfcUtil.shortLabel(r[0]) + (r.length > 1 ? "  (+" + (r.length - 1) + ")" : "");
    }

    private void doImportRead(Tag tag) throws Exception {
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) throw new NfcUtil.UserError("Ten tag nie zawiera danych NDEF.");
        ndef.connect();
        NdefMessage m;
        try { m = ndef.getNdefMessage(); } finally { close(ndef); }
        if (m == null) throw new NfcUtil.UserError("Tag jest pusty.");
        List<NdefRecord> got = new ArrayList<>();
        for (NdefRecord r : m.getRecords()) if (r.getTnf() != NdefRecord.TNF_EMPTY) got.add(r);
        ok("📥 Dodano " + got.size() + " rekord(y) z tagu do listy.");
        ui.post(() -> { records.addAll(got); rebuild(); });
    }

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
                    throw new NfcUtil.UserError("Za dużo danych: " + size + " B, a ten tag mieści " + ndef.getMaxSize() + " B.\nUżyj większego tagu (np. NTAG216).");
                ndef.writeNdefMessage(msg);
            } finally { close(ndef); }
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
        } finally { close(ndef); }
    }

    private void doWrite(Tag tag) throws Exception {
        writeMessage(tag, pendingMessage, pendingPwd);
        String msg = "Zapisano " + pendingMessage.toByteArray().length + " B.";
        if (pendingLock) {
            lockTag(tag);
            msg += "\n🔒 Tag zablokowany na stałe.";
        }
        ok(msg);
    }

    private void doErase(Tag tag) throws Exception {
        if (pendingPwd.isEmpty() && Ndef.get(tag) == null && NdefFormatable.get(tag) != null) {
            ok("Tag jest już pusty.");
            return;
        }
        writeMessage(tag, NfcUtil.emptyMessage(), pendingPwd);
        ok("🧹 Tag wyczyszczony.");
    }

    private void doFormat(Tag tag) throws Exception {
        NdefFormatable f = NdefFormatable.get(tag);
        if (f == null) {
            if (Ndef.get(tag) != null) { ok("Tag jest już sformatowany – możesz na nim zapisywać."); return; }
            throw new NfcUtil.UserError("Tego tagu nie da się sformatować do NDEF.");
        }
        f.connect();
        try { f.format(NfcUtil.emptyMessage()); } finally { close(f); }
        ok("Tag sformatowany – możesz na nim zapisywać.");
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
        ui.post(() -> {
            vibrate(true);
            sheetStep("📋 Skopiowano " + m.toByteArray().length + " B.\n\nKrok 2/2: zabierz ten tag i przyłóż tag DOCELOWY.");
        });
    }

    private void doCopyWrite(Tag tag) throws Exception {
        writeMessage(tag, copyBuffer, pendingPwd);
        ok("Skopiowano!\nPrzyłóż kolejny tag, żeby zrobić następną kopię, albo naciśnij Zakończ.", Action.COPY_WRITE);
        ui.post(() -> { if (sheetBtn != null) sheetBtn.setText("Zakończ"); });
    }

    private void doDump(Tag tag) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("UID: ").append(NfcUtil.hex(tag.getId())).append("\n");
        byte[] dumpBytes;
        MifareClassic mc = null;
        try { mc = MifareClassic.get(tag); } catch (Exception ignored) {}
        if (Type2.isType2(tag)) {
            Type2.Chip[] c = new Type2.Chip[1];
            NfcA a = openType2(tag, pendingPwd, c);
            try { dumpBytes = Type2.dump(a, c[0]); } finally { close(a); }
            sb.append("Układ: ").append(c[0].name).append("\n\n");
            int pagesRead = dumpBytes.length / 4;
            for (int p = 0; p < pagesRead; p++) {
                byte[] d = Arrays.copyOfRange(dumpBytes, p * 4, p * 4 + 4);
                sb.append(String.format(Locale.ROOT, "%02X  ", p)).append(NfcUtil.hexCompact(d, 4))
                  .append("  ").append(ascii(d)).append("  ").append(Type2.pageRole(c[0], p)).append('\n');
            }
            sb.append("\nOdczytano ").append(pagesRead).append(" z ").append(c[0].totalPages).append(" stron");
            if (pagesRead < c[0].totalPages) sb.append(" (reszta chroniona hasłem)");
            sb.append('.');
        } else if (mc != null) {
            mc.connect();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            try {
                byte[][] keys = {MifareClassic.KEY_DEFAULT, MifareClassic.KEY_NFC_FORUM, MifareClassic.KEY_MIFARE_APPLICATION_DIRECTORY};
                int okSectors = 0;
                sb.append("MIFARE Classic, sektorów: ").append(mc.getSectorCount()).append("\n\n");
                for (int s = 0; s < mc.getSectorCount(); s++) {
                    boolean auth = false;
                    for (byte[] k : keys) {
                        if (mc.authenticateSectorWithKeyA(s, k) || mc.authenticateSectorWithKeyB(s, k)) { auth = true; break; }
                    }
                    sb.append("Sektor ").append(s).append(auth ? "" : "  🔒 (nieznany klucz)").append('\n');
                    int first = mc.sectorToBlock(s);
                    for (int b = 0; b < mc.getBlockCountInSector(s); b++) {
                        byte[] d = auth ? mc.readBlock(first + b) : new byte[16];
                        all.write(d, 0, d.length);
                        if (auth) sb.append(String.format(Locale.ROOT, "  %3d: ", first + b)).append(NfcUtil.hexCompact(d, 16)).append('\n');
                    }
                    if (auth) okSectors++;
                }
                sb.append("\nOdczytano ").append(okSectors).append("/").append(mc.getSectorCount()).append(" sektorów (domyślnymi kluczami).");
            } finally { close(mc); }
            dumpBytes = all.toByteArray();
        } else {
            throw new NfcUtil.UserError("Odczyt pamięci działa dla tagów NTAG / MIFARE Ultralight / MIFARE Classic.");
        }
        final byte[] fDump = dumpBytes;
        final String res = sb.toString();
        action = Action.NONE;
        ui.post(() -> {
            lastDump = fDump;
            vibrate(true);
            closeSheet();
            showResult("Pamięć tagu", res);
        });
    }

    private void doEditPage(Tag tag) throws Exception {
        Type2.Chip[] c = new Type2.Chip[1];
        NfcA a = openType2(tag, pendingPwd, c);
        try {
            if (pendingPage >= c[0].totalPages)
                throw new NfcUtil.UserError("Ten układ ma tylko " + c[0].totalPages + " stron (0–" + (c[0].totalPages - 1) + ").");
            Type2.writePage(a, pendingPage, pendingPageData);
            byte[] check = Type2.readPage(a, pendingPage);
            ok(String.format(Locale.ROOT, "Zapisano stronę %02X: %s\nOdczyt kontrolny: %s",
                    pendingPage, NfcUtil.hexCompact(pendingPageData, 4), NfcUtil.hexCompact(check, 4)));
        } finally { close(a); }
    }

    private void doFormatMemory(Tag tag) throws Exception {
        Type2.Chip[] c = new Type2.Chip[1];
        NfcA a = openType2(tag, pendingPwd, c);
        try { Type2.formatMemory(a, c[0]); } finally { close(a); }
        ok("Pamięć wyzerowana (" + c[0].userBytes() + " B).");
    }

    private void doSetPassword(Tag tag) throws Exception {
        Type2.Chip[] c = new Type2.Chip[1];
        NfcA a = openType2(tag, null, c);
        try { Type2.setPassword(a, c[0], Type2.passwordBytes(pendingPwd), pendingProtectRead); } finally { close(a); }
        ok("🔑 Hasło ustawione.\n" + (pendingProtectRead ? "Bez hasła nie da się czytać ani zapisywać." : "Czytać może każdy, zapis wymaga hasła.")
                + "\nZapamiętaj hasło!");
    }

    private void doRemovePassword(Tag tag) throws Exception {
        Type2.Chip[] c = new Type2.Chip[1];
        NfcA a = openType2(tag, null, c);
        try { Type2.removePassword(a, c[0], Type2.passwordBytes(pendingPwd)); } finally { close(a); }
        ok("🔓 Hasło usunięte.");
    }

    private void doWriteDump(Tag tag) throws Exception {
        Type2.Chip[] c = new Type2.Chip[1];
        NfcA a = openType2(tag, pendingPwd, c);
        int n;
        try { n = Type2.writeUserPagesFromDump(a, c[0], lastDump); } finally { close(a); }
        ok("Zapisano " + n + " stron danych ze zrzutu.");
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
        StringBuilder sb = new StringBuilder("Technologia: " + pendingTech + "\nUID: " + NfcUtil.hex(tag.getId()) + "\n\n");
        t.connect();
        try {
            for (byte[] cmd : pendingCommands) {
                sb.append("→ ").append(NfcUtil.hexCompact(cmd, 64)).append('\n');
                try {
                    byte[] r = tx(t, cmd);
                    sb.append("← ").append(r.length == 0 ? "(pusta odpowiedź)" : NfcUtil.hexCompact(r, 256)).append("\n\n");
                } catch (IOException e) {
                    sb.append("✖ brak odpowiedzi: ").append(e.getMessage()).append("\n\n");
                }
            }
        } finally { close(t); }
        final String res = sb.toString();
        action = Action.NONE;
        ui.post(() -> {
            vibrate(true);
            closeSheet();
            showResult("Odpowiedzi tagu", res);
        });
    }

    private static String ascii(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(x >= 32 && x < 127 ? (char) x : '.');
        return sb.toString();
    }

    // ======================================================================
    //  Ekran główny
    // ======================================================================

    private void buildHome(LinearLayout b) {
        TextView status = new TextView(this);
        status.setTextSize(14);
        status.setPadding(dp(16), dp(12), dp(16), dp(12));
        status.setGravity(Gravity.CENTER);
        if (nfc == null) {
            status.setText("❌ Ten telefon nie ma NFC");
            status.setTextColor(RED);
            status.setBackground(rounded(dark ? 0xFF3A1A1A : 0xFFFDECEA, 24));
        } else if (!nfc.isEnabled()) {
            status.setText("⚠️ NFC jest wyłączone – stuknij, żeby włączyć");
            status.setTextColor(ORANGE);
            status.setBackground(rounded(dark ? 0xFF3A2A12 : 0xFFFFF3E0, 24));
            status.setOnClickListener(v -> openNfcSettings());
        } else {
            status.setText("📡  Czytnik gotowy – przyłóż tag, żeby go odczytać");
            status.setTextColor(dark ? 0xFF81C784 : GREEN);
            status.setBackground(rounded(dark ? 0xFF16301A : 0xFFE8F5E9, 24));
        }
        b.addView(status, mw(4));

        LinearLayout big = new LinearLayout(this);
        big.setOrientation(LinearLayout.HORIZONTAL);
        big.setGravity(Gravity.CENTER_VERTICAL);
        big.setPadding(dp(18), dp(20), dp(18), dp(20));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF1565C0, 0xFF6A1B9A});
        g.setCornerRadius(dp(20));
        big.setBackground(g);
        TextView be = new TextView(this);
        be.setText("🪪");
        be.setTextSize(44);
        big.addView(be);
        LinearLayout bt = new LinearLayout(this);
        bt.setOrientation(LinearLayout.VERTICAL);
        bt.setPadding(dp(16), 0, 0, 0);
        TextView t1 = new TextView(this);
        t1.setText("Moja wizytówka");
        t1.setTextSize(21);
        t1.setTypeface(Typeface.DEFAULT_BOLD);
        t1.setTextColor(Color.WHITE);
        bt.addView(t1);
        TextView t2 = new TextView(this);
        t2.setText(myCard.name.isEmpty() ? "Stwórz wizytówkę z logo – działa bez internetu"
                : myCard.name + (myCard.title.isEmpty() ? "" : " · " + myCard.title));
        t2.setTextSize(14);
        t2.setTextColor(0xDDFFFFFF);
        bt.addView(t2);
        big.addView(bt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        big.setOnClickListener(v -> go("card", "Moja wizytówka", this::buildCard));
        ripple(big);
        b.addView(big, mw(16));

        String[][] tiles = {
                {"📖", "Czytaj", "Co jest na tagu"},
                {"✏️", "Zapisz", "Link, tekst, Wi-Fi…"},
                {"⚡", "Zadania", "Tag uruchamia akcje"},
                {"🛠️", "Narzędzia", "Kopiuj, kasuj, hasło"},
                {"💾", "Moje tagi", "Zapisane profile"},
                {"🕘", "Historia", "Ostatnie odczyty"},
                {"📲", "Emulacja", "Telefon jako tag"},
                {"❓", "Pomoc", "Jak to działa"}};
        Runnable[] actions = {
                () -> go("read", "Czytaj", this::buildReadIntro),
                () -> go("write", "Zapisz", this::buildWrite),
                () -> go("tasks", "Zadania", this::buildTasks),
                () -> go("tools", "Narzędzia", this::buildTools),
                () -> go("saved", "Moje tagi", this::buildSaved),
                () -> go("history", "Historia", this::buildHistory),
                () -> go("emusel", "Emulacja tagu", this::buildEmulationChoice),
                () -> go("help", "Pomoc", this::buildHelp)};
        for (int i = 0; i < tiles.length; i += 2) {
            LinearLayout r = new LinearLayout(this);
            for (int k = 0; k < 2; k++) {
                final int idx = i + k;
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setPadding(dp(16), dp(16), dp(12), dp(16));
                tile.setBackground(rounded(cSurf, 18));
                tile.setElevation(dp(1));
                tile.addView(emojiBadge(tiles[idx][0], cAccSoft, 48), new LinearLayout.LayoutParams(dp(48), dp(48)));
                TextView tt = new TextView(this);
                tt.setText(tiles[idx][1]);
                tt.setTextSize(17);
                tt.setTypeface(Typeface.DEFAULT_BOLD);
                tt.setTextColor(cText);
                tile.addView(tt, mw(10));
                TextView ts = new TextView(this);
                ts.setText(tiles[idx][2]);
                ts.setTextSize(13);
                ts.setTextColor(cSub);
                tile.addView(ts);
                tile.setOnClickListener(v -> actions[idx].run());
                ripple(tile);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
                if (k == 0) tl.rightMargin = dp(6); else tl.leftMargin = dp(6);
                r.addView(tile, tl);
            }
            b.addView(r, mw(12));
        }
    }

    // ======================================================================
    //  Czytaj
    // ======================================================================

    private void buildReadIntro(LinearLayout b) {
        LinearLayout box = cardBox(b);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(20), dp(30), dp(20), dp(30));
        TextView e = emojiBadge("📲", cAccSoft, 120);
        box.addView(e, new LinearLayout.LayoutParams(dp(120), dp(120)));
        TextView t = text(box, "Przyłóż tag do tyłu telefonu", 20, cText, true);
        t.setGravity(Gravity.CENTER);
        TextView s = text(box, "Czytnik działa na każdym ekranie aplikacji – szczegóły tagu pokażą się same.", 14, cSub, false);
        s.setGravity(Gravity.CENTER);
        ObjectAnimator a = ObjectAnimator.ofFloat(e, "translationY", 0f, -dp(10));
        a.setDuration(800);
        a.setRepeatMode(ValueAnimator.REVERSE);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.start();
        if (lastMsg != null || !lastRows.isEmpty()) softButton(b, "Pokaż ostatni odczyt", v -> openReadResult());
    }

    private void openReadResult() {
        Screen c = current();
        if (c != null && ("readres".equals(c.id) || "read".equals(c.id))) replace("readres", "Odczytany tag", this::buildReadResult);
        else go("readres", "Odczytany tag", this::buildReadResult);
    }

    private void buildReadResult(LinearLayout b) {
        NdefMessage m = lastMsg;
        Card card = Card.find(m);
        if (card != null) {
            section(b, "Wizytówka");
            b.addView(card.render(this, true), mw(10));
        }
        List<Tasks.Task> ts = Tasks.find(m);
        if (ts != null) {
            section(b, "Zadania na tagu");
            LinearLayout box = cardBox(b);
            for (int i = 0; i < ts.size(); i++) {
                if (i > 0) divider(box);
                Tasks.Task t = ts.get(i);
                Tasks.Type ty = t.type();
                row(box, ty != null ? ty.emoji : "❔", ty != null ? ty.name : t.id, t.label(), null);
            }
            button(b, "▶️ Wykonaj zadania", GREEN, v -> Tasks.runAll(this, ts, log -> showResult("Wykonane zadania", log)));
            softButton(b, "✏️ Edytuj te zadania", v -> {
                tasks.clear();
                tasks.addAll(ts);
                go("tasks", "Zadania", this::buildTasks);
            });
        }

        section(b, "Zawartość");
        LinearLayout cont = cardBox(b);
        if (m == null) {
            row(cont, "📭", "Tag jest pusty", "Brak danych NDEF", null);
        } else {
            NdefRecord[] recs = m.getRecords();
            if (recs.length == 1 && recs[0].getTnf() == NdefRecord.TNF_EMPTY) {
                row(cont, "📭", "Tag jest pusty", "Wyczyszczony", null);
            } else {
                for (int i = 0; i < recs.length; i++) {
                    final NdefRecord r = recs[i];
                    if (i > 0) divider(cont);
                    String d = NfcUtil.describeRecord(r).trim();
                    int nl = d.indexOf('\n');
                    String head = nl > 0 ? d.substring(0, nl) : d;
                    String rest = nl > 0 ? d.substring(nl + 1) : "";
                    String emoji = head.isEmpty() ? "📄" : head.substring(0, head.offsetByCodePoints(0, 1));
                    String title = head.substring(emoji.length()).replace(":", "").trim();
                    row(cont, emoji, "Rekord " + (i + 1) + ": " + title, rest, v -> recordActions(r));
                }
            }
        }

        if (!lastRows.isEmpty()) {
            section(b, "Szczegóły tagu");
            LinearLayout info = cardBox(b);
            for (int i = 0; i < lastRows.size(); i++) {
                if (i > 0) divider(info);
                String[] r = lastRows.get(i);
                infoRow(info, r[0], r[1], r[2]);
            }
        }

        if (m != null) {
            LinearLayout tech = collapsible(b, "Dane techniczne (hex)", false);
            StringBuilder sb = new StringBuilder();
            NdefRecord[] recs = m.getRecords();
            for (int i = 0; i < recs.length; i++) sb.append("Rekord ").append(i + 1).append('\n').append(NfcUtil.describeRecordDetailed(recs[i])).append('\n');
            TextView t = text(tech, sb.toString().trim(), 12, cText, false);
            t.setTypeface(Typeface.MONOSPACE);
            t.setTextIsSelectable(true);
            t.setPadding(dp(12), 0, dp(12), 0);
        }

        section(b, "Co dalej?");
        if (m != null) {
            softButton(b, "💾 Zapisz w „Moich tagach”", v -> askName("Nazwa", summary(m), n -> { store.add(n, m); toast("Zapisano"); }));
            softButton(b, "✏️ Edytuj i zapisz na innym tagu", v -> {
                records.clear();
                for (NdefRecord r : m.getRecords()) if (r.getTnf() != NdefRecord.TNF_EMPTY) records.add(r);
                go("write", "Zapisz", this::buildWrite);
            });
            softButton(b, "📲 Udostępnij przez emulację", v -> startEmulation(m, summary(m)));
        }
        softButton(b, "📤 Udostępnij opis", v -> share(readText()));
    }

    private String readText() {
        StringBuilder sb = new StringBuilder();
        for (String[] r : lastRows) sb.append(r[1]).append(": ").append(r[2].replace("\n", " – ")).append('\n');
        sb.append('\n').append(NfcUtil.describeMessage(lastMsg));
        return sb.toString();
    }

    private void recordActions(NdefRecord r) {
        Uri u = null;
        try { u = r.toUri(); } catch (Exception ignored) {}
        final Uri fu = u;
        List<String> opts = new ArrayList<>();
        if (fu != null) opts.add("🔗 Otwórz");
        opts.add("📋 Kopiuj treść");
        opts.add("🔎 Szczegóły");
        new AlertDialog.Builder(this)
                .setTitle(NfcUtil.shortLabel(r))
                .setItems(opts.toArray(new String[0]), (d, w) -> {
                    String o = opts.get(w);
                    if (o.startsWith("🔗")) {
                        try { startActivity(new Intent(Intent.ACTION_VIEW, fu)); } catch (Exception e) { toast("Brak aplikacji do otwarcia"); }
                    } else if (o.startsWith("📋")) {
                        copyToClipboard(fu != null ? fu.toString() : NfcUtil.describeRecord(r).trim());
                    } else {
                        new AlertDialog.Builder(this).setMessage(NfcUtil.describeRecordDetailed(r)).setPositiveButton("OK", null).show();
                    }
                })
                .show();
    }

    private void showResult(String title, String text) {
        go("result", title, b -> {
            LinearLayout box = cardBox(b);
            TextView t = text(box, text, 13, cText, false);
            t.setTypeface(Typeface.MONOSPACE);
            t.setTextIsSelectable(true);
            t.setPadding(dp(14), dp(8), dp(14), dp(14));
            softButton(b, "📋 Kopiuj", v -> copyToClipboard(text));
            softButton(b, "📤 Udostępnij", v -> share(text));
            if ("Pamięć tagu".equals(title) && lastDump != null) {
                softButton(b, "💽 Zapisz zrzut do pliku (.bin)", v -> exportBin());
                softButton(b, "📲 Zapisz te dane na innym tagu", v -> confirm("Zapisać zrzut?",
                        "Strony danych zostaną zapisane na następnym tagu (UID się nie zmienia).", "Dalej",
                        () -> { pendingPwd = toolPwd; arm(Action.WRITE_DUMP, "Przyłóż tag DOCELOWY…"); }));
            }
        });
    }

    // ======================================================================
    //  Zapisz
    // ======================================================================

    private int messageSize(List<NdefRecord> list) {
        if (list.isEmpty()) return 0;
        return new NdefMessage(list.toArray(new NdefRecord[0])).toByteArray().length;
    }

    private void emptyState(LinearLayout b, String emoji, String title, String sub) {
        LinearLayout box = cardBox(b);
        box.setPadding(dp(16), dp(24), dp(16), dp(24));
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(emojiBadge(emoji, cAccSoft, 80), new LinearLayout.LayoutParams(dp(80), dp(80)));
        TextView t = text(box, title, 18, cText, true);
        t.setGravity(Gravity.CENTER);
        if (sub != null) {
            TextView s = text(box, sub, 14, cSub, false);
            s.setGravity(Gravity.CENTER);
        }
    }

    private void buildWrite(LinearLayout b) {
        if (records.isEmpty()) {
            emptyState(b, "✏️", "Lista jest pusta", "Dodaj to, co ma się zapisać na tagu: link, tekst, Wi-Fi, kontakt…");
        } else {
            section(b, "Rekordy (" + records.size() + ")");
            LinearLayout box = cardBox(b);
            for (int i = 0; i < records.size(); i++) {
                final int idx = i;
                if (i > 0) divider(box);
                NdefRecord r = records.get(i);
                String lbl = NfcUtil.shortLabel(r);
                String emoji = lbl.isEmpty() ? "📄" : lbl.substring(0, lbl.offsetByCodePoints(0, 1));
                row(box, emoji, lbl.substring(emoji.length()).trim(),
                        new NdefMessage(r).toByteArray().length + " B · stuknij, żeby przesunąć lub usunąć", v -> recordMenu(idx));
            }
        }
        button(b, "➕ Dodaj rekord", cAcc, v -> go("picker", "Dodaj rekord", this::buildRecordPicker));

        LinearLayout more = collapsible(b, "Więcej opcji", false);
        CheckBox lock = new CheckBox(this);
        lock.setText("🔒 Zablokuj tag na stałe po zapisie (nieodwracalne)");
        lock.setTextColor(cText);
        lock.setChecked(optLock);
        lock.setOnCheckedChangeListener((x, c) -> optLock = c);
        more.addView(lock, mw(4));
        EditText pwd = edit("🔑 Hasło tagu (tylko jeśli tag jest chroniony)", Field.PWD);
        pwd.setText(optPwd);
        pwd.addTextChangedListener(watcher(() -> optPwd = pwd.getText().toString().trim()));
        more.addView(pwd, mw(4));
        row(more, "📥", "Importuj rekordy z tagu", "Dodaje do listy zawartość innego tagu", v -> arm(Action.IMPORT_READ, "Przyłóż tag, z którego pobrać rekordy…"));
        row(more, "💾", "Zapisz jako profil", "W „Moich tagach”", v -> {
            if (records.isEmpty()) { toast("Najpierw dodaj rekordy."); return; }
            NdefMessage m = new NdefMessage(records.toArray(new NdefRecord[0]));
            askName("Nazwa profilu", NfcUtil.shortLabel(records.get(0)), n -> { store.add(n, m); toast("Zapisano profil"); });
        });
        row(more, "📂", "Wczytaj profil", "Z „Moich tagów”", v -> go("saved", "Moje tagi", this::buildSaved));
        row(more, "📲", "Emuluj te rekordy", "Telefon zadziała jak tag z tą zawartością", v -> {
            if (records.isEmpty()) { toast("Najpierw dodaj rekordy."); return; }
            startEmulation(new NdefMessage(records.toArray(new NdefRecord[0])), "Twoje rekordy");
        });
        row(more, "🗑", "Wyczyść listę", null, v -> { records.clear(); rebuild(); });

        int size = messageSize(records);
        button(b, records.isEmpty() ? "✏️ Zapisz na tag" : "✏️ Zapisz na tag  ·  " + size + " B", GREEN, v -> {
            if (records.isEmpty()) { toast("Najpierw dodaj rekord."); return; }
            pendingMessage = new NdefMessage(records.toArray(new NdefRecord[0]));
            pendingLock = optLock;
            pendingPwd = optPwd;
            Runnable doIt = () -> arm(Action.WRITE, "Przyłóż tag, żeby zapisać " + pendingMessage.toByteArray().length + " B.");
            if (pendingLock) confirm("⚠️ Blokada po zapisie", "Tag zostanie zablokowany NA ZAWSZE. Kontynuować?", "Zapisz i zablokuj", doIt);
            else doIt.run();
        });
        if (size > 0) hint(b, "Rozmiar " + size + " B: " + fitText(size));
    }

    private String fitText(int size) {
        size += 4;
        if (size <= 46) return "zmieści się na każdym tagu.";
        if (size <= 137) return "wystarczy NTAG213 lub większy.";
        if (size <= 496) return "potrzebny NTAG215 lub NTAG216.";
        if (size <= 868) return "potrzebny NTAG216.";
        return "⚠️ za dużo nawet na NTAG216 – usuń coś z listy.";
    }

    private void recordMenu(int idx) {
        String[] opts = {"⬆️ Przesuń w górę", "⬇️ Przesuń w dół", "🔎 Szczegóły", "🗑 Usuń"};
        new AlertDialog.Builder(this)
                .setTitle(NfcUtil.shortLabel(records.get(idx)))
                .setItems(opts, (d, w) -> {
                    if (w == 0 && idx > 0) Collections.swap(records, idx, idx - 1);
                    else if (w == 1 && idx < records.size() - 1) Collections.swap(records, idx, idx + 1);
                    else if (w == 2) {
                        new AlertDialog.Builder(this).setMessage(NfcUtil.describeRecordDetailed(records.get(idx))).setPositiveButton("OK", null).show();
                        return;
                    } else if (w == 3) records.remove(idx);
                    rebuild();
                })
                .show();
    }

    private void buildRecordPicker(LinearLayout b) {
        String cat = null;
        LinearLayout box = null;
        for (Records.Type t : Records.ALL) {
            if (!t.category.equals(cat)) {
                cat = t.category;
                section(b, cat);
                box = cardBox(b);
            } else {
                divider(box);
            }
            row(box, t.emoji, t.name, t.desc, v -> go("form", t.name, body -> buildForm(body, t.fields, null, "➕ Dodaj do listy", vals -> {
                try {
                    records.add(t.builder.build(vals));
                    backTo("write");
                    toast("Dodano: " + t.name);
                } catch (NfcUtil.UserError e) {
                    toast(e.getMessage());
                } catch (Exception e) {
                    toast("Błędne dane – sprawdź pola" + (e.getMessage() == null ? "" : " (" + e.getMessage() + ")"));
                }
            })));
        }
    }

    /** Uniwersalny formularz pól (rekordy i zadania). */
    private void buildForm(LinearLayout b, Field[] fields, String[] initial, String okText, Values done) {
        LinearLayout box = cardBox(b);
        box.setPadding(dp(14), dp(8), dp(14), dp(14));
        List<View> inputs = new ArrayList<>();
        for (int i = 0; i < fields.length; i++) {
            Field f = fields[i];
            String init = initial != null && i < initial.length && initial[i] != null ? initial[i] : "";
            TextView l = text(box, f.hint + (f.optional ? "  (opcjonalnie)" : ""), 13, cSub, false);
            l.setPadding(dp(4), dp(8), 0, 0);
            if (f.kind == Field.CHOICE) {
                Spinner s = spinner(f.options);
                try { if (!init.isEmpty()) s.setSelection(Integer.parseInt(init)); } catch (Exception ignored) {}
                box.addView(s, mw(2));
                inputs.add(s);
            } else {
                EditText e = edit("", f.input);
                e.setText(init);
                if ((f.input & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0) {
                    e.setSingleLine(true);
                    e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
                }
                box.addView(e, mw(0));
                inputs.add(e);
                if (f.kind == Field.APP) {
                    Button pick = new Button(this);
                    pick.setText("📱 Wybierz z listy aplikacji");
                    pick.setAllCaps(false);
                    pick.setOnClickListener(v -> pickApp(e::setText));
                    box.addView(pick, mw(2));
                }
            }
        }
        button(b, okText, GREEN, v -> {
            String[] vals = new String[fields.length];
            for (int i = 0; i < fields.length; i++) {
                View in = inputs.get(i);
                if (in instanceof Spinner) {
                    vals[i] = String.valueOf(((Spinner) in).getSelectedItemPosition());
                } else {
                    vals[i] = ((EditText) in).getText().toString().trim();
                    if (vals[i].isEmpty() && !fields[i].optional) {
                        toast("Uzupełnij pole: " + fields[i].hint);
                        in.requestFocus();
                        return;
                    }
                }
            }
            done.got(vals);
        });
    }

    private void pickApp(NameCallback cb) {
        PackageManager pm = getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(i, 0);
        List<String[]> list = new ArrayList<>();
        for (ResolveInfo r : apps) list.add(new String[]{r.loadLabel(pm).toString(), r.activityInfo.packageName});
        Collections.sort(list, (x, y) -> x[0].compareToIgnoreCase(y[0]));
        String[] labels = new String[list.size()];
        for (int k = 0; k < labels.length; k++) labels[k] = list.get(k)[0];
        new AlertDialog.Builder(this)
                .setTitle("Wybierz aplikację")
                .setItems(labels, (d, w) -> cb.done(list.get(w)[1]))
                .setNegativeButton("Anuluj", null)
                .show();
    }

    // ======================================================================
    //  Zadania
    // ======================================================================

    private void buildTasks(LinearLayout b) {
        hint(b, "Zapisz na tagu listę akcji. Gdy przyłożysz tag (z tą aplikacją na telefonie), akcje wykonają się same – np. wyciszenie, latarka, budzik, otwarcie aplikacji.");
        if (tasks.isEmpty()) {
            emptyState(b, "⚡", "Brak zadań", null);
        } else {
            section(b, "Zadania (wykonują się po kolei)");
            LinearLayout box = cardBox(b);
            for (int i = 0; i < tasks.size(); i++) {
                final int idx = i;
                if (i > 0) divider(box);
                Tasks.Task t = tasks.get(i);
                Tasks.Type ty = t.type();
                String lbl = t.label();
                int c = lbl.indexOf(": ");
                row(box, ty != null ? ty.emoji : "❔", (i + 1) + ". " + (ty != null ? ty.name : t.id), c > 0 ? lbl.substring(c + 2) : "", v -> taskMenu(idx));
            }
        }
        button(b, "➕ Dodaj zadanie", cAcc, v -> go("tpicker", "Dodaj zadanie", this::buildTaskPicker));
        if (!tasks.isEmpty()) {
            softButton(b, "▶️ Wypróbuj teraz (bez tagu)", v -> Tasks.runAll(this, new ArrayList<>(tasks), log -> showResult("Wykonane zadania", log)));
            int size = Tasks.message(tasks).toByteArray().length;
            button(b, "✏️ Zapisz zadania na tag  ·  " + size + " B", GREEN, v -> {
                pendingMessage = Tasks.message(tasks);
                pendingLock = false;
                pendingPwd = optPwd;
                arm(Action.WRITE, "Przyłóż tag, żeby zapisać zadania.");
            });
            hint(b, "Rozmiar " + size + " B: " + fitText(size));
            softButton(b, "💾 Zapisz jako profil", v -> askName("Nazwa profilu", "Zadania: " + tasks.get(0).label(), n -> { store.add(n, Tasks.message(tasks)); toast("Zapisano"); }));
            softButton(b, "🗑 Wyczyść listę", v -> { tasks.clear(); rebuild(); });
        }
        hint(b, "ℹ️ Nowy Android nie pozwala żadnej aplikacji samodzielnie włączać Wi-Fi i Bluetooth ani wykonywać zadań „root” – wtedy otwiera się odpowiedni panel ustawień.");
    }

    private void taskMenu(int idx) {
        String[] opts = {"✏️ Edytuj", "⬆️ Przesuń w górę", "⬇️ Przesuń w dół", "▶️ Wypróbuj", "🗑 Usuń"};
        new AlertDialog.Builder(this)
                .setTitle(tasks.get(idx).label())
                .setItems(opts, (d, w) -> {
                    Tasks.Task t = tasks.get(idx);
                    switch (w) {
                        case 0: {
                            Tasks.Type ty = t.type();
                            if (ty == null) return;
                            go("tform", ty.name, body -> buildForm(body, ty.fields, t.values, "💾 Zapisz zmiany", vals -> {
                                tasks.set(idx, new Tasks.Task(ty.id, vals));
                                backTo("tasks");
                            }));
                            return;
                        }
                        case 1: if (idx > 0) Collections.swap(tasks, idx, idx - 1); break;
                        case 2: if (idx < tasks.size() - 1) Collections.swap(tasks, idx, idx + 1); break;
                        case 3: {
                            List<Tasks.Task> one = new ArrayList<>();
                            one.add(t);
                            Tasks.runAll(this, one, this::toast);
                            return;
                        }
                        default: tasks.remove(idx);
                    }
                    rebuild();
                })
                .show();
    }

    private void buildTaskPicker(LinearLayout b) {
        String cat = null;
        LinearLayout box = null;
        for (Tasks.Type t : Tasks.ALL) {
            if (!t.category.equals(cat)) {
                cat = t.category;
                section(b, cat);
                box = cardBox(b);
            } else {
                divider(box);
            }
            row(box, t.emoji, t.name, t.desc, v -> go("tform", t.name, body -> buildForm(body, t.fields, null, "➕ Dodaj zadanie", vals -> {
                tasks.add(new Tasks.Task(t.id, vals));
                backTo("tasks");
                toast("Dodano: " + t.name);
            })));
        }
    }

    // ======================================================================
    //  Narzędzia
    // ======================================================================

    private void buildTools(LinearLayout b) {
        LinearLayout pw = collapsible(b, "🔑 Hasło tagu (opcjonalnie)", !toolPwd.isEmpty());
        TextView h = text(pw, "Wpisz, jeśli tag jest chroniony hasłem, albo żeby ustawić/usunąć hasło. "
                + "8 znaków hex (np. 1234ABCD) = dokładnie to hasło; inny tekst aplikacja zamienia na hasło sama.", 13, cSub, false);
        h.setPadding(dp(12), 0, dp(12), 0);
        EditText e = edit("Hasło", Field.PWD);
        e.setText(toolPwd);
        e.addTextChangedListener(watcher(() -> toolPwd = e.getText().toString().trim()));
        LinearLayout.LayoutParams ep = mw(4);
        ep.leftMargin = dp(8);
        ep.rightMargin = dp(8);
        pw.addView(e, ep);

        section(b, "Tag");
        LinearLayout box = cardBox(b);
        row(box, "📋", "Kopiuj tag", "Z jednego tagu na drugi (także wiele kopii)", v -> {
            pendingPwd = toolPwd;
            arm(Action.COPY_READ, "Krok 1/2: przyłóż tag ŹRÓDŁOWY (ten, który kopiujesz).");
        });
        divider(box);
        row(box, "🧹", "Kasuj tag", "Usuwa całą zawartość", v -> confirm("Wyczyścić tag?", "Wszystkie dane na tagu zostaną usunięte.", "Wyczyść",
                () -> { pendingPwd = toolPwd; arm(Action.ERASE, "Przyłóż tag, który chcesz wyczyścić."); }));
        divider(box);
        row(box, "🔒", "Zablokuj tag", "Na zawsze tylko do odczytu", v -> confirm("⚠️ Blokada na zawsze",
                "Po zablokowaniu nie zmienisz ani nie skasujesz tagu. Na pewno?", "Rozumiem", () -> confirm("Ostatnie potwierdzenie",
                        "Następny przyłożony tag zostanie zablokowany NIEODWRACALNIE.", "ZABLOKUJ",
                        () -> arm(Action.LOCK, "Przyłóż tag do ZABLOKOWANIA."))));

        section(b, "Pamięć");
        LinearLayout mem = cardBox(b);
        row(mem, "🧠", "Czytaj pamięć", "Zawartość strona po stronie", v -> { pendingPwd = toolPwd; arm(Action.DUMP, "Przyłóż tag i trzymaj go nieruchomo."); });
        divider(mem);
        row(mem, "🗄️", "Formatuj pamięć", "Zeruje wszystkie dane (NTAG / Ultralight)", v -> confirm("Wyzerować pamięć?",
                "Wszystkie strony danych zostaną wyzerowane.", "Wyzeruj", () -> { pendingPwd = toolPwd; arm(Action.FORMAT_MEM, "Przyłóż tag do wyzerowania."); }));
        divider(mem);
        row(mem, "📄", "Przygotuj nowy tag", "Formatowanie pustego tagu do NDEF", v -> arm(Action.FORMAT, "Przyłóż pusty tag."));

        section(b, "Hasło");
        LinearLayout pwBox = cardBox(b);
        row(pwBox, "🔑", "Ustaw hasło", "NTAG213/215/216, Ultralight EV1", v -> {
            if (toolPwd.length() < 4) { toast("Wpisz hasło (min. 4 znaki) w polu „Hasło tagu” na górze."); return; }
            new AlertDialog.Builder(this)
                    .setTitle("Ustawić hasło „" + toolPwd + "”?")
                    .setItems(new String[]{"Chroń tylko zapis (czytać może każdy)", "Chroń zapis i odczyt"}, (d, w) -> {
                        pendingPwd = toolPwd;
                        pendingProtectRead = w == 1;
                        arm(Action.SET_PWD, "Przyłóż tag, na którym ustawić hasło.");
                    })
                    .setNegativeButton("Anuluj", null)
                    .show();
        });
        divider(pwBox);
        row(pwBox, "🔓", "Usuń hasło", "Potrzebne obecne hasło", v -> {
            if (toolPwd.isEmpty()) { toast("Wpisz obecne hasło w polu „Hasło tagu” na górze."); return; }
            pendingPwd = toolPwd;
            arm(Action.REMOVE_PWD, "Przyłóż tag, z którego usunąć hasło.");
        });

        LinearLayout adv = collapsible(b, "🧪 Dla zaawansowanych", false);
        row(adv, "✏️", "Edytuj stronę pamięci", "Zapis 4 bajtów w hex", v -> editPageDialog());
        divider(adv);
        row(adv, "⚡", "Zaawansowane komendy NFC", "Wysyłanie surowych komend hex", v -> go("adv", "Komendy NFC", this::buildAdvanced));
        divider(adv);
        row(adv, "💽", "Zapisz zrzut na tag", lastDump == null ? "Najpierw „Czytaj pamięć” albo wczytaj plik" : "Z ostatnio odczytanej pamięci", v -> {
            if (lastDump == null) { toast("Najpierw odczytaj pamięć tagu albo wczytaj plik .bin."); return; }
            confirm("Zapisać zrzut?", "Strony danych zostaną zapisane na tagu (UID się nie zmienia).", "Dalej",
                    () -> { pendingPwd = toolPwd; arm(Action.WRITE_DUMP, "Przyłóż tag DOCELOWY."); });
        });
        divider(adv);
        row(adv, "📤", "Eksportuj zrzut do pliku (.bin)", null, v -> exportBin());
        divider(adv);
        row(adv, "📥", "Wczytaj zrzut z pliku (.bin)", null, v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, IMPORT_BIN);
        });
    }

    private void exportBin() {
        if (lastDump == null) { toast("Najpierw odczytaj pamięć tagu."); return; }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, "zrzut_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.ROOT).format(new Date()) + ".bin");
        startActivityForResult(i, EXPORT_BIN);
    }

    private void editPageDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText page = edit("Numer strony (np. 4 albo 0x04)", Field.PLAIN);
        EditText data = edit("4 bajty hex, np. 01 02 03 04", Field.PLAIN);
        box.addView(page);
        box.addView(data);
        new AlertDialog.Builder(this)
                .setTitle("Edytuj stronę pamięci")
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
                        toast("Błędne dane: " + e.getMessage());
                        return;
                    }
                    if (pg < 2) { toast("Strony 0–1 (UID) są tylko do odczytu."); return; }
                    final int fpg = pg;
                    final byte[] fb = bytes;
                    Runnable doIt = () -> {
                        pendingPage = fpg;
                        pendingPageData = fb;
                        pendingPwd = toolPwd;
                        arm(Action.EDIT_PAGE, String.format(Locale.ROOT, "Przyłóż tag – zapis strony %02X.", fpg));
                    };
                    if (pg <= 3) confirm("⚠️ Strona systemowa", "Strona " + pg + " zawiera bity blokady/OTP. Ustawionych bitów NIE DA SIĘ cofnąć. Kontynuować?", "Zapisz", doIt);
                    else doIt.run();
                })
                .setNegativeButton("Anuluj", null)
                .show();
    }

    private void buildAdvanced(LinearLayout b) {
        hint(b, "Wpisz komendy w hex, każdą w osobnej linii. Przykłady dla NTAG: 60 = GET_VERSION, 30 04 = odczyt strony 4, 3A 00 0F = odczyt stron 0–15.");
        LinearLayout box = cardBox(b);
        box.setPadding(dp(14), dp(8), dp(14), dp(14));
        String[] techNames = {"NfcA (ISO 14443-3A)", "IsoDep (ISO 14443-4)", "NfcB", "NfcF (FeliCa)", "NfcV (ISO 15693)"};
        String[] techKeys = {"NfcA", "IsoDep", "NfcB", "NfcF", "NfcV"};
        Spinner tech = spinner(techNames);
        box.addView(tech, mw(4));
        EditText cmds = edit("np.\n60\n30 00", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        cmds.setMinLines(4);
        cmds.setTypeface(Typeface.MONOSPACE);
        box.addView(cmds, mw(4));
        button(b, "⚡ Wyślij komendy", GREY, v -> {
            List<byte[]> list = new ArrayList<>();
            try {
                for (String line : cmds.getText().toString().split("\n")) {
                    if (line.trim().isEmpty()) continue;
                    byte[] x = NfcUtil.parseHex(line);
                    if (x.length > 0) list.add(x);
                }
            } catch (Exception e) {
                toast("Błędny zapis hex: " + e.getMessage());
                return;
            }
            if (list.isEmpty()) { toast("Wpisz co najmniej jedną komendę."); return; }
            pendingTech = techKeys[tech.getSelectedItemPosition()];
            pendingCommands = list;
            arm(Action.ADVANCED, "Przyłóż tag – wyślę " + list.size() + " komend(y).");
        });
    }

    // ======================================================================
    //  Moje tagi
    // ======================================================================

    private void buildSaved(LinearLayout b) {
        List<Store.Saved> list = store.all();
        if (list.isEmpty()) {
            emptyState(b, "💾", "Brak zapisanych profili", "Zapisz profil w „Zapisz”, „Zadania”, „Wizytówka” albo po odczycie tagu.");
        } else {
            SimpleDateFormat f = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());
            LinearLayout box = cardBox(b);
            for (int i = 0; i < list.size(); i++) {
                final int idx = i;
                if (i > 0) divider(box);
                Store.Saved s = list.get(i);
                String emoji = "🏷️";
                try {
                    NdefMessage m = s.message();
                    if (Card.find(m) != null) emoji = "🪪";
                    else if (Tasks.find(m) != null) emoji = "⚡";
                } catch (Exception ignored) {}
                row(box, emoji, s.name, s.ndef.length + " B · " + f.format(new Date(s.time)), v -> savedMenu(idx));
            }
        }
        section(b, "Kopia zapasowa");
        LinearLayout io = cardBox(b);
        row(io, "📤", "Eksportuj wszystkie profile", "Do pliku na telefonie", v -> {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, "nfc_profile.json");
            startActivityForResult(i, EXPORT_PROFILES);
        });
        divider(io);
        row(io, "📥", "Importuj profile", "Z pliku .json", v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, IMPORT_PROFILES);
        });
    }

    private void savedMenu(int idx) {
        List<Store.Saved> list = store.all();
        if (idx >= list.size()) return;
        Store.Saved s = list.get(idx);
        String[] opts = {"✏️ Zapisz na tag", "📝 Edytuj", "👁️ Pokaż zawartość", "📲 Emuluj", "🏷️ Zmień nazwę", "🗑 Usuń"};
        new AlertDialog.Builder(this)
                .setTitle(s.name)
                .setItems(opts, (d, w) -> {
                    NdefMessage m;
                    try { m = s.message(); } catch (Exception e) { toast("Uszkodzony wpis"); return; }
                    switch (w) {
                        case 0:
                            pendingMessage = m;
                            pendingLock = false;
                            pendingPwd = "";
                            arm(Action.WRITE, "Przyłóż tag, żeby zapisać „" + s.name + "”.");
                            break;
                        case 1: {
                            List<Tasks.Task> ts = Tasks.find(m);
                            if (ts != null) {
                                tasks.clear();
                                tasks.addAll(ts);
                                go("tasks", "Zadania", this::buildTasks);
                            } else {
                                records.clear();
                                for (NdefRecord r : m.getRecords()) if (r.getTnf() != NdefRecord.TNF_EMPTY) records.add(r);
                                go("write", "Zapisz", this::buildWrite);
                            }
                            break;
                        }
                        case 2:
                            lastMsg = m;
                            lastRows = new ArrayList<>();
                            go("readres", s.name, this::buildReadResult);
                            break;
                        case 3: startEmulation(m, s.name); break;
                        case 4: askName("Nowa nazwa", s.name, n -> { store.rename(idx, n); rebuild(); }); break;
                        default:
                            confirm("Usunąć „" + s.name + "”?", "Profil zostanie usunięty z telefonu.", "Usuń", () -> { store.remove(idx); rebuild(); });
                    }
                })
                .show();
    }

    // ======================================================================
    //  Historia
    // ======================================================================

    private void buildHistory(LinearLayout b) {
        List<Store.Hist> list = store.history();
        if (list.isEmpty()) {
            emptyState(b, "🕘", "Historia jest pusta", "Tu pojawią się odczytane tagi.");
            return;
        }
        SimpleDateFormat f = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());
        LinearLayout box = cardBox(b);
        for (int i = 0; i < list.size(); i++) {
            final Store.Hist h = list.get(i);
            if (i > 0) divider(box);
            String sub = f.format(new Date(h.time)) + (h.chip.isEmpty() ? "" : " · " + h.chip) + (h.uid.isEmpty() ? "" : "\nUID " + h.uid);
            row(box, "🏷️", h.summary, sub, v -> {
                NdefMessage m = null;
                try { if (h.ndef != null) m = new NdefMessage(h.ndef); } catch (Exception ignored) {}
                lastMsg = m;
                lastRows = new ArrayList<>();
                if (!h.uid.isEmpty()) lastRows.add(new String[]{"🔢", "Numer seryjny (UID)", h.uid});
                if (!h.chip.isEmpty()) lastRows.add(new String[]{"🏷️", "Układ", h.chip});
                lastRows.add(new String[]{"🕘", "Odczytano", new SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(new Date(h.time))});
                go("readres", "Z historii", this::buildReadResult);
            });
        }
        softButton(b, "🗑 Wyczyść historię", v -> confirm("Wyczyścić historię?", "Lista odczytów zostanie usunięta.", "Wyczyść",
                () -> { store.clearHistory(); rebuild(); }));
    }

    // ======================================================================
    //  Emulacja
    // ======================================================================

    private boolean canEmulate() {
        return nfc != null && getPackageManager().hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION);
    }

    private void buildEmulationChoice(LinearLayout b) {
        hint(b, "Twój telefon może udawać tag NFC. Inny telefon przyłożony tyłem odczyta dane jak ze zwykłego tagu – bez internetu.");
        if (!canEmulate()) {
            LinearLayout box = cardBox(b);
            row(box, "❌", "Ten telefon nie obsługuje emulacji", "Brak funkcji HCE", null);
            return;
        }
        section(b, "Co udostępnić?");
        LinearLayout box = cardBox(b);
        row(box, "🪪", "Moja wizytówka", myCard.name.isEmpty() ? "Najpierw ją utwórz" : myCard.name, v -> {
            if (myCard.name.isEmpty()) { go("card", "Moja wizytówka", this::buildCard); return; }
            startEmulation(myCard.message(true), "Wizytówka: " + myCard.name);
        });
        divider(box);
        row(box, "✏️", "Rekordy z ekranu „Zapisz”", records.isEmpty() ? "Lista jest pusta" : records.size() + " rekord(y)", v -> {
            if (records.isEmpty()) { go("write", "Zapisz", this::buildWrite); return; }
            startEmulation(new NdefMessage(records.toArray(new NdefRecord[0])), "Twoje rekordy");
        });
        divider(box);
        row(box, "🔗", "Szybki link", "Wpisz adres i udostępnij", v -> go("form", "Szybki link", body -> buildForm(body,
                new Field[]{Field.edit("Adres strony", Field.URI)}, null, "📲 Udostępnij", vals ->
                        startEmulation(new NdefMessage(NfcUtil.uriRecord(Records.web(vals[0]))), vals[0]))));
        divider(box);
        row(box, "💾", "Profil z „Moich tagów”", "Wybierz profil → „Emuluj”", v -> go("saved", "Moje tagi", this::buildSaved));
    }

    private void startEmulation(NdefMessage m, String label) {
        if (!canEmulate()) { toast("Ten telefon nie obsługuje emulacji tagu."); return; }
        EmulatorService.start(this, m.toByteArray());
        go("emu", "Emulacja", b -> {
            LinearLayout box = cardBox(b);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            box.setPadding(dp(20), dp(28), dp(20), dp(28));
            TextView e = emojiBadge("📡", dark ? 0xFF16301A : 0xFFE8F5E9, 130);
            box.addView(e, new LinearLayout.LayoutParams(dp(130), dp(130)));
            ObjectAnimator a = ObjectAnimator.ofFloat(e, "alpha", 1f, 0.45f);
            a.setDuration(900);
            a.setRepeatMode(ValueAnimator.REVERSE);
            a.setRepeatCount(ValueAnimator.INFINITE);
            a.start();
            TextView t = text(box, label, 18, cText, true);
            t.setGravity(Gravity.CENTER);
            emuStatus = text(box, "", 15, cSub, false);
            emuStatus.setGravity(Gravity.CENTER);
            ui.removeCallbacks(emuTick);
            ui.post(emuTick);
            hint(b, "• Ekran tego telefonu musi być włączony i odblokowany.\n• Na drugim telefonie NFC musi być włączone.\n• Gdy ten ekran jest otwarty, ten telefon nie czyta tagów.");
            button(b, "⏹ Zakończ udostępnianie", RED, v -> back());
        });
    }

    private void stopEmulation() {
        EmulatorService.stop();
        ui.removeCallbacks(emuTick);
        if (nfc != null) {
            try { CardEmulation.getInstance(nfc).unsetPreferredService(this); } catch (Exception ignored) {}
        }
    }

    // ======================================================================
    //  Pomoc
    // ======================================================================

    private void buildHelp(LinearLayout b) {
        String[][] items = {
                {"📖", "Czytanie", "Przyłóż tag do tyłu telefonu na dowolnym ekranie. Antena NFC jest zwykle na środku albo przy aparacie."},
                {"✏️", "Zapis", "Dodaj rekordy (link, tekst, Wi-Fi…), naciśnij „Zapisz na tag” i przyłóż tag. Trzymaj go nieruchomo 1–2 sekundy."},
                {"🪪", "Wizytówka", "Działa bez internetu. Telefony z tą aplikacją pokażą pełną wizytówkę z logo, inne – zwykły kontakt."},
                {"⚡", "Zadania", "Tag z zadaniami uruchamia akcje na telefonie z tą aplikacją, nawet gdy aplikacja jest zamknięta."},
                {"📲", "Emulacja", "Telefon udaje tag – drugi telefon odczyta z niego dane."},
                {"📏", "Pojemność", "NTAG213 ≈ 137 B, NTAG215 ≈ 496 B, NTAG216 ≈ 868 B. Aplikacja zawsze pokazuje rozmiar przed zapisem."},
                {"🔒", "Uwaga", "Blokada tagu i zapis stron 2–3 pamięci są nieodwracalne – aplikacja zawsze pyta dwa razy."}};
        LinearLayout box = cardBox(b);
        for (int i = 0; i < items.length; i++) {
            if (i > 0) divider(box);
            row(box, items[i][0], items[i][1], items[i][2], null);
        }
        hint(b, "NFC Narzędzia " + versionName());
    }

    private String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return ""; }
    }

    // ======================================================================
    //  Wizytówka
    // ======================================================================

    private void buildCard(LinearLayout b) {
        section(b, "Podgląd");
        cardPreview = new LinearLayout(this);
        cardPreview.setOrientation(LinearLayout.VERTICAL);
        cardPreview.setPadding(dp(4), dp(6), dp(4), dp(10));
        b.addView(cardPreview, mw(4));

        // Dane w sekcjach, z podpisami nad polami i przejściem „Dalej” po kolei
        String[] labels = {"Imię i nazwisko", "Firma / zawód", "Telefon", "E-mail", "Strona www (opcjonalnie)", "Adres"};
        String[] hints = {"np. Jan Kowalski", "np. Hydraulik, Kowalski Sp. z o.o.", "np. +48 123 456 789", "np. jan@firma.pl", "np. www.firma.pl", "np. ul. Długa 5, 00-001 Warszawa"};
        int[] types = {Field.NAME, Field.TEXT, Field.PHONE, Field.MAIL, Field.URI, Field.TEXT};
        String[] vals = {myCard.name, myCard.title, myCard.phone, myCard.email, myCard.www, myCard.address};
        String[] icons = {"👤", "💼", "📞", "✉️", "🌐", "📍"};
        String[] sections = {"👤  Kim jesteś", null, "📞  Kontakt", null, null, "📍  Adres"};
        cardEdits.clear();
        cardColor = null;
        cardIcon = null;
        LinearLayout box = null;
        for (int i = 0; i < 6; i++) {
            if (sections[i] != null) {
                section(b, sections[i]);
                box = cardBox(b);
                box.setPadding(dp(14), dp(4), dp(14), dp(12));
            }
            TextView lbl = text(box, icons[i] + "  " + labels[i], 13, cAcc, true);
            lbl.setPadding(dp(4), dp(8), 0, 0);
            EditText e = edit(hints[i], types[i]);
            e.setSingleLine(true);
            e.setText(vals[i]);
            e.setImeOptions(i < 5 ? android.view.inputmethod.EditorInfo.IME_ACTION_NEXT : android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            e.addTextChangedListener(watcher(this::updateCard));
            box.addView(e, mw(0));
            cardEdits.add(e);
        }
        // kolejność „Dalej”: imię → firma → telefon → e-mail → www → adres
        for (int i = 0; i < 6; i++) {
            final int next = i + 1;
            EditText e = cardEdits.get(i);
            e.setOnEditorActionListener((v, actionId, ev) -> {
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT && next < cardEdits.size()) {
                    cardEdits.get(next).requestFocus();
                    return true;
                }
                return false;
            });
        }

        section(b, "Wygląd");
        LinearLayout look = cardBox(b);
        look.setPadding(dp(14), dp(6), dp(14), dp(12));
        text(look, "Kolor", 13, cSub, false);
        Spinner colorSp = spinner(Card.COLOR_NAMES);
        colorSp.setSelection(myCard.color);
        look.addView(colorSp, mw(2));
        text(look, "Logo: ikona albo własny obrazek", 13, cSub, false);
        String[] iconItems = new String[Card.ICONS.length + 1];
        for (int i = 0; i < Card.ICONS.length; i++) iconItems[i] = Card.ICONS[i] + "   ikona " + (i + 1);
        iconItems[Card.ICONS.length] = "🖼️   Własne logo (z galerii)";
        Spinner iconSp = spinner(iconItems);
        iconSp.setSelection(myCard.icon == Card.CUSTOM_LOGO ? Card.ICONS.length : myCard.icon);
        look.addView(iconSp, mw(2));
        cardColor = colorSp;
        cardIcon = iconSp;
        AdapterView.OnItemSelectedListener upd = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { updateCard(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        };
        colorSp.setOnItemSelectedListener(upd);
        iconSp.setOnItemSelectedListener(upd);
        softButton(look, "🖼️ Wybierz logo z galerii", v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            try { startActivityForResult(Intent.createChooser(i, "Wybierz logo"), PICK_LOGO); }
            catch (Exception e) { toast("Brak galerii."); }
        });
        cardInvertLogo = new CheckBox(this);
        cardInvertLogo.setText("Odwróć kolory logo (jasne logo na ciemnym tle)");
        cardInvertLogo.setTextColor(cText);
        look.addView(cardInvertLogo, mw(4));
        text(look, "Logo zapisuje się na tagu jako mały, jednokolorowy obrazek 48×48 (ok. 290 B), żeby działało bez internetu. Najlepiej wygląda proste logo.", 12, cSub, false);

        section(b, "Zapis i udostępnianie");
        LinearLayout opt = cardBox(b);
        opt.setPadding(dp(14), dp(6), dp(14), dp(12));
        cardWithVcard = new CheckBox(this);
        cardWithVcard.setText("Dołącz kontakt dla telefonów bez tej aplikacji (zalecane)");
        cardWithVcard.setTextColor(cText);
        cardWithVcard.setChecked(true);
        cardWithVcard.setOnCheckedChangeListener((x, c) -> updateCard());
        opt.addView(cardWithVcard, mw(2));
        cardSize = text(opt, "", 14, cSub, false);

        button(b, "🪪 Zapisz wizytówkę na tag", GREEN, v -> {
            updateCard();
            if (myCard.name.isEmpty()) { toast("Wpisz przynajmniej imię i nazwisko."); return; }
            pendingMessage = myCard.message(cardWithVcard.isChecked());
            pendingLock = false;
            pendingPwd = "";
            arm(Action.WRITE, "Przyłóż tag, żeby zapisać wizytówkę (" + pendingMessage.toByteArray().length + " B).");
        });
        softButton(b, "📲 Pokaż przez telefon (emulacja, bez tagu)", v -> {
            updateCard();
            if (myCard.name.isEmpty()) { toast("Wpisz przynajmniej imię i nazwisko."); return; }
            startEmulation(myCard.message(cardWithVcard.isChecked()), "Wizytówka: " + myCard.name);
        });
        softButton(b, "💾 Zapisz w „Moich tagach”", v -> {
            updateCard();
            store.add("Wizytówka: " + (myCard.name.isEmpty() ? "bez nazwy" : myCard.name), myCard.message(cardWithVcard.isChecked()));
            toast("Zapisano w „Moich tagach”");
        });
        updateCard();
    }

    private void updateCard() {
        if (cardPreview == null || cardEdits.size() < 6 || cardColor == null || cardIcon == null) return;
        myCard.name = cardEdits.get(0).getText().toString().trim();
        myCard.title = cardEdits.get(1).getText().toString().trim();
        myCard.phone = cardEdits.get(2).getText().toString().trim();
        myCard.email = cardEdits.get(3).getText().toString().trim();
        myCard.www = cardEdits.get(4).getText().toString().trim();
        myCard.address = cardEdits.get(5).getText().toString().trim();
        myCard.color = cardColor.getSelectedItemPosition();
        int ic = cardIcon.getSelectedItemPosition();
        if (ic >= Card.ICONS.length) myCard.icon = myCard.logo == null ? 0 : Card.CUSTOM_LOGO;
        else myCard.icon = ic;
        myCard.save(this);
        cardPreview.removeAllViews();
        cardPreview.addView(myCard.render(this, false));
        if (cardSize != null && cardWithVcard != null) {
            int size = myCard.message(cardWithVcard.isChecked()).toByteArray().length;
            String note = (ic >= Card.ICONS.length && myCard.logo == null) ? "\n🖼️ Wybierz obrazek przyciskiem „Wybierz logo z galerii”." : "";
            cardSize.setText("📏 Rozmiar: " + size + " B – " + fitText(size) + note);
        }
    }

    // ======================================================================
    //  Pliki (logo, eksport/import)
    // ======================================================================

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            switch (requestCode) {
                case PICK_LOGO: {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = 4;
                    Bitmap bmp;
                    try (InputStream in = getContentResolver().openInputStream(uri)) { bmp = BitmapFactory.decodeStream(in, null, o); }
                    if (bmp == null) throw new Exception("nie można odczytać obrazka");
                    myCard.logo = Card.makeLogo(bmp, cardInvertLogo != null && cardInvertLogo.isChecked());
                    myCard.icon = Card.CUSTOM_LOGO;
                    myCard.save(this);
                    if (cardIcon != null) cardIcon.setSelection(Card.ICONS.length);
                    updateCard();
                    toast("Logo dodane");
                    break;
                }
                case EXPORT_PROFILES:
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        out.write(store.exportJson().getBytes(StandardCharsets.UTF_8));
                    }
                    toast("Wyeksportowano profile");
                    break;
                case IMPORT_PROFILES: {
                    int n = store.importJson(new String(readAll(uri), StandardCharsets.UTF_8));
                    toast("Zaimportowano " + n + " profil(e)");
                    rebuild();
                    break;
                }
                case EXPORT_BIN:
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) { out.write(lastDump); }
                    toast("Zapisano zrzut (" + lastDump.length + " B)");
                    break;
                case IMPORT_BIN: {
                    byte[] d = readAll(uri);
                    if (d.length < 16 || d.length > 4096 || d.length % 4 != 0) throw new Exception("to nie wygląda na zrzut NTAG/Ultralight");
                    lastDump = d;
                    toast("Wczytano zrzut (" + d.length + " B)");
                    rebuild();
                    break;
                }
                default:
            }
        } catch (Exception e) {
            toast("Błąd pliku: " + e.getMessage());
        }
    }

    private byte[] readAll(Uri uri) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("nie można otworzyć pliku");
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                if (o.size() > 2_000_000) throw new IOException("plik jest za duży");
            }
            return o.toByteArray();
        }
    }
}
