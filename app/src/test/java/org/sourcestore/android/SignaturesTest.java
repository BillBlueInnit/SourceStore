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

    @Test public void acceptsVerifiedV3LineageForChannelMatching() {
        var rotated = new Apks.Part(null, "test.rotated", 1, "1.0", List.of(FIRST), List.of(SECOND), null);
        assertTrue(Apks.matchesChannel(List.of(FIRST, SECOND), rotated));
        assertFalse(Apks.matchesChannel(List.of(FIRST, "34".repeat(32)), rotated));
        var nonRotated = new Apks.Part(null, "test.plain", 1, "1.0", List.of(FIRST), List.of(), null);
        assertFalse(Apks.matchesChannel(List.of(FIRST, SECOND), nonRotated));
    }
}
