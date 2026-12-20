package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** Which copied clips are offered for one tap ({@link ClipOffer}). */
public class ClipOfferTest {
    private static final long NOW = 1_800_000_000_000L;

    private static ClipOffer offer(String clip, boolean sensitive, long ago) {
        return ClipOffer.of(clip, sensitive, NOW - ago, NOW, null);
    }

    @Test
    public void codesAreOffered() {
        ClipOffer o = offer("482913", false, 10_000);
        assertNotNull(o);
        assertEquals("482913", o.text);
        assertEquals("📋 482 913", o.label);
        assertEquals("1234", offer("1234", false, 0).text);
        assertEquals("📋 1234 5678", offer("1234 5678", false, 0).label);
        // Spaces and hyphens as the sender wrote them are left out of what goes in.
        assertEquals("482913", offer(" 482-913 ", false, 0).text);
        assertEquals("AB12CD", offer("AB-12CD", false, 0).text);
    }

    @Test
    public void wordsTextAndLongNumbersAreNot() {
        assertNull(offer("Bonjour", false, 0));
        assertNull(offer("See you at 5", false, 0));
        assertNull(offer("123", false, 0));
        assertNull(offer("123456789", false, 0));
        assertNull(offer("0612345678", false, 0));
        assertNull(offer("", false, 0));
        assertNull(offer(null, false, 0));
    }

    @Test
    public void sensitiveClipsAreMasked() {
        assertEquals(ClipOffer.MASK, offer("731045", true, 0).label);
        assertEquals("731045", offer("731045", true, 0).text);
        // A password from a password manager: offered too, masked.
        ClipOffer p = offer("c0rrect-Horse!", true, 0);
        assertNotNull(p);
        assertEquals(ClipOffer.MASK, p.label);
        assertEquals("c0rrect-Horse!", p.text);
        assertNull(offer("line one\nline two", true, 0));
    }

    @Test
    public void onlyForFiveMinutes() {
        assertNotNull(offer("482913", false, 5 * 60_000L - 1));
        assertNull(offer("482913", false, 5 * 60_000L + 1));
        assertEquals(NOW - 1000 + ClipOffer.FRESH_MS, offer("482913", false, 1000).until);
        // No copy time known: not offered.
        assertNull(ClipOffer.of("482913", false, 0, NOW, null));
    }

    @Test
    public void onlyUntilUsed() {
        ClipOffer o = offer("482913", false, 1000);
        assertNull(ClipOffer.of("482913", false, NOW - 1000, NOW, o.id));
        // The same code copied again later is a new clip.
        assertNotNull(ClipOffer.of("482913", false, NOW - 10, NOW, o.id));
    }

    @Test
    public void emailAddressesForEmailFields() {
        ClipOffer e = ClipOffer.email("jean.dupont@gmail.com", false, NOW - 1000, NOW, null);
        assertNotNull(e);
        assertEquals("jean.dupont@gmail.com", e.text);
        assertEquals("📋 jean.dupont@gmail.com", e.label);
        assertEquals("marie@orange.fr", ClipOffer.email(" mailto:marie@orange.fr ", false, NOW, NOW, null).text);
        assertNull(ClipOffer.email("write to jean@gmail.com", false, NOW, NOW, null));
        assertNull(ClipOffer.email("jean@gmail", false, NOW, NOW, null));
        assertNull(ClipOffer.email("jean.dupont@gmail.com", false, NOW - ClipOffer.FRESH_MS - 1, NOW, null));
        assertNull(ClipOffer.email("jean.dupont@gmail.com", false, NOW - 1000, NOW, e.id));
        // Not a code either.
        assertNull(ClipOffer.of("jean.dupont@gmail.com", false, NOW, NOW, null));
    }
}
