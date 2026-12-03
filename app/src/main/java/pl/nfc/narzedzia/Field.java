package pl.nfc.narzedzia;

import android.text.InputType;

/** Opis pola formularza (rekordu lub zadania). */
public final class Field {
    public static final int EDIT = 0, CHOICE = 1, APP = 2;

    public final int kind;
    public final String hint;
    public final int input;
    public final String[] options;
    public final boolean optional;

    private Field(int kind, String hint, int input, String[] options, boolean optional) {
        this.kind = kind; this.hint = hint; this.input = input; this.options = options; this.optional = optional;
    }

    public static final int TEXT = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    public static final int MULTI = TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
    public static final int PLAIN = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
    public static final int URI = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI;
    public static final int MAIL = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;
    public static final int PHONE = InputType.TYPE_CLASS_PHONE;
    public static final int NUM = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED;
    public static final int INT = InputType.TYPE_CLASS_NUMBER;
    public static final int PWD = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
    public static final int NAME = TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME;

    public static Field edit(String hint, int input) { return new Field(EDIT, hint, input, null, false); }
    public static Field opt(String hint, int input) { return new Field(EDIT, hint, input, null, true); }
    public static Field choice(String hint, String... options) { return new Field(CHOICE, hint, 0, options, false); }
    public static Field app(String hint) { return new Field(APP, hint, PLAIN, null, false); }
}
