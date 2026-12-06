package io.github.tejes49.dpdp.detect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class AadhaarDetectorTest {

    // All numbers here are SAMPLE numbers built with a valid checksum, not real people's.
    private final PiiDetector detector = new AadhaarDetector();

    @Test
    void typeIsAadhaar() {
        assertEquals(PiiType.AADHAAR, detector.type());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "234567890124",      // plain
        "2345 6789 0124",    // spaces
        "2345-6789-0124",    // hyphens
        "  234567890124  ",  // surrounding spaces are ignored
    })
    void matchesValidAadhaar(String value) {
        assertTrue(detector.matches(value), value);
    }

    @Test
    void matchesNumbersStartingWithEveryAllowedDigit() {
        for (char first = '2'; first <= '9'; first++) {
            String body = first + "1234567890";
            String aadhaar = body + Verhoeff.checkDigit(body);
            assertTrue(detector.matches(aadhaar), aadhaar);
        }
    }

    @Test
    void rejectsNumbersStartingWith0Or1EvenWithValidChecksum() {
        for (char first = '0'; first <= '1'; first++) {
            String body = first + "1234567890";
            String number = body + Verhoeff.checkDigit(body);
            assertTrue(Verhoeff.isValid(number), "precondition: checksum is valid");
            assertFalse(detector.matches(number), number);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "234567890123",          // wrong check digit
        "234567890142",          // last two digits swapped
        "23456789012",           // 11 digits
        "2345678901240",         // 13 digits
        "2345 6789-0124",        // mixed separators
        "2345  6789  0124",      // double spaces
        "234 5678 90124",        // wrong grouping
        "23456789012A",          // letter
        "my aadhaar is 234567890124", // only contains it
        "+234567890124",
    })
    void rejectsInvalidValues(String value) {
        assertFalse(detector.matches(value), value);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsNullAndBlank(String value) {
        assertFalse(detector.matches(value));
    }
}
