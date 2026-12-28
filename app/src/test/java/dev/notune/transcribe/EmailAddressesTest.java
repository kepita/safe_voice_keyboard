package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The address being typed, and the known ones it may become. */
public class EmailAddressesTest {
    private static final List<String> KNOWN = Arrays.asList("jean.dupont@example.org", "Anna@example.nl", "an@example.com");

    @Test
    public void theAddressBeingTyped() {
        assertEquals("", EmailAddresses.typed(null));
        assertEquals("", EmailAddresses.typed(""));
        assertEquals("an", EmailAddresses.typed("an"));
        assertEquals("after another recipient", "je", EmailAddresses.typed("an@example.com, je"));
        assertEquals("je", EmailAddresses.typed("an@example.com;je"));
        assertEquals("", EmailAddresses.typed("an@example.com "));
    }

    @Test
    public void thoseThatGoOnWithIt() {
        assertEquals("all of them for nothing yet", KNOWN, EmailAddresses.startingWith(KNOWN, ""));
        assertEquals(Arrays.asList("Anna@example.nl", "an@example.com"), EmailAddresses.startingWith(KNOWN, "An"));
        assertEquals(Collections.singletonList("jean.dupont@example.org"), EmailAddresses.startingWith(KNOWN, "jean.dupont@"));
        assertEquals("not the one already there", Collections.emptyList(),
                EmailAddresses.startingWith(KNOWN, "an@example.com"));
        assertEquals(Collections.emptyList(), EmailAddresses.startingWith(KNOWN, "paul"));
    }

    @Test
    public void howItIsSoFar() {
        assertEquals(EmailAddresses.Check.NONE, EmailAddresses.check(null));
        assertEquals(EmailAddresses.Check.NONE, EmailAddresses.check("an@example.com, "));
        assertEquals(EmailAddresses.Check.NO_AT, EmailAddresses.check("anna"));
        assertEquals(EmailAddresses.Check.NO_END, EmailAddresses.check("anna@example"));
        assertEquals(EmailAddresses.Check.OK, EmailAddresses.check("paul@example.org, anna@example.nl"));
    }
}
