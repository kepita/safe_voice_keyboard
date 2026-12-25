package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.text.InputType;
import android.view.inputmethod.EditorInfo;

import org.junit.Test;

/** What the keyboard makes of the fields apps have, by what each asks of keyboards. */
public class FieldKindTest {

    private static final int TEXT = InputType.TYPE_CLASS_TEXT;
    private static final int CAPS = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;

    private static EditorInfo field(int inputType, int action) {
        EditorInfo info = new EditorInfo();
        info.inputType = inputType;
        info.imeOptions = action;
        return info;
    }

    private static EditorInfo field(int inputType) {
        return field(inputType, EditorInfo.IME_ACTION_NONE);
    }

    private static EditorInfo text(int variation) {
        return field(TEXT | variation);
    }

    private static EditorInfo ours(String privateImeOptions) {
        EditorInfo info = field(TEXT);
        info.privateImeOptions = privateImeOptions;
        return info;
    }

    /** One line per field: marks bare, capitals, suggestions, opens on letters, opens on numbers. */
    private static String traits(EditorInfo info) {
        return (FieldKind.plainPunctuationField(info) ? "bare " : "") + (FieldKind.capitalsField(info) ? "capitals " : "")
                + (FieldKind.suggestsWords(info) ? "suggests " : "") + (FieldKind.opensOnLetters(info) ? "letters" : "")
                + (FieldKind.opensOnNumbers(info) ? "numbers" : "");
    }

    @Test
    public void aMessageIsSpoken() {
        assertEquals("capitals suggests ", traits(text(InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE)));
        assertEquals("capitals suggests ", traits(field(TEXT | CAPS | InputType.TYPE_TEXT_FLAG_MULTI_LINE)));
        assertEquals("capitals suggests ", traits(field(TEXT, EditorInfo.IME_ACTION_SEND)));
    }

    @Test
    public void noSuggestionsOnOrdinaryTextIsIgnored() {
        // Gemini's prompt box says it.
        assertEquals("capitals suggests ", traits(field(TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)));
    }

    @Test
    public void searchBoxesOpenOnLettersWithoutCapitals() {
        assertEquals("suggests letters", traits(field(TEXT, EditorInfo.IME_ACTION_SEARCH)));
        assertEquals("suggests letters", traits(text(InputType.TYPE_TEXT_VARIATION_FILTER)));
        // Unless the box asks for capitals itself.
        assertEquals("capitals suggests letters", traits(field(TEXT | CAPS, EditorInfo.IME_ACTION_SEARCH)));
    }

    /** "text · auto-correct · Done · 0x8001": what any one-line field may say. */
    @Test
    public void nordPasssFilterOpensOnLetters() {
        int plain = TEXT | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT;
        EditorInfo filter = field(plain, EditorInfo.IME_ACTION_DONE);
        assertEquals(0x8001, filter.inputType);
        filter.packageName = "com.nordpass.android.app.password.manager";
        assertEquals("suggests letters", traits(filter));
        // Its secure notes are spoken.
        filter.inputType = plain | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
        assertEquals("capitals suggests ", traits(filter));
        // Elsewhere it may be anything: a name, a title, something for a list.
        EditorInfo other = field(plain, EditorInfo.IME_ACTION_DONE);
        assertEquals("capitals suggests ", traits(other));
        other.packageName = "com.example.lists";
        assertEquals("capitals suggests ", traits(other));
    }

    @Test
    public void aWebAddressSuggestsWordsButGetsBareMarks() {
        EditorInfo chrome = field(TEXT | InputType.TYPE_TEXT_VARIATION_URI, EditorInfo.IME_ACTION_GO);
        assertTrue(FieldKind.isWebAddressField(chrome));
        assertEquals("bare suggests letters", traits(chrome));
    }

    @Test
    public void emailAddresses() {
        for (int v : new int[]{InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS}) {
            assertTrue(FieldKind.isEmailField(text(v)));
            // Opens on the Speak screen: it has your addresses.
            assertEquals("bare ", traits(text(v)));
        }
        // Its subject is ordinary text.
        assertFalse(FieldKind.isEmailField(text(InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT)));
        assertEquals("capitals suggests ", traits(text(InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT)));
    }

    @Test
    public void passwordsNeverSuggest() {
        for (int v : new int[]{InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD}) {
            assertEquals("bare letters", traits(text(v)));
        }
    }

    @Test
    public void numbersAndPhones() {
        assertEquals("bare numbers", traits(field(InputType.TYPE_CLASS_NUMBER)));
        assertEquals("bare numbers", traits(field(InputType.TYPE_CLASS_PHONE)));
        assertTrue(FieldKind.isPhoneField(field(InputType.TYPE_CLASS_PHONE)));
        assertFalse(FieldKind.isPhoneField(field(InputType.TYPE_CLASS_NUMBER)));
        // A number's variation has the same value as an address's: only text has addresses.
        EditorInfo pin = field(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        assertFalse(FieldKind.isWebAddressField(pin));
        assertFalse(FieldKind.isEmailField(pin));
        assertEquals("bare numbers", traits(pin));
    }

    @Test
    public void theDictionarysOwnFields() {
        assertEquals("capitals suggests letters", traits(ours(FieldKind.OPEN_ON_LETTERS)));
        assertFalse(FieldKind.isRawDictationField(ours(FieldKind.OPEN_ON_LETTERS)));
        assertTrue(FieldKind.isRawDictationField(ours(FieldKind.RAW_DICTATION)));
        assertEquals("capitals suggests ", traits(ours(FieldKind.RAW_DICTATION)));
    }

    @Test
    public void noFieldAtAll() {
        assertEquals("", traits(null));
        assertFalse(FieldKind.isEmailField(null));
        assertFalse(FieldKind.isWebAddressField(null));
        assertFalse(FieldKind.isPhoneField(null));
        assertFalse(FieldKind.isRawDictationField(null));
        assertFalse(FieldKind.isTextEditor(null));
        // The placeholder Android sends for a window without a text field.
        EditorInfo home = field(InputType.TYPE_NULL);
        home.initialSelStart = -1;
        home.fieldId = 0;
        assertFalse(FieldKind.isTextEditor(home));
        // A terminal: no type either, but a view of its own.
        home.fieldId = 7;
        assertTrue(FieldKind.isTextEditor(home));
        assertTrue(FieldKind.isTextEditor(field(TEXT)));
    }
}
