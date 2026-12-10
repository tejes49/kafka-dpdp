package io.github.tejes49.dpdp.detect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The overlap rules and the PiiMatch record. */
class TextMatchingTest {

    private static final PiiMatch GSTIN = new PiiMatch(PiiType.GSTIN, 0, 15);
    private static final PiiMatch PAN_INSIDE = new PiiMatch(PiiType.PAN, 2, 12);

    @Test
    void gstinBeatsThePanInsideIt() {
        // Even if PAN were given the better priority, the longer GSTIN wins.
        assertEquals(List.of(GSTIN), TextMatching.resolveOverlaps(List.of(PAN_INSIDE, GSTIN),
                m -> m.type() == PiiType.PAN ? 0 : 1));
    }

    @Test
    void scannerOrderBreaksTiesBetweenEqualLengths() {
        PiiMatch aadhaar = new PiiMatch(PiiType.AADHAAR, 5, 17);
        PiiMatch phone = new PiiMatch(PiiType.PHONE, 5, 17);
        assertEquals(List.of(aadhaar), TextMatching.resolveOverlaps(List.of(phone, aadhaar),
                m -> m.type().ordinal()));
    }

    @Test
    void forEqualLengthAndPriorityTheLeftmostWins() {
        PiiMatch left = new PiiMatch(PiiType.PHONE, 0, 10);
        PiiMatch right = new PiiMatch(PiiType.PHONE, 5, 15);
        assertEquals(List.of(left), TextMatching.resolveOverlaps(List.of(right, left), m -> 0));
    }

    @Test
    void aShortMatchCanSurviveIfItOnlyOverlapsALoser() {
        // A [0,10) loses to B [5,20); C [0,4) does not touch B, so it is kept.
        PiiMatch a = new PiiMatch(PiiType.PHONE, 0, 10);
        PiiMatch b = new PiiMatch(PiiType.UPI, 5, 20);
        PiiMatch c = new PiiMatch(PiiType.PAN, 0, 4);
        assertEquals(List.of(c, b), TextMatching.resolveOverlaps(List.of(a, b, c), m -> 0));
    }

    @Test
    void matchesThatOnlyTouchAreBothKeptInTextOrder() {
        PiiMatch first = new PiiMatch(PiiType.PAN, 0, 10);
        PiiMatch second = new PiiMatch(PiiType.PHONE, 10, 20);
        assertEquals(List.of(first, second), TextMatching.resolveOverlaps(List.of(second, first), m -> 0));
    }

    @Test
    void piiMatchOverlapAndLength() {
        assertTrue(GSTIN.overlaps(PAN_INSIDE));
        assertTrue(PAN_INSIDE.overlaps(GSTIN));
        assertFalse(new PiiMatch(PiiType.PAN, 0, 10).overlaps(new PiiMatch(PiiType.PAN, 10, 12)));
        assertEquals(15, GSTIN.length());
    }

    @Test
    void piiMatchRejectsBadPositions() {
        assertThrows(NullPointerException.class, () -> new PiiMatch(null, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new PiiMatch(PiiType.PAN, -1, 1));
        assertThrows(IllegalArgumentException.class, () -> new PiiMatch(PiiType.PAN, 3, 3));
        assertThrows(IllegalArgumentException.class, () -> new PiiMatch(PiiType.PAN, 5, 2));
    }
}
