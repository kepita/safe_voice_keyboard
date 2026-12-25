package dev.notune.transcribe;

import android.view.inputmethod.EditorInfo;

/**
 * What kind of text field the keyboard is in, from what the field asks of
 * keyboards: an e-mail address, a web address, a search box, a password… and
 * what follows from it. ({@link FieldInfo} says it in words, for developer
 * mode.) Of the field's own settings only; its text is never looked at.
 */
final class FieldKind {
    private FieldKind() {}

    /**
     * privateImeOptions of a field that should open on the letters layout:
     * the dictionary's fields, where words are typed in their exact spelling.
     */
    static final String OPEN_ON_LETTERS = "dev.notune.transcribe.openOnLetters";

    /**
     * privateImeOptions of a field whose dictations are inserted as
     * transcribed, without the dictionary: its "Also heard as" field, where
     * a dictation shows how the speech model writes a word.
     */
    static final String RAW_DICTATION = "dev.notune.transcribe.rawDictation";

    /**
     * NordPass (a password manager). Its filter box doesn't say that it is one:
     * it asks for what any one-line field asks for (text, auto-correct, Done),
     * so its app is how it is known.
     */
    private static final String NORDPASS = "com.nordpass.android.app.password.manager";

    /**
     * Since Android 11 the keyboard also gets onStartInput for windows without
     * any text field (e.g. the launcher after pressing Home, or a browser
     * between page focus changes), with a placeholder EditorInfo. Text
     * committed there is silently lost, so it doesn't count as an editor.
     * Terminal-style views that really use TYPE_NULL still have a view id.
     */
    static boolean isTextEditor(EditorInfo info) {
        return info != null && !(info.inputType == android.text.InputType.TYPE_NULL
                && info.initialSelStart < 0 && info.fieldId == 0);
    }

    /** A field that asks for an e-mail address (a mail app's To field, a sign-in form). */
    static boolean isEmailField(EditorInfo info) {
        if (info == null) return false;
        int type = info.inputType;
        if ((type & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT) return false;
        int variation = type & EditorInfo.TYPE_MASK_VARIATION;
        return variation == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS;
    }

    /**
     * A web address field, such as Chrome's address bar: people type search
     * words there, so the keys suggest words; but nothing typed there is
     * learned or offered for My words.
     */
    static boolean isWebAddressField(EditorInfo info) {
        return info != null
                && (info.inputType & EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_TEXT
                && (info.inputType & EditorInfo.TYPE_MASK_VARIATION) == EditorInfo.TYPE_TEXT_VARIATION_URI;
    }

    /** The dictionary's "Also heard as" field: dictations go in as transcribed ({@link #RAW_DICTATION}). */
    static boolean isRawDictationField(EditorInfo info) {
        return info != null && RAW_DICTATION.equals(info.privateImeOptions);
    }

    /** A phone number field: the number pad has + in the comma's place. */
    static boolean isPhoneField(EditorInfo info) {
        return info != null && (info.inputType & EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_PHONE;
    }

    /** A number or phone number field: it opens on the number pad. */
    static boolean opensOnNumbers(EditorInfo info) {
        return isPhoneField(info) || info != null
                && (info.inputType & EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_NUMBER;
    }

    /**
     * A field where the keys suggest words: not an e-mail address, a password
     * or numbers. Also where the app asks for none (many apps say it on
     * ordinary text, such as Gemini's prompt box), and in a web address field
     * (search words; see {@link #isWebAddressField}).
     */
    static boolean suggestsWords(EditorInfo info) {
        return info != null && !isEmailField(info) && (!plainPunctuationField(info) || isWebAddressField(info));
    }

    /**
     * A field for text that is spoken and changed in place: tapping its words
     * selects them ({@link TapSelect}), and the Speak key says what it will
     * replace. Not an address, a password, numbers, or the dictionary's list
     * of spellings.
     */
    static boolean speaksInPlace(EditorInfo info) {
        return info != null && !isEmailField(info) && !plainPunctuationField(info) && !isRawDictationField(info);
    }

    /** A field words may be learned from: not an address, a password, numbers, or an incognito field. */
    static boolean learnsWords(EditorInfo info) {
        return info != null && !plainPunctuationField(info) && !isEmailField(info) && !isRawDictationField(info)
                && (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0;
    }

    /** A search box: the Search action on the enter key. */
    static boolean isSearchField(EditorInfo info) {
        return (info.imeOptions & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_SEARCH;
    }

    /**
     * A box to filter a list: it says so, or it is one of NordPass's plain
     * one-line fields, which are all better typed ({@link #NORDPASS}).
     */
    static boolean isFilterField(EditorInfo info) {
        if (info == null || (info.inputType & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT) return false;
        int variation = info.inputType & EditorInfo.TYPE_MASK_VARIATION;
        if (variation == EditorInfo.TYPE_TEXT_VARIATION_FILTER) return true;
        int more = EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE | EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES;
        return NORDPASS.equals(info.packageName) && variation == EditorInfo.TYPE_TEXT_VARIATION_NORMAL
                && (info.inputType & more) == 0;
    }

    /** Fields better typed than spoken: a few letters to search or filter, an address, a password. */
    static boolean opensOnLetters(EditorInfo info) {
        if (info == null) return false;
        if (OPEN_ON_LETTERS.equals(info.privateImeOptions)) return true;
        int type = info.inputType;
        if ((type & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT) return false;
        int variation = type & EditorInfo.TYPE_MASK_VARIATION;
        return isFilterField(info)
                || variation == EditorInfo.TYPE_TEXT_VARIATION_URI
                || variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
                || variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD
                || isSearchField(info);
    }

    /** True for fields where a full stop is part of the text: web addresses, e-mail, passwords. */
    static boolean plainPunctuationField(EditorInfo info) {
        if (info == null) return false;
        int type = info.inputType;
        if ((type & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT) return true;
        int variation = type & EditorInfo.TYPE_MASK_VARIATION;
        return variation == EditorInfo.TYPE_TEXT_VARIATION_URI
                || variation == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                || variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
                || variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD;
    }

    /**
     * A field that takes a capital at a sentence's start: not an address, a
     * password, a filter, or a search box that doesn't ask for capitals.
     */
    static boolean capitalsField(EditorInfo info) {
        if (info == null || plainPunctuationField(info) || isFilterField(info)) return false;
        // A search box ("whatsapp", "mar") only if it asks for capitals itself.
        return !isSearchField(info) || (info.inputType & EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0;
    }
}
