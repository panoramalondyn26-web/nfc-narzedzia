package pl.nfc.narzedzia;

import android.content.Context;
import android.nfc.cardemulation.HostApduService;
import android.os.Bundle;
import android.util.Base64;

import java.util.Arrays;

/**
 * Emulacja tagu NFC Forum Type 4 z wiadomością NDEF (Host Card Emulation).
 * Inny telefon przyłożony do tego odczyta dane jak ze zwykłego tagu.
 */
public class EmulatorService extends HostApduService {

    private static final byte[] OK = {(byte) 0x90, 0x00};
    private static final byte[] NOT_FOUND = {0x6A, (byte) 0x82};
    private static final byte[] WRONG = {0x6A, (byte) 0x86};
    private static final byte[] AID = {(byte) 0xD2, 0x76, 0x00, 0x00, (byte) 0x85, 0x01, 0x01};

    private static volatile boolean active = false;
    private static volatile byte[] ndef = new byte[0];
    public static volatile int readCount = 0;

    private int selected = 0; // 0 = nic, 1 = aplikacja, 2 = CC, 3 = plik NDEF

    public static void start(Context c, byte[] message) {
        ndef = message;
        active = true;
        readCount = 0;
        c.getSharedPreferences("emulacja", MODE_PRIVATE).edit()
                .putString("ndef", Base64.encodeToString(message, Base64.NO_WRAP)).apply();
    }

    public static void stop() { active = false; }

    public static boolean isActive() { return active; }

    private byte[] ndefFile() {
        byte[] f = new byte[ndef.length + 2];
        f[0] = (byte) ((ndef.length >> 8) & 0xFF);
        f[1] = (byte) (ndef.length & 0xFF);
        System.arraycopy(ndef, 0, f, 2, ndef.length);
        return f;
    }

    private byte[] ccFile() {
        int max = Math.max(ndef.length + 2, 0x0100);
        return new byte[]{
                0x00, 0x0F,             // długość CC
                0x20,                   // wersja 2.0
                0x00, (byte) 0xF6,      // MLe
                0x00, (byte) 0xF6,      // MLc
                0x04, 0x06,             // TLV pliku NDEF
                (byte) 0xE1, 0x04,      // ID pliku
                (byte) ((max >> 8) & 0xFF), (byte) (max & 0xFF),
                0x00,                   // odczyt: wolny
                (byte) 0xFF             // zapis: zabroniony
        };
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    @Override
    public byte[] processCommandApdu(byte[] apdu, Bundle extras) {
        if (!active || apdu == null || apdu.length < 4) return NOT_FOUND;
        int ins = apdu[1] & 0xFF;
        int p1 = apdu[2] & 0xFF, p2 = apdu[3] & 0xFF;

        if (ins == 0xA4) { // SELECT
            int lc = apdu.length > 4 ? apdu[4] & 0xFF : 0;
            byte[] data = apdu.length >= 5 + lc ? Arrays.copyOfRange(apdu, 5, 5 + lc) : new byte[0];
            if (p1 == 0x04) {
                if (Arrays.equals(data, AID)) { selected = 1; return OK; }
                return NOT_FOUND;
            }
            if (data.length == 2 && data[0] == (byte) 0xE1 && data[1] == 0x03) { selected = 2; return OK; }
            if (data.length == 2 && data[0] == (byte) 0xE1 && data[1] == 0x04) { selected = 3; return OK; }
            return NOT_FOUND;
        }

        if (ins == 0xB0) { // READ BINARY
            byte[] file = selected == 2 ? ccFile() : selected == 3 ? ndefFile() : null;
            if (file == null) return NOT_FOUND;
            int offset = (p1 << 8) | p2;
            int le = apdu.length > 4 ? apdu[4] & 0xFF : 0;
            if (le == 0) le = 256;
            if (offset > file.length) return WRONG;
            int end = Math.min(file.length, offset + le);
            if (selected == 3 && end == file.length) readCount++;
            return concat(Arrays.copyOfRange(file, offset, end), OK);
        }
        return new byte[]{0x6D, 0x00}; // nieobsługiwana komenda
    }

    @Override
    public void onDeactivated(int reason) {
        selected = 0;
    }
}
