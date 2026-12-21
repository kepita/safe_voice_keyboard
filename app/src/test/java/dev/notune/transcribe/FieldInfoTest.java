package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;

import android.text.InputType;
import android.view.inputmethod.EditorInfo;

import org.junit.Test;

/** Developer mode's description of a field. */
public class FieldInfoTest {

    @Test
    public void aChatField() {
        int type = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        assertEquals("text · short message · capital sentences · multi-line · no suggestions · Send · 0xa4041",
                FieldInfo.describe(type, EditorInfo.IME_ACTION_SEND));
    }

    @Test
    public void otherFields() {
        assertEquals("number · Done · 0x2", FieldInfo.describe(InputType.TYPE_CLASS_NUMBER, EditorInfo.IME_ACTION_DONE));
        assertEquals("text · password · no learning · 0x81", FieldInfo.describe(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING));
        assertEquals("no type (0) · 0x0", FieldInfo.describe(0, 0));
    }
}
