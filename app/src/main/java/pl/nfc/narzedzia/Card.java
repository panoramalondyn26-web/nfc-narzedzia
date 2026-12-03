package pl.nfc.narzedzia;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.provider.ContactsContract;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Wizytówka NFC: dane, zapis do bardzo krótkiego rekordu na tagu i pionowy wygląd karty.
 *
 * Format rekordu (typ zewnętrzny "pl.nfc.narzedzia:card"):
 *   [1]=wersja, [kolor], [ikona albo 0xFF = własne logo],
 *   6 tekstów (długość + UTF-8): imię i nazwisko, firma/zawód, telefon, e-mail, adres, www,
 *   jeśli własne logo: [rozmiar] + bitmapa 1-bitowa (rozmiar*rozmiar/8 bajtów).
 */
public final class Card {

    public static final String DOMAIN = "pl.nfc.narzedzia";
    public static final String TYPE = "card";
    public static final int LOGO_SIZE = 48;
    public static final int CUSTOM_LOGO = 0xFF;

    public static final int[] COLORS = {0xFF1A237E, 0xFF1565C0, 0xFF00796B, 0xFF2E7D32, 0xFFEF6C00,
            0xFFC62828, 0xFFAD1457, 0xFF6A1B9A, 0xFF5D4037, 0xFF212121};
    public static final String[] COLOR_NAMES = {"Granatowy", "Niebieski", "Morski", "Zielony", "Pomarańczowy",
            "Czerwony", "Różowy", "Fioletowy", "Brązowy", "Czarny"};
    public static final String[] ICONS = {"💼", "🔧", "✂️", "🚗", "🏠", "💻", "📷", "🍽️", "💇", "⚡",
            "🎨", "🏋️", "🩺", "⚖️", "🎵", "🌿", "🐾", "📦", "🏗️", "☕", "🛠️", "🚚", "💅", "📚"};

    public String name = "", title = "", phone = "", email = "", address = "", www = "";
    public int color = 0;
    public int icon = 0;
    public byte[] logo; // 1-bit LOGO_SIZE x LOGO_SIZE, gdy icon == CUSTOM_LOGO

    // ---------------- Zapis / odczyt rekordu ----------------

    public byte[] encode() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(1);
        o.write(color);
        boolean custom = icon == CUSTOM_LOGO && logo != null;
        o.write(custom ? CUSTOM_LOGO : icon);
        for (String s : new String[]{name, title, phone, email, address, www}) {
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            int n = Math.min(b.length, 255);
            o.write(n);
            o.write(b, 0, n);
        }
        if (custom) {
            o.write(LOGO_SIZE);
            o.write(logo, 0, logo.length);
        }
        return o.toByteArray();
    }

    public static Card decode(byte[] p) {
        if (p == null || p.length < 3 || p[0] != 1) return null;
        try {
            Card c = new Card();
            c.color = (p[1] & 0xFF) % COLORS.length;
            int ic = p[2] & 0xFF;
            int i = 3;
            String[] f = new String[6];
            for (int k = 0; k < 6; k++) {
                int n = p[i++] & 0xFF;
                f[k] = new String(p, i, n, StandardCharsets.UTF_8);
                i += n;
            }
            c.name = f[0]; c.title = f[1]; c.phone = f[2]; c.email = f[3]; c.address = f[4]; c.www = f[5];
            if (ic == CUSTOM_LOGO && i < p.length) {
                int size = p[i++] & 0xFF;
                int len = size * size / 8;
                if (size == LOGO_SIZE && i + len <= p.length) {
                    c.logo = new byte[len];
                    System.arraycopy(p, i, c.logo, 0, len);
                    c.icon = CUSTOM_LOGO;
                } else {
                    c.icon = 0;
                }
            } else {
                c.icon = ic < ICONS.length ? ic : 0;
            }
            return c;
        } catch (Exception e) {
            return null;
        }
    }

    public NdefRecord cardRecord() {
        return NdefRecord.createExternal(DOMAIN, TYPE, encode());
    }

    public NdefRecord vcard() {
        return NfcUtil.vcardRecord(name, phone, email, title, address, www);
    }

    /** Wiadomość na tag: kontakt (dla telefonów bez aplikacji) + wizytówka. */
    public NdefMessage message(boolean withVcard) {
        List<NdefRecord> r = new ArrayList<>();
        if (withVcard) r.add(vcard());
        r.add(cardRecord());
        return new NdefMessage(r.toArray(new NdefRecord[0]));
    }

    public static boolean isCardRecord(NdefRecord r) {
        return r.getTnf() == NdefRecord.TNF_EXTERNAL_TYPE
                && new String(r.getType(), StandardCharsets.US_ASCII).equalsIgnoreCase(DOMAIN + ":" + TYPE);
    }

    public static Card find(NdefMessage m) {
        if (m == null) return null;
        for (NdefRecord r : m.getRecords()) if (isCardRecord(r)) return decode(r.getPayload());
        return null;
    }

    // ---------------- Zapamiętanie własnej wizytówki ----------------

    public void save(Context ctx) {
        SharedPreferences.Editor e = ctx.getSharedPreferences("moja_wizytowka", Context.MODE_PRIVATE).edit();
        e.putString("dane", Base64.encodeToString(encode(), Base64.NO_WRAP));
        e.apply();
    }

    public static Card load(Context ctx) {
        String s = ctx.getSharedPreferences("moja_wizytowka", Context.MODE_PRIVATE).getString("dane", null);
        Card c = null;
        if (s != null) {
            try { c = decode(Base64.decode(s, Base64.NO_WRAP)); } catch (Exception ignored) {}
        }
        return c == null ? new Card() : c;
    }

    // ---------------- Logo ----------------

    /** Zamienia obrazek na logo 48x48, 1-bit (ditherowanie Floyda-Steinberga). */
    public static byte[] makeLogo(Bitmap src, boolean invert) {
        int s = LOGO_SIZE;
        int w = src.getWidth(), h = src.getHeight();
        int side = Math.min(w, h);
        Bitmap sq = Bitmap.createBitmap(src, (w - side) / 2, (h - side) / 2, side, side);
        Bitmap small = Bitmap.createScaledBitmap(sq, s, s, true);
        float[] lum = new float[s * s];
        for (int y = 0; y < s; y++) {
            for (int x = 0; x < s; x++) {
                int px = small.getPixel(x, y);
                float a = Color.alpha(px) / 255f;
                float l = (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px));
                l = l * a + 255f * (1 - a); // przezroczyste = białe
                lum[y * s + x] = invert ? 255f - l : l;
            }
        }
        byte[] out = new byte[s * s / 8];
        for (int y = 0; y < s; y++) {
            for (int x = 0; x < s; x++) {
                int i = y * s + x;
                float old = lum[i];
                boolean ink = old < 128;
                float err = old - (ink ? 0 : 255);
                if (ink) out[i >> 3] |= (byte) (0x80 >> (i & 7));
                if (x + 1 < s) lum[i + 1] += err * 7 / 16;
                if (y + 1 < s) {
                    if (x > 0) lum[i + s - 1] += err * 3 / 16;
                    lum[i + s] += err * 5 / 16;
                    if (x + 1 < s) lum[i + s + 1] += err * 1 / 16;
                }
            }
        }
        return out;
    }

    public static Bitmap logoBitmap(byte[] logo, int inkColor) {
        int s = LOGO_SIZE;
        int[] px = new int[s * s];
        for (int i = 0; i < s * s; i++) {
            boolean ink = (logo[i >> 3] & (0x80 >> (i & 7))) != 0;
            px[i] = ink ? inkColor : Color.TRANSPARENT;
        }
        return Bitmap.createBitmap(px, s, s, Bitmap.Config.ARGB_8888);
    }

    // ---------------- Wygląd karty ----------------

    private static int dp(Context c, int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    /** Pionowa wizytówka. Gdy interactive = true, wiersze i przyciski uruchamiają akcje. */
    public View render(Activity a, boolean interactive) {
        int col = COLORS[color % COLORS.length];

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(a, 18));
        bg.setStroke(dp(a, 1), 0xFFDDDDDD);
        card.setBackground(bg);
        card.setElevation(dp(a, 4));
        card.setClipToOutline(true);

        // Kolorowy pas u góry
        FrameLayout top = new FrameLayout(a);
        GradientDrawable band = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{col, darker(col)});
        float r = dp(a, 18);
        band.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        top.setBackground(band);
        card.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 90)));

        // Logo w kółku, zachodzące na pas
        FrameLayout logoWrap = new FrameLayout(a);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Color.WHITE);
        circle.setStroke(dp(a, 3), col);
        logoWrap.setBackground(circle);
        if (icon == CUSTOM_LOGO && logo != null) {
            ImageView iv = new ImageView(a);
            iv.setImageBitmap(Bitmap.createScaledBitmap(logoBitmap(logo, col), LOGO_SIZE * 4, LOGO_SIZE * 4, false));
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(a, 70), dp(a, 70), Gravity.CENTER);
            logoWrap.addView(iv, lp);
        } else {
            TextView ic = new TextView(a);
            ic.setText(ICONS[icon % ICONS.length]);
            ic.setTextSize(46);
            ic.setGravity(Gravity.CENTER);
            logoWrap.addView(ic, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(a, 104), dp(a, 104));
        llp.gravity = Gravity.CENTER_HORIZONTAL;
        llp.topMargin = -dp(a, 52);
        card.addView(logoWrap, llp);

        TextView nm = new TextView(a);
        nm.setText(name.isEmpty() ? "Imię i nazwisko" : name);
        nm.setTextSize(24);
        nm.setTypeface(Typeface.DEFAULT_BOLD);
        nm.setTextColor(name.isEmpty() ? 0xFFAAAAAA : 0xFF212121);
        nm.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.topMargin = dp(a, 10);
        card.addView(nm, np);

        if (!title.isEmpty()) {
            TextView tt = new TextView(a);
            tt.setText(title);
            tt.setTextSize(15);
            tt.setTextColor(col);
            tt.setGravity(Gravity.CENTER);
            card.addView(tt, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        View line = new View(a);
        line.setBackgroundColor(col);
        LinearLayout.LayoutParams lineP = new LinearLayout.LayoutParams(dp(a, 60), dp(a, 3));
        lineP.gravity = Gravity.CENTER_HORIZONTAL;
        lineP.topMargin = dp(a, 14);
        lineP.bottomMargin = dp(a, 8);
        card.addView(line, lineP);

        addRow(a, card, "📞", phone, col, interactive ? () -> open(a, "tel:" + phone.replace(" ", "")) : null);
        addRow(a, card, "✉️", email, col, interactive ? () -> open(a, "mailto:" + email) : null);
        addRow(a, card, "📍", address, col, interactive ? () -> open(a, "geo:0,0?q=" + Uri.encode(address)) : null);
        addRow(a, card, "🌐", www, col, interactive ? () -> open(a, www.matches("(?i)^https?://.*") ? www : "https://" + www) : null);

        if (interactive) {
            LinearLayout btns = new LinearLayout(a);
            btns.setOrientation(LinearLayout.VERTICAL);
            btns.setPadding(dp(a, 16), dp(a, 8), dp(a, 16), 0);
            if (!phone.isEmpty()) {
                LinearLayout row = new LinearLayout(a);
                row.addView(actionButton(a, "📞 Zadzwoń", col, () -> open(a, "tel:" + phone.replace(" ", ""))),
                        new LinearLayout.LayoutParams(0, dp(a, 46), 1));
                View gap = new View(a);
                row.addView(gap, new LinearLayout.LayoutParams(dp(a, 8), 1));
                row.addView(actionButton(a, "💬 SMS", col, () -> open(a, "sms:" + phone.replace(" ", ""))),
                        new LinearLayout.LayoutParams(0, dp(a, 46), 1));
                btns.addView(row);
            }
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 46));
            sp.topMargin = dp(a, 8);
            btns.addView(actionButton(a, "👤 Zapisz w kontaktach", darker(col), () -> saveContact(a)), sp);
            card.addView(btns);
        }

        View pad = new View(a);
        card.addView(pad, new LinearLayout.LayoutParams(1, dp(a, 20)));
        return card;
    }

    private interface Act { void run(); }

    private static void addRow(Activity a, LinearLayout card, String emoji, String value, int col, Act act) {
        if (value == null || value.isEmpty()) return;
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(a, 22), dp(a, 8), dp(a, 22), dp(a, 8));
        TextView e = new TextView(a);
        e.setText(emoji);
        e.setTextSize(18);
        row.addView(e, new LinearLayout.LayoutParams(dp(a, 36), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = new TextView(a);
        v.setText(value);
        v.setTextSize(16);
        v.setTextColor(act != null ? col : 0xFF333333);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (act != null) row.setOnClickListener(x -> act.run());
        card.addView(row);
    }

    private static Button actionButton(Activity a, String text, int col, Act act) {
        Button b = new Button(a);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        GradientDrawable g = new GradientDrawable();
        g.setColor(col);
        g.setCornerRadius(dp(a, 23));
        b.setBackground(g);
        b.setOnClickListener(v -> act.run());
        return b;
    }

    private static int darker(int c) {
        return Color.rgb((int) (Color.red(c) * 0.7), (int) (Color.green(c) * 0.7), (int) (Color.blue(c) * 0.7));
    }

    private static void open(Activity a, String uri) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(uri)));
        } catch (Exception e) {
            Toast.makeText(a, "Brak aplikacji do otwarcia: " + uri, Toast.LENGTH_SHORT).show();
        }
    }

    private void saveContact(Activity a) {
        Intent i = new Intent(ContactsContract.Intents.Insert.ACTION);
        i.setType(ContactsContract.RawContacts.CONTENT_TYPE);
        i.putExtra(ContactsContract.Intents.Insert.NAME, name);
        if (!phone.isEmpty()) i.putExtra(ContactsContract.Intents.Insert.PHONE, phone);
        if (!email.isEmpty()) i.putExtra(ContactsContract.Intents.Insert.EMAIL, email);
        if (!address.isEmpty()) i.putExtra(ContactsContract.Intents.Insert.POSTAL, address);
        if (!title.isEmpty()) i.putExtra(ContactsContract.Intents.Insert.COMPANY, title);
        if (!www.isEmpty()) i.putExtra(ContactsContract.Intents.Insert.NOTES, www);
        try {
            a.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(a, "Nie znaleziono aplikacji Kontakty.", Toast.LENGTH_SHORT).show();
        }
    }
}
