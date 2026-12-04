package org.sourcestore.android;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class SignaturesTest {
    private static final String FIRST = "ab".repeat(32);
    private static final String SECOND = "12".repeat(32);

    @Test public void normalizesCaseSeparatorsAndSignerOrder() {
        String display = String.join(":", java.util.Collections.nCopies(32, "AB"));
        assertEquals(FIRST, Signatures.fingerprint(" " + display + " "));
        assertTrue(Signatures.matches(List.of(display, SECOND), List.of(SECOND, FIRST)));
    }

    @Test public void failsClosedOnInvalidOrMissingPins() {
        assertThrows(IllegalArgumentException.class, () -> Signatures.fingerprint("gg".repeat(32)));
        assertThrows(IllegalArgumentException.class, () -> Signatures.fingerprint("a:" + FIRST.substring(1)));
        assertFalse(Signatures.matches(List.of(FIRST), List.of("ab")));
        assertFalse(Signatures.matches(List.of(), List.of()));
    }

    @Test public void rejectsDifferentSignerAndUnexpectedAdditionalSigner() {
        assertFalse(Signatures.matches(List.of(FIRST), List.of(SECOND)));
        assertFalse(Signatures.matches(List.of(FIRST), List.of(FIRST, SECOND)));
    }
}
