package pl.nfc.narzedzia;

import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.nfc.tech.MifareClassic;
import android.nfc.tech.MifareUltralight;
import android.nfc.tech.Ndef;
import android.nfc.tech.NfcA;
import android.nfc.tech.NfcB;
import android.nfc.tech.NfcF;
import android.nfc.tech.NfcV;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;

/** Pomocnicze funkcje: opis tagu, dekodowanie rekordów NDEF, tworzenie rekordów. */
public final class NfcUtil {

    private NfcUtil() {}

    /** Błąd z czytelnym komunikatem dla użytkownika. */
    public static class UserError extends Exception {
        public UserError(String m) { super(m); }
    }

    /** "04 A2:ff-10" -> bajty. */
    public static byte[] parseHex(String s) {
        String h = s.replaceAll("(?i)0x", "").replaceAll("[^0-9A-Fa-f]", "");
        if (h.length() % 2 != 0) throw new IllegalArgumentException("Nieparzysta liczba znaków hex");
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    public static String hex(byte[] b) {
        if (b == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i++) {
            if (i > 0) sb.append(':');
            sb.append(String.format(Locale.ROOT, "%02X", b[i]));
        }
        return sb.toString();
    }

    public static String hexCompact(byte[] b, int max) {
        if (b == null) return "";
        StringBuilder sb = new StringBuilder();
        int n = Math.min(b.length, max);
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.ROOT, "%02X", b[i]));
        }
        if (b.length > max) sb.append(" …");
        return sb.toString();
    }

    private static String shortTech(String t) {
        return t.substring(t.lastIndexOf('.') + 1);
    }

    /** Pełny opis tagu do pokazania na ekranie. */
    public static String describeTag(Tag tag) {
        StringBuilder sb = new StringBuilder();
        sb.append("🆔 UID: ").append(hex(tag.getId())).append('\n');

        StringBuilder techs = new StringBuilder();
        for (String t : tag.getTechList()) {
            if (techs.length() > 0) techs.append(", ");
            techs.append(shortTech(t));
        }
        sb.append("🔧 Technologie: ").append(techs).append('\n');

        NfcA nfcA = NfcA.get(tag);
        if (nfcA != null) {
            sb.append("📡 Standard: ISO 14443-A\n");
            sb.append("   ATQA: ").append(hex(nfcA.getAtqa()))
              .append("   SAK: ").append(String.format(Locale.ROOT, "0x%02X", nfcA.getSak())).append('\n');
        }
        if (NfcB.get(tag) != null) sb.append("📡 Standard: ISO 14443-B\n");
        if (NfcF.get(tag) != null) sb.append("📡 Standard: JIS 6319-4 (FeliCa)\n");
        NfcV nfcV = NfcV.get(tag);
        if (nfcV != null) sb.append("📡 Standard: ISO 15693 (NFC-V)\n");

        MifareClassic mc = null;
        try { mc = MifareClassic.get(tag); } catch (Exception ignored) {}
        if (mc != null) {
            String type;
            switch (mc.getType()) {
                case MifareClassic.TYPE_CLASSIC: type = "Classic"; break;
                case MifareClassic.TYPE_PLUS: type = "Plus"; break;
                case MifareClassic.TYPE_PRO: type = "Pro"; break;
                default: type = "nieznany";
            }
            sb.append("💳 MIFARE ").append(type).append(", ")
              .append(mc.getSize()).append(" B, sektory: ").append(mc.getSectorCount())
              .append(", bloki: ").append(mc.getBlockCount()).append('\n');
        }
        MifareUltralight mu = MifareUltralight.get(tag);
        if (mu != null) {
            String type;
            switch (mu.getType()) {
                case MifareUltralight.TYPE_ULTRALIGHT: type = "Ultralight / NTAG"; break;
                case MifareUltralight.TYPE_ULTRALIGHT_C: type = "Ultralight C"; break;
                default: type = "Ultralight (nieznany)";
            }
            sb.append("🏷️ Układ: MIFARE ").append(type).append('\n');
        }
        IsoDep iso = IsoDep.get(tag);
        if (iso != null) {
            sb.append("💳 IsoDep (karta procesorowa, np. płatnicza / legitymacja)\n");
        }

        Ndef ndef = Ndef.get(tag);
        if (ndef != null) {
            sb.append("📄 Typ NDEF: ").append(ndefType(ndef.getType())).append('\n');
            sb.append("💾 Pojemność: ").append(ndef.getMaxSize()).append(" bajtów\n");
            sb.append(ndef.isWritable() ? "✏️ Zapisywalny: TAK\n" : "🔒 Zapisywalny: NIE (zablokowany)\n");
            sb.append(ndef.canMakeReadOnly() ? "🔐 Można zablokować na stałe: TAK\n" : "🔐 Można zablokować na stałe: NIE\n");
        } else if (Arrays.asList(tag.getTechList()).contains("android.nfc.tech.NdefFormatable")) {
            sb.append("📄 Tag niesformatowany (pusty) – można go sformatować w zakładce „Więcej”.\n");
        } else {
            sb.append("📄 Tag nie obsługuje NDEF (nie da się na nim zapisać tekstu/linku).\n");
        }
        return sb.toString();
    }

    public static String ndefType(String t) {
        if (t == null) return "?";
        switch (t) {
            case Ndef.NFC_FORUM_TYPE_1: return "NFC Forum Type 1";
            case Ndef.NFC_FORUM_TYPE_2: return "NFC Forum Type 2 (NTAG/Ultralight)";
            case Ndef.NFC_FORUM_TYPE_3: return "NFC Forum Type 3 (FeliCa)";
            case Ndef.NFC_FORUM_TYPE_4: return "NFC Forum Type 4";
            case Ndef.MIFARE_CLASSIC: return "MIFARE Classic";
            default: return shortTech(t);
        }
    }

    /** Opis wszystkich rekordów wiadomości NDEF. */
    public static String describeMessage(NdefMessage msg) {
        if (msg == null) return "📭 Tag jest pusty (brak danych NDEF).";
        NdefRecord[] recs = msg.getRecords();
        if (recs.length == 1 && recs[0].getTnf() == NdefRecord.TNF_EMPTY) {
            return "📭 Tag jest pusty (wyczyszczony).";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Rekordów: ").append(recs.length)
          .append("   Rozmiar danych: ").append(msg.toByteArray().length).append(" B\n");
        for (int i = 0; i < recs.length; i++) {
            sb.append("\n── Rekord ").append(i + 1).append(" ──\n");
            sb.append(describeRecord(recs[i]));
        }
        return sb.toString();
    }

    private static final String[] TNF_NAMES = {"Empty (0x00)", "NFC Well Known (0x01)", "Media type (0x02)",
            "Absolute URI (0x03)", "NFC External (0x04)", "Unknown (0x05)", "Unchanged (0x06)", "Reserved (0x07)"};

    /** Opis rekordu z danymi technicznymi (format, typ, payload). */
    public static String describeRecordDetailed(NdefRecord r) {
        StringBuilder sb = new StringBuilder(describeRecord(r));
        short tnf = r.getTnf();
        if (tnf == NdefRecord.TNF_EMPTY) return sb.toString();
        byte[] p = r.getPayload();
        sb.append("   Format: ").append(tnf >= 0 && tnf < 8 ? TNF_NAMES[tnf] : String.valueOf(tnf)).append('\n');
        sb.append("   Typ: ").append(new String(r.getType(), StandardCharsets.US_ASCII));
        if (tnf == NdefRecord.TNF_WELL_KNOWN && Arrays.equals(r.getType(), NdefRecord.RTD_URI) && p.length > 0) {
            sb.append(String.format(Locale.ROOT, "   (prefiks 0x%02X)", p[0]));
        }
        sb.append('\n');
        sb.append("   Payload: ").append(p.length).append(" B\n   ").append(hexCompact(p, 48)).append('\n');
        return sb.toString();
    }

    public static String describeRecord(NdefRecord r) {
        short tnf = r.getTnf();
        byte[] type = r.getType();
        byte[] payload = r.getPayload();
        try {
            if (tnf == NdefRecord.TNF_EMPTY) return "Pusty rekord\n";
            if (tnf == NdefRecord.TNF_UNKNOWN) return "❔ Nieznany typ (" + payload.length + " B)\n";
            if (tnf == NdefRecord.TNF_WELL_KNOWN && Arrays.equals(type, NdefRecord.RTD_TEXT)) {
                int status = payload[0];
                Charset cs = (status & 0x80) == 0 ? StandardCharsets.UTF_8 : StandardCharsets.UTF_16;
                int langLen = status & 0x3F;
                String lang = new String(payload, 1, langLen, StandardCharsets.US_ASCII);
                String text = new String(payload, 1 + langLen, payload.length - 1 - langLen, cs);
                return "📝 Tekst (" + lang + "):\n" + text + "\n";
            }
            if ((tnf == NdefRecord.TNF_WELL_KNOWN && Arrays.equals(type, NdefRecord.RTD_URI))
                    || tnf == NdefRecord.TNF_ABSOLUTE_URI) {
                String uri = String.valueOf(r.toUri());
                String icon = "🔗 Link";
                if (uri.startsWith("tel:")) icon = "📞 Telefon";
                else if (uri.startsWith("mailto:")) icon = "✉️ E-mail";
                else if (uri.startsWith("sms:")) icon = "💬 SMS";
                else if (uri.startsWith("geo:")) icon = "📍 Lokalizacja";
                return icon + ":\n" + uri + "\n";
            }
            if (tnf == NdefRecord.TNF_WELL_KNOWN && Arrays.equals(type, NdefRecord.RTD_SMART_POSTER)) {
                return "📰 Smart Poster:\n" + describeMessage(new NdefMessage(payload)) + "\n";
            }
            if (tnf == NdefRecord.TNF_MIME_MEDIA) {
                String mime = new String(type, StandardCharsets.US_ASCII);
                if (mime.equals("application/vnd.wfa.wsc")) {
                    return "📶 Konfiguracja Wi-Fi\n" + parseWifi(payload);
                }
                if (mime.equals("application/vnd.bluetooth.ep.oob") && payload.length >= 8) {
                    StringBuilder mac = new StringBuilder();
                    for (int k = 7; k >= 2; k--) {
                        mac.append(String.format(Locale.ROOT, "%02X", payload[k]));
                        if (k > 2) mac.append(':');
                    }
                    return "🔵 Bluetooth: " + mac + "\n";
                }
                if (mime.equals("text/vcard") || mime.equals("text/x-vcard")) {
                    return "👤 Kontakt (vCard):\n" + new String(payload, StandardCharsets.UTF_8)
                            .replace("BEGIN:VCARD", "").replace("END:VCARD", "").replaceAll("VERSION:[^\\n]*\\n?", "").trim() + "\n";
                }
                if (mime.startsWith("text/")) {
                    return "📄 " + mime + ":\n" + new String(payload, StandardCharsets.UTF_8) + "\n";
                }
                return "📦 Dane MIME: " + mime + " (" + payload.length + " B)\n" + hexCompact(payload, 64) + "\n";
            }
            if (tnf == NdefRecord.TNF_EXTERNAL_TYPE) {
                String t = new String(type, StandardCharsets.US_ASCII);
                if (t.equalsIgnoreCase(Card.DOMAIN + ":" + Tasks.TYPE)) {
                    java.util.List<Tasks.Task> ts = Tasks.decode(payload);
                    StringBuilder tb = new StringBuilder("⚡ Zadania (" + ts.size() + "):\n");
                    for (Tasks.Task tk : ts) tb.append("• ").append(tk.label()).append('\n');
                    return tb.toString();
                }
                if (t.equalsIgnoreCase(Card.DOMAIN + ":" + Card.TYPE)) {
                    Card c = Card.decode(payload);
                    return "🪪 Wizytówka" + (c != null ? ": " + c.name + (c.title.isEmpty() ? "" : " – " + c.title) : "") + "\n";
                }
                if (t.equals("android.com:pkg")) {
                    return "📱 Uruchom aplikację: " + new String(payload, StandardCharsets.UTF_8) + "\n";
                }
                return "🧩 Typ zewnętrzny: " + t + "\n" + hexCompact(payload, 64) + "\n";
            }
        } catch (Exception e) {
            // przejdź do opisu surowego
        }
        return "Surowy rekord TNF=" + tnf + " typ=" + new String(type, StandardCharsets.US_ASCII)
                + "\n" + hexCompact(payload, 64) + "\n";
    }

    private static String parseWifi(byte[] p) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        try {
            while (i + 4 <= p.length) {
                int id = ((p[i] & 0xFF) << 8) | (p[i + 1] & 0xFF);
                int len = ((p[i + 2] & 0xFF) << 8) | (p[i + 3] & 0xFF);
                i += 4;
                if (id == 0x100E) { // Credential – zagnieżdżone pola
                    sb.append(parseWifi(Arrays.copyOfRange(p, i, i + len)));
                } else if (id == 0x1045) {
                    sb.append("   Sieć (SSID): ").append(new String(p, i, len, StandardCharsets.UTF_8)).append('\n');
                } else if (id == 0x1027) {
                    sb.append("   Hasło: ").append(new String(p, i, len, StandardCharsets.UTF_8)).append('\n');
                }
                i += len;
            }
        } catch (Exception ignored) {}
        return sb.toString();
    }

    // ---------- Tworzenie rekordów ----------

    public static NdefRecord textRecord(String text) {
        byte[] lang = "pl".getBytes(StandardCharsets.US_ASCII);
        byte[] t = text.getBytes(StandardCharsets.UTF_8);
        byte[] payload = new byte[1 + lang.length + t.length];
        payload[0] = (byte) lang.length;
        System.arraycopy(lang, 0, payload, 1, lang.length);
        System.arraycopy(t, 0, payload, 1 + lang.length, t.length);
        return new NdefRecord(NdefRecord.TNF_WELL_KNOWN, NdefRecord.RTD_TEXT, new byte[0], payload);
    }

    public static NdefRecord uriRecord(String uri) {
        return NdefRecord.createUri(uri);
    }

    public static NdefRecord wifiRecord(String ssid, String password) {
        return wifiRecord(ssid, password, password == null || password.isEmpty() ? 0 : 1);
    }

    /** security: 0 = otwarta, 1 = WPA2-Personal (AES), 2 = WPA/WPA2-Personal (AES/TKIP). */
    public static NdefRecord wifiRecord(String ssid, String password, int security) {
        java.io.ByteArrayOutputStream cred = new java.io.ByteArrayOutputStream();
        boolean open = security == 0;
        writeTlv(cred, 0x1026, new byte[]{0x01});                                  // Network index
        writeTlv(cred, 0x1045, ssid.getBytes(StandardCharsets.UTF_8));            // SSID
        writeTlv(cred, 0x1003, open ? new byte[]{0x00, 0x01} : security == 2 ? new byte[]{0x00, 0x22} : new byte[]{0x00, 0x20});
        writeTlv(cred, 0x100F, open ? new byte[]{0x00, 0x01} : security == 2 ? new byte[]{0x00, 0x0C} : new byte[]{0x00, 0x08});
        writeTlv(cred, 0x1027, open ? new byte[0] : password.getBytes(StandardCharsets.UTF_8)); // Key
        writeTlv(cred, 0x1020, new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        writeTlv(out, 0x100E, cred.toByteArray());
        return NdefRecord.createMime("application/vnd.wfa.wsc", out.toByteArray());
    }

    public static NdefRecord vcardRecord(String name, String phone, String email, String org, String address, String url) {
        StringBuilder v = new StringBuilder("BEGIN:VCARD\nVERSION:3.0\n");
        v.append("FN:").append(name).append('\n');
        String[] parts = name.trim().split("\\s+", 2);
        v.append("N:").append(parts.length > 1 ? parts[1] : "").append(';').append(parts[0]).append(";;;\n");
        if (!phone.isEmpty()) v.append("TEL:").append(phone).append('\n');
        if (!email.isEmpty()) v.append("EMAIL:").append(email).append('\n');
        if (!org.isEmpty()) v.append("ORG:").append(org).append('\n');
        if (!address.isEmpty()) v.append("ADR:;;").append(address).append(";;;;\n");
        if (!url.isEmpty()) v.append("URL:").append(url).append('\n');
        v.append("END:VCARD");
        return NdefRecord.createMime("text/vcard", v.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Rekord parowania Bluetooth (OOB) z adresu MAC. */
    public static NdefRecord bluetoothRecord(String mac) throws UserError {
        byte[] m;
        try { m = parseHex(mac); } catch (Exception e) { m = new byte[0]; }
        if (m.length != 6) throw new UserError("Adres MAC musi mieć 6 bajtów, np. C5:A3:12:F2:54:42");
        byte[] p = new byte[8];
        p[0] = 8; p[1] = 0;
        for (int i = 0; i < 6; i++) p[2 + i] = m[5 - i];
        return NdefRecord.createMime("application/vnd.bluetooth.ep.oob", p);
    }

    public static NdefRecord mimeRecord(String mime, String data) {
        return NdefRecord.createMime(mime.trim(), data.getBytes(StandardCharsets.UTF_8));
    }

    /** Krótka, jednowierszowa etykieta rekordu (do list). */
    public static String shortLabel(NdefRecord r) {
        String d = describeRecord(r).trim();
        String[] lines = d.split("\n");
        String head = lines[0].replace(":", "");
        String val = lines.length > 1 ? lines[1] : "";
        if (val.length() > 60) val = val.substring(0, 60) + "…";
        return val.isEmpty() ? head : head + ": " + val;
    }

    private static void writeTlv(java.io.ByteArrayOutputStream o, int id, byte[] v) {
        o.write((id >> 8) & 0xFF);
        o.write(id & 0xFF);
        o.write((v.length >> 8) & 0xFF);
        o.write(v.length & 0xFF);
        o.write(v, 0, v.length);
    }

    /** Wiadomość "pusta" – używana do kasowania tagu. */
    public static NdefMessage emptyMessage() {
        return new NdefMessage(new NdefRecord(NdefRecord.TNF_EMPTY, null, null, null));
    }
}
