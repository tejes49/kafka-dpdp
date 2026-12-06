package io.github.tejes49.dpdp.detect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class PanDetectorTest {

    // All PANs here are made-up SAMPLE values, not real people's.
    private final PiiDetector detector = new PanDetector();

    @Test
    void typeIsPan() {
        assertEquals(PiiType.PAN, detector.type());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ABCPE1234F", "abcpe1234f", "  ABCPE1234F  "})
    void matchesValidPan(String value) {
        assertTrue(detector.matches(value), value);
    }

    @Test
    void matchesEveryAllowedHolderType() {
        for (char holder : "ABCFGHJLPT".toCharArray()) {
            String pan = "ABC" + holder + "E1234F";
            assertTrue(detector.matches(pan), pan);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ABCDE1234F", "ABCKE1234F", "ABCZE1234F"})
    void rejectsUnknownHolderType(String value) {
        assertFalse(detector.matches(value), value);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "ABCPE1234",     // 9 characters
        "ABCPE12345F",   // 5 digits
        "ABCPE123F4",    // digit and letter swapped
        "1BCPE1234F",    // digit where a letter should be
        "ABCPE 1234F",   // space inside
        "PAN ABCPE1234F" // only contains a PAN
    })
    void rejectsWrongShape(String value) {
        assertFalse(detector.matches(value), value);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsNullAndBlank(String value) {
        assertFalse(detector.matches(value));
    }
}
