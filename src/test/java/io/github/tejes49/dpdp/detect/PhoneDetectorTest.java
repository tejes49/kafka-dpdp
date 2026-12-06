package io.github.tejes49.dpdp.detect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class PhoneDetectorTest {

    private final PiiDetector detector = new PhoneDetector();

    @Test
    void typeIsPhone() {
        assertEquals(PiiType.PHONE, detector.type());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "9876543210",
        "98765 43210",
        "98765-43210",
        "+919876543210",
        "+91 9876543210",
        "+91-98765-43210",
        "919876543210",
        "09876543210",
        "  9876543210  ",
    })
    void matchesValidMobileNumbers(String value) {
        assertTrue(detector.matches(value), value);
    }

    @Test
    void matchesEveryAllowedFirstDigit() {
        for (char first = '6'; first <= '9'; first++) {
            assertTrue(detector.matches(first + "876543210"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"5876543210", "1876543210", "0876543210", "+91 5876543210"})
    void rejectsNumbersNotStartingWith6To9(String value) {
        assertFalse(detector.matches(value), value);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "987654321",        // 9 digits
        "98765432100",      // 11 digits, no valid prefix
        "+92 9876543210",   // other country
        "+91  9876543210",  // two spaces
        "9876 543 210",     // wrong grouping
        "98765.43210",      // dot separator
        "987654321O",       // letter O instead of zero
        "call 9876543210",  // only contains a number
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
