package dev.notune.transcribe;

import android.text.InputType;
import android.view.inputmethod.EditorInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Developer mode: what a text field tells keyboards about itself, in words
 * ("text · short message · multi-line · no suggestions · Send"), shown when
 * it gets the keyboard, to see why the keyboard behaves as it does in an
 * app. Read from the field's input type and options only; never stored.
 */
final class FieldInfo {
    private FieldInfo() {}

    static String describe(int inputType, int imeOptions) {
        List<String> parts = new ArrayList<>();
        int cls = inputType & InputType.TYPE_MASK_CLASS;
        int variation = inputType & InputType.TYPE_MASK_VARIATION;
        switch (cls) {
            case InputType.TYPE_CLASS_TEXT:
                parts.add("text");
                String v = textVariation(variation);
                if (v != null) parts.add(v);
                if ((inputType & InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0) parts.add("all capitals");
                if ((inputType & InputType.TYPE_TEXT_FLAG_CAP_WORDS) != 0) parts.add("capital words");
                if ((inputType & InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0) parts.add("capital sentences");
                if ((inputType & InputType.TYPE_TEXT_FLAG_AUTO_CORRECT) != 0) parts.add("auto-correct");
                if ((inputType & InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE) != 0) parts.add("own completions");
                if ((inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0) parts.add("multi-line");
                if ((inputType & InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) != 0) parts.add("keyboard multi-line");
                if ((inputType & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0) parts.add("no suggestions");
                break;
            case InputType.TYPE_CLASS_NUMBER:
                parts.add("number");
                break;
            case InputType.TYPE_CLASS_PHONE:
                parts.add("phone");
                break;
            case InputType.TYPE_CLASS_DATETIME:
                parts.add("date/time");
                break;
            default:
                parts.add("no type (" + inputType + ")");
        }
        if ((imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) parts.add("no learning");
        String action = action(imeOptions & EditorInfo.IME_MASK_ACTION);
        if (action != null) parts.add(action);
        parts.add(String.format(java.util.Locale.ROOT, "0x%x", inputType));
        return String.join(" · ", parts);
    }

    private static String textVariation(int variation) {
        switch (variation) {
            case InputType.TYPE_TEXT_VARIATION_URI: return "web address";
            case InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS: return "e-mail address";
            case InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT: return "e-mail subject";
            case InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE: return "short message";
            case InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE: return "long message";
            case InputType.TYPE_TEXT_VARIATION_PERSON_NAME: return "person name";
            case InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS: return "postal address";
            case InputType.TYPE_TEXT_VARIATION_PASSWORD: return "password";
            case InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD: return "visible password";
            case InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT: return "web text";
            case InputType.TYPE_TEXT_VARIATION_FILTER: return "filter";
            case InputType.TYPE_TEXT_VARIATION_PHONETIC: return "phonetic";
            case InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS: return "web e-mail address";
            case InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD: return "web password";
            default: return null;
        }
    }

    private static String action(int action) {
        switch (action) {
            case EditorInfo.IME_ACTION_GO: return "Go";
            case EditorInfo.IME_ACTION_SEARCH: return "Search";
            case EditorInfo.IME_ACTION_SEND: return "Send";
            case EditorInfo.IME_ACTION_NEXT: return "Next";
            case EditorInfo.IME_ACTION_DONE: return "Done";
            case EditorInfo.IME_ACTION_PREVIOUS: return "Previous";
            default: return null;
        }
    }
}
