package io.github.tejes49.dpdp.detect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class VerhoeffTest {

    // Checksum-valid SAMPLE Aadhaar number, not a real person's.
    private static final String SAMPLE = "234567890124";

    @Test
    void knownExamplesFromTheLiterature() {
        // Classic published examples: 236 -> 3, 12345 -> 1, 142857 -> 0
        assertEquals(3, Verhoeff.checkDigit("236"));
        assertEquals(1, Verhoeff.checkDigit("12345"));
        assertEquals(0, Verhoeff.checkDigit("142857"));
        assertTrue(Verhoeff.isValid("2363"));
        assertTrue(Verhoeff.isValid("123451"));
        assertTrue(Verhoeff.isValid("1428570"));
    }

    @Test
    void sampleAadhaarIsValid() {
        assertTrue(Verhoeff.isValid(SAMPLE));
        assertEquals(4, Verhoeff.checkDigit("23456789012"));
    }

    @Test
    void checkDigitAlwaysMakesAValidNumber() {
        for (int n = 0; n < 1000; n++) {
            String body = String.valueOf(n * 7919L + 100000);
            assertTrue(Verhoeff.isValid(body + Verhoeff.checkDigit(body)), body);
        }
    }

    @Test
    void catchesEverySingleDigitTypo() {
        for (int pos = 0; pos < SAMPLE.length(); pos++) {
            for (char d = '0'; d <= '9'; d++) {
                if (d == SAMPLE.charAt(pos)) {
                    continue;
                }
                String typo = SAMPLE.substring(0, pos) + d + SAMPLE.substring(pos + 1);
                assertFalse(Verhoeff.isValid(typo), typo);
            }
        }
    }

    @Test
    void catchesEverySwapOfNeighbouringDigits() {
        for (int pos = 0; pos < SAMPLE.length() - 1; pos++) {
            char a = SAMPLE.charAt(pos);
            char b = SAMPLE.charAt(pos + 1);
            if (a == b) {
                continue;
            }
            String swapped = SAMPLE.substring(0, pos) + b + a + SAMPLE.substring(pos + 2);
            assertFalse(Verhoeff.isValid(swapped), swapped);
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"12a4", " 2363", "-1"})
    void nonDigitInputIsNotValid(String input) {
        assertFalse(Verhoeff.isValid(input));
    }

    @Test
    void checkDigitRejectsNonDigits() {
        assertThrows(IllegalArgumentException.class, () -> Verhoeff.checkDigit("12x"));
        assertThrows(IllegalArgumentException.class, () -> Verhoeff.checkDigit(""));
    }
}
