package pl.nfc.narzedzia;

import android.net.Uri;
import android.nfc.NdefRecord;

import java.util.ArrayList;
import java.util.List;

/** Wszystkie rodzaje rekordów do zapisu: ikona, opis, pola formularza i sposób zbudowania. */
public final class Records {

    public interface Builder { NdefRecord build(String[] v) throws Exception; }

    public static final class Type {
        public final String emoji, name, desc, category;
        public final Field[] fields;
        public final Builder builder;

        Type(String category, String emoji, String name, String desc, Builder b, Field... fields) {
            this.category = category; this.emoji = emoji; this.name = name; this.desc = desc; this.builder = b; this.fields = fields;
        }
    }

    public static final String[] SOCIAL = {"Facebook", "Instagram", "TikTok", "X (Twitter)", "YouTube",
            "LinkedIn", "Snapchat", "Telegram", "WhatsApp (numer)", "GitHub", "Threads", "Pinterest"};
    public static final String[] SEARCH = {"Google", "YouTube", "Mapy Google", "Wikipedia (PL)", "DuckDuckGo", "Allegro", "Amazon"};
    public static final String[] WIFI_SEC = {"WPA2-Personal (AES)", "WPA/WPA2-Personal (AES/TKIP)", "Otwarta (bez hasła)"};

    public static final List<Type> ALL = new ArrayList<>();

    static {
        String P = "Podstawowe", K = "Kontakt", M = "Mapy i miejsca", S = "Sieci i internet", Z = "Zaawansowane";

        add(P, "📝", "Tekst", "Dowolny tekst", v -> NfcUtil.textRecord(v[0]), Field.edit("Wpisz tekst", Field.MULTI));
        add(P, "🔗", "Link / URL", "Strona internetowa", v -> NfcUtil.uriRecord(web(v[0])), Field.edit("np. www.google.pl", Field.URI));
        add(P, "🎬", "Wideo", "Link do filmu (YouTube itp.)", v -> NfcUtil.uriRecord(web(v[0])), Field.edit("Link do filmu, np. youtu.be/…", Field.URI));
        add(P, "📁", "Plik", "Link do pliku (PDF, zdjęcie…)", v -> NfcUtil.uriRecord(web(v[0])), Field.edit("Link do pliku, np. https://…/plik.pdf", Field.URI));
        add(P, "📱", "Aplikacja", "Otwiera aplikację na telefonie", v -> NdefRecord.createApplicationRecord(v[0]), Field.app("Nazwa pakietu, np. com.spotify.music"));
        add(P, "🔍", "Wyszukiwanie", "Link do wyników wyszukiwania",
                v -> NfcUtil.uriRecord(searchUrl(Integer.parseInt(v[0]), v[1])), Field.choice("Wyszukiwarka", SEARCH), Field.edit("Czego szukać?", Field.TEXT));

        add(K, "👤", "Kontakt", "Wizytówka vCard (imię, telefon…)",
                v -> NfcUtil.vcardRecord(v[0], v[1], v[2], v[3], v[4], v[5]),
                Field.edit("Imię i nazwisko", Field.NAME), Field.opt("Telefon", Field.PHONE), Field.opt("E-mail", Field.MAIL),
                Field.opt("Firma", Field.TEXT), Field.opt("Adres", Field.TEXT), Field.opt("Strona www", Field.URI));
        add(K, "📞", "Telefon", "Dzwoni pod numer", v -> NfcUtil.uriRecord("tel:" + v[0].replace(" ", "")), Field.edit("Numer, np. +48123456789", Field.PHONE));
        add(K, "💬", "SMS", "Przygotowuje SMS", v -> NfcUtil.uriRecord("sms:" + v[0].replace(" ", "") + (v[1].isEmpty() ? "" : "?body=" + Uri.encode(v[1]))),
                Field.edit("Numer telefonu", Field.PHONE), Field.opt("Treść", Field.TEXT));
        add(K, "✉️", "E-mail", "Przygotowuje wiadomość e-mail", v -> NfcUtil.uriRecord(mailto(v[0], v[1], v[2])),
                Field.edit("Adres e-mail", Field.MAIL), Field.opt("Temat", Field.TEXT), Field.opt("Treść", Field.TEXT));
        add(K, "🆘", "Informacje alarmowe (ICE)", "Dane na wypadek nagłej sytuacji",
                v -> NfcUtil.textRecord("🆘 W NAGŁYM WYPADKU (ICE)\nImię i nazwisko: " + v[0]
                        + (v[1].isEmpty() ? "" : "\nKontakt alarmowy: " + v[1])
                        + (v[2].isEmpty() ? "" : "\nTelefon alarmowy: " + v[2])
                        + (v[3].isEmpty() ? "" : "\nGrupa krwi: " + v[3])
                        + (v[4].isEmpty() ? "" : "\nUwagi (alergie, leki): " + v[4])),
                Field.edit("Twoje imię i nazwisko", Field.NAME), Field.opt("Osoba do kontaktu", Field.NAME),
                Field.opt("Telefon alarmowy", Field.PHONE), Field.opt("Grupa krwi", Field.PLAIN), Field.opt("Alergie / leki / uwagi", Field.MULTI));

        add(M, "📍", "Lokalizacja", "Punkt na mapie (współrzędne)", v -> NfcUtil.uriRecord("geo:" + num(v[0]) + "," + num(v[1])),
                Field.edit("Szerokość, np. 52.2297", Field.NUM), Field.edit("Długość, np. 21.0122", Field.NUM));
        add(M, "📌", "Własna lokalizacja", "Punkt na mapie z nazwą",
                v -> NfcUtil.uriRecord("geo:" + num(v[0]) + "," + num(v[1]) + "?q=" + num(v[0]) + "," + num(v[1]) + "(" + Uri.encode(v[2]) + ")"),
                Field.edit("Szerokość", Field.NUM), Field.edit("Długość", Field.NUM), Field.edit("Nazwa miejsca", Field.TEXT));
        add(M, "🏠", "Adres", "Pokazuje adres na mapie", v -> NfcUtil.uriRecord("geo:0,0?q=" + Uri.encode(v[0])), Field.edit("Adres", Field.TEXT));
        add(M, "🧭", "Nawigacja do celu", "Uruchamia nawigację w Mapach Google",
                v -> NfcUtil.uriRecord("https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(v[0])
                        + "&travelmode=" + new String[]{"driving", "walking", "transit", "bicycling"}[Integer.parseInt(v[1])]),
                Field.edit("Adres celu", Field.TEXT), Field.choice("Jak?", "Samochodem", "Pieszo", "Komunikacją", "Rowerem"));
        add(M, "🗺️", "Szukaj w pobliżu", "Np. „apteka” koło podanego miejsca",
                v -> NfcUtil.uriRecord("geo:" + num(v[1]) + "," + num(v[2]) + "?q=" + Uri.encode(v[0])),
                Field.edit("Czego szukać, np. apteka", Field.TEXT), Field.edit("Szerokość", Field.NUM), Field.edit("Długość", Field.NUM));
        add(M, "👁️", "Street View", "Widok ulicy we współrzędnych",
                v -> NfcUtil.uriRecord("https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=" + num(v[0]) + "," + num(v[1])),
                Field.edit("Szerokość", Field.NUM), Field.edit("Długość", Field.NUM));

        add(S, "👥", "Sieć społecznościowa", "Profil na Facebooku, Instagramie…",
                v -> NfcUtil.uriRecord(socialUrl(Integer.parseInt(v[0]), v[1].replace("@", "").trim())),
                Field.choice("Serwis", SOCIAL), Field.edit("Nazwa użytkownika (bez @) lub numer", Field.PLAIN));
        add(S, "📶", "Sieć Wi-Fi", "Łączy z Wi-Fi po przyłożeniu", v -> {
                    int sec = Integer.parseInt(v[1]);
                    int s = sec == 2 ? 0 : sec == 1 ? 2 : 1;
                    if (s != 0 && v[2].length() < 8) throw new NfcUtil.UserError("Hasło Wi-Fi musi mieć co najmniej 8 znaków.");
                    return NfcUtil.wifiRecord(v[0], s == 0 ? "" : v[2], s);
                }, Field.edit("Nazwa sieci (SSID)", Field.PLAIN), Field.choice("Zabezpieczenie", WIFI_SEC), Field.opt("Hasło Wi-Fi", Field.PWD));
        add(S, "🔵", "Bluetooth", "Parowanie z urządzeniem (adres MAC)", v -> NfcUtil.bluetoothRecord(v[0]), Field.edit("Adres MAC, np. C5:A3:12:F2:54:42", Field.PLAIN));
        add(S, "₿", "Bitcoin", "Adres portfela (płatność)",
                v -> NfcUtil.uriRecord("bitcoin:" + v[0].trim() + (v[1].isEmpty() ? "" : "?amount=" + num(v[1]))
                        + (v[2].isEmpty() ? "" : (v[1].isEmpty() ? "?" : "&") + "message=" + Uri.encode(v[2]))),
                Field.edit("Adres portfela", Field.PLAIN), Field.opt("Kwota BTC (opcjonalnie)", Field.NUM), Field.opt("Opis (opcjonalnie)", Field.TEXT));

        add(Z, "🧷", "Własny URI", "Dowolny adres, np. spotify:… albo myapp://…", v -> NfcUtil.uriRecord(v[0].trim()), Field.edit("URI", Field.URI));
        add(Z, "📦", "Dane (MIME)", "Własny typ danych", v -> {
                    if (!v[0].contains("/")) throw new NfcUtil.UserError("Typ MIME ma postać typ/podtyp, np. text/plain.");
                    return NfcUtil.mimeRecord(v[0], v[1]);
                }, Field.edit("Typ MIME, np. text/plain", Field.PLAIN), Field.edit("Dane", Field.MULTI));
    }

    private static void add(String cat, String emoji, String name, String desc, Builder b, Field... f) {
        ALL.add(new Type(cat, emoji, name, desc, b, f));
    }

    static String web(String a) {
        a = a.trim();
        return a.matches("(?i)^[a-z][a-z0-9+.-]*:.*") ? a : "https://" + a;
    }

    static String num(String s) {
        String n = s.trim().replace(',', '.');
        Double.parseDouble(n); // sprawdzenie
        return n;
    }

    static String mailto(String to, String subject, String body) {
        StringBuilder u = new StringBuilder("mailto:" + to.trim());
        String sep = "?";
        if (!subject.isEmpty()) { u.append(sep).append("subject=").append(Uri.encode(subject)); sep = "&"; }
        if (!body.isEmpty()) u.append(sep).append("body=").append(Uri.encode(body));
        return u.toString();
    }

    static String socialUrl(int which, String user) {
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
            case 9: return "https://github.com/" + user;
            case 10: return "https://www.threads.net/@" + user;
            default: return "https://www.pinterest.com/" + user;
        }
    }

    static String searchUrl(int which, String q) {
        String e = Uri.encode(q);
        switch (which) {
            case 1: return "https://www.youtube.com/results?search_query=" + e;
            case 2: return "https://www.google.com/maps/search/?api=1&query=" + e;
            case 3: return "https://pl.wikipedia.org/w/index.php?search=" + e;
            case 4: return "https://duckduckgo.com/?q=" + e;
            case 5: return "https://allegro.pl/listing?string=" + e;
            case 6: return "https://www.amazon.pl/s?k=" + e;
            default: return "https://www.google.com/search?q=" + e;
        }
    }
}
