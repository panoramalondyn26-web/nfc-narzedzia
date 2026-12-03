package pl.nfc.narzedzia;

import android.nfc.Tag;
import android.nfc.tech.NfcA;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Niskopoziomowa obsługa tagów NFC Forum Type 2 (NTAG21x, MIFARE Ultralight / EV1)
 * przez surowe komendy NfcA: GET_VERSION, READ, WRITE, PWD_AUTH.
 */
public final class Type2 {

    public static final class Chip {
        public final String name;
        public final int userStart = 4;
        public final int userEnd;      // ostatnia strona danych użytkownika
        public final int cfgPage;      // strona CFG0, -1 jeśli brak hasła
        public final int totalPages;

        Chip(String name, int userEnd, int cfgPage, int totalPages) {
            this.name = name; this.userEnd = userEnd; this.cfgPage = cfgPage; this.totalPages = totalPages;
        }

        public int userBytes() { return (userEnd - userStart + 1) * 4; }
        public boolean supportsPassword() { return cfgPage > 0; }
    }

    private Type2() {}

    public static boolean isType2(Tag tag) {
        NfcA a = NfcA.get(tag);
        return a != null && (a.getSak() & 0x7F) == 0x00;
    }

    /** Rozpoznaje układ komendą GET_VERSION. NfcA musi być połączone. */
    public static Chip identify(NfcA a) throws IOException {
        byte[] v = null;
        try {
            v = a.transceive(new byte[]{0x60});
        } catch (IOException e) {
            // stary Ultralight / Ultralight C nie zna GET_VERSION – tag przechodzi w stan HALT
            reconnect(a);
        }
        if (v != null && v.length >= 8) {
            int type = v[2] & 0xFF;
            int storage = v[6] & 0xFF;
            if (type == 0x04) {
                switch (storage) {
                    case 0x0B: return new Chip("NXP – NTAG210", 15, 0x10, 20);
                    case 0x0E: return new Chip("NXP – NTAG212", 35, 0x25, 41);
                    case 0x0F: return new Chip("NXP – NTAG213", 39, 0x29, 45);
                    case 0x11: return new Chip("NXP – NTAG215", 129, 0x83, 135);
                    case 0x13: return new Chip("NXP – NTAG216", 225, 0xE3, 231);
                }
            } else if (type == 0x03) {
                switch (storage) {
                    case 0x0B: return new Chip("NXP – MIFARE Ultralight EV1 (48 B)", 15, 0x10, 20);
                    case 0x0E: return new Chip("NXP – MIFARE Ultralight EV1 (128 B)", 35, 0x25, 41);
                }
            }
            return new Chip(String.format(Locale.ROOT, "Type 2 (wersja %s)", NfcUtil.hexCompact(v, 8)), 15, -1, 16);
        }
        // Rozróżnienie Ultralight vs Ultralight C: Ultralight C ma 48 stron
        try {
            a.transceive(new byte[]{0x30, 0x2B});
            return new Chip("NXP – MIFARE Ultralight C", 39, -1, 48);
        } catch (IOException e) {
            reconnect(a);
            return new Chip("NXP – MIFARE Ultralight", 15, -1, 16);
        }
    }

    private static void reconnect(NfcA a) {
        try { a.close(); } catch (Exception ignored) {}
        try { a.connect(); } catch (Exception ignored) {}
    }

    /** READ – zwraca 4 strony (16 B) od podanej. */
    public static byte[] read4(NfcA a, int page) throws IOException {
        return a.transceive(new byte[]{0x30, (byte) page});
    }

    public static byte[] readPage(NfcA a, int page) throws IOException {
        byte[] d = read4(a, page);
        byte[] p = new byte[4];
        System.arraycopy(d, 0, p, 0, 4);
        return p;
    }

    public static void writePage(NfcA a, int page, byte[] data) throws IOException {
        if (data.length != 4) throw new IllegalArgumentException("Strona ma 4 bajty");
        a.transceive(new byte[]{(byte) 0xA2, (byte) page, data[0], data[1], data[2], data[3]});
    }

    /** Odczyt całej pamięci (strona po stronie, do końca lub do pierwszego błędu). */
    public static byte[] dump(NfcA a, Chip c) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int page = 0;
        while (page < c.totalPages) {
            byte[] d;
            try {
                d = read4(a, page);
            } catch (IOException e) {
                if (page == 0) throw e;
                break; // obszar chroniony hasłem lub koniec pamięci
            }
            int n = Math.min(4, c.totalPages - page);
            out.write(d, 0, n * 4);
            page += 4;
        }
        return out.toByteArray();
    }

    // ---------- Hasło (NTAG21x / Ultralight EV1) ----------

    /** Hasło: 8 znaków hex = dokładnie te bajty, inaczej pierwsze 4 bajty SHA-256 tekstu. */
    public static byte[] passwordBytes(String pwd) {
        String p = pwd.trim();
        if (p.matches("(?i)[0-9a-f]{8}")) return NfcUtil.parseHex(p);
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(p.getBytes(StandardCharsets.UTF_8));
            return new byte[]{h[0], h[1], h[2], h[3]};
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static void authenticate(NfcA a, byte[] pwd) throws IOException, NfcUtil.UserError {
        try {
            a.transceive(new byte[]{0x1B, pwd[0], pwd[1], pwd[2], pwd[3]});
        } catch (IOException e) {
            throw new NfcUtil.UserError("Złe hasło (tag odrzucił uwierzytelnienie).");
        }
    }

    /** Czy tag jest chroniony hasłem (AUTH0 wskazuje istniejącą stronę). null = nie wiadomo. */
    public static Boolean isProtected(NfcA a, Chip c) {
        if (!c.supportsPassword()) return false;
        try {
            byte[] cfg0 = readPage(a, c.cfgPage);
            return (cfg0[3] & 0xFF) < c.totalPages;
        } catch (Exception e) {
            reconnect(a);
            return null;
        }
    }

    public static void setPassword(NfcA a, Chip c, byte[] pwd, boolean protectRead) throws IOException, NfcUtil.UserError {
        if (!c.supportsPassword()) throw new NfcUtil.UserError("Ten układ (" + c.name + ") nie obsługuje hasła.");
        Boolean prot = isProtected(a, c);
        if (prot == null || prot) throw new NfcUtil.UserError("Tag ma już hasło. Najpierw je usuń.");
        writePage(a, c.cfgPage + 2, pwd);                               // PWD
        writePage(a, c.cfgPage + 3, new byte[]{0x00, 0x00, 0x00, 0x00}); // PACK
        byte[] cfg1 = readPage(a, c.cfgPage + 1);
        if (protectRead) cfg1[0] = (byte) (cfg1[0] | 0x80); else cfg1[0] = (byte) (cfg1[0] & 0x7F);
        writePage(a, c.cfgPage + 1, cfg1);
        byte[] cfg0 = readPage(a, c.cfgPage);
        cfg0[3] = 0x04;                                                  // AUTH0: chroń od strony 4
        writePage(a, c.cfgPage, cfg0);
    }

    public static void removePassword(NfcA a, Chip c, byte[] pwd) throws IOException, NfcUtil.UserError {
        if (!c.supportsPassword()) throw new NfcUtil.UserError("Ten układ (" + c.name + ") nie obsługuje hasła.");
        authenticate(a, pwd);
        byte[] cfg0 = readPage(a, c.cfgPage);
        cfg0[3] = (byte) 0xFF;                                           // AUTH0: wyłącz ochronę
        writePage(a, c.cfgPage, cfg0);
        byte[] cfg1 = readPage(a, c.cfgPage + 1);
        cfg1[0] = (byte) (cfg1[0] & 0x7F);
        writePage(a, c.cfgPage + 1, cfg1);
        writePage(a, c.cfgPage + 2, new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
    }

    // ---------- Zapis NDEF na surowo (działa też na tagach z hasłem) ----------

    public static void writeNdef(NfcA a, Chip c, byte[] ndef) throws IOException, NfcUtil.UserError {
        ByteArrayOutputStream tlv = new ByteArrayOutputStream();
        tlv.write(0x03);
        if (ndef.length < 0xFF) {
            tlv.write(ndef.length);
        } else {
            tlv.write(0xFF);
            tlv.write((ndef.length >> 8) & 0xFF);
            tlv.write(ndef.length & 0xFF);
        }
        tlv.write(ndef, 0, ndef.length);
        tlv.write(0xFE);
        while (tlv.size() % 4 != 0) tlv.write(0x00);
        byte[] data = tlv.toByteArray();
        if (data.length > c.userBytes())
            throw new NfcUtil.UserError("Za dużo danych: " + data.length + " B, a tag mieści " + c.userBytes() + " B.");
        for (int i = 0; i < data.length / 4; i++) {
            byte[] p = new byte[4];
            System.arraycopy(data, i * 4, p, 0, 4);
            writePage(a, c.userStart + i, p);
        }
    }

    /** Wyzerowanie całej pamięci użytkownika + pusta wiadomość NDEF. */
    public static void formatMemory(NfcA a, Chip c) throws IOException {
        byte[] zero = {0, 0, 0, 0};
        for (int p = c.userStart + 1; p <= c.userEnd; p++) writePage(a, p, zero);
        writePage(a, c.userStart, new byte[]{0x03, 0x00, (byte) 0xFE, 0x00});
    }

    /** Zapis stron użytkownika ze zrzutu innego tagu. */
    public static int writeUserPagesFromDump(NfcA a, Chip c, byte[] dump) throws IOException, NfcUtil.UserError {
        int srcPages = dump.length / 4;
        int last = Math.min(c.userEnd, srcPages - 1);
        if (last < c.userStart) throw new NfcUtil.UserError("Zrzut nie zawiera danych użytkownika.");
        int n = 0;
        for (int p = c.userStart; p <= last; p++) {
            byte[] d = new byte[4];
            System.arraycopy(dump, p * 4, d, 0, 4);
            writePage(a, p, d);
            n++;
        }
        return n;
    }

    /** Opis strony pamięci (jak w zrzucie). */
    public static String pageRole(Chip c, int page) {
        if (page == 0) return "UID0-UID2 / BCC0";
        if (page == 1) return "UID3-UID6";
        if (page == 2) return "BCC1 / INT / LOCK0-1";
        if (page == 3) return "OTP / CC";
        if (page <= c.userEnd) return "DANE";
        if (c.cfgPage > 0) {
            if (page == c.cfgPage - 1) return "DYN. LOCK";
            if (page == c.cfgPage) return "CFG0 (AUTH0)";
            if (page == c.cfgPage + 1) return "CFG1 (ACCESS)";
            if (page == c.cfgPage + 2) return "PWD";
            if (page == c.cfgPage + 3) return "PACK";
        }
        return "SYSTEM";
    }
}
