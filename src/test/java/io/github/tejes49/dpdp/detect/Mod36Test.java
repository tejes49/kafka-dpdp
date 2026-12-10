package io.github.tejes49.dpdp.detect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class Mod36Test {

    private static final String CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    // Made-up SAMPLE GSTIN (built from the sample PAN ABCPE1234F), not a real one.
    private static final String SAMPLE = "27ABCPE1234F1ZB";

    @Test
    void sampleHasTheExpectedCheckCharacter() {
        // Check character computed independently (by hand-written script) and here: they must agree.
        assertEquals('B', Mod36.checkChar("27ABCPE1234F1Z"));
        assertTrue(Mod36.isValid(SAMPLE));
    }

    @Test
    void workedExampleFromTheExplanation() {
        // "A1": A=10 (x1) -> 10; 1 (x2) -> 2; sum 12; 36 - 12 = 24 = 'O'
        assertEquals('O', Mod36.checkChar("A1"));
        // "Z": Z=35 (x1) -> 35; 36 - 35 = 1
        assertEquals('1', Mod36.checkChar("Z"));
        // "0Z": 0 (x1) -> 0; Z=35 (x2) = 70 -> 70/36 + 70%36 = 1 + 34 = 35; 36 - 35 = 1
        assertEquals('1', Mod36.checkChar("0Z"));
    }

    @Test
    void checkCharAlwaysMakesAValidValue() {
        for (int n = 0; n < 2000; n++) {
            String body = Integer.toString(n * 7919 + 36 * 36 * 36, 36).toUpperCase();
            assertTrue(Mod36.isValid(body + Mod36.checkChar(body)), body);
        }
    }

    @Test
    void catchesEverySingleMistypedCharacter() {
        for (int pos = 0; pos < SAMPLE.length(); pos++) {
            for (char c : CHARS.toCharArray()) {
                if (c == SAMPLE.charAt(pos)) {
                    continue;
                }
                String typo = SAMPLE.substring(0, pos) + c + SAMPLE.substring(pos + 1);
                assertFalse(Mod36.isValid(typo), typo);
            }
        }
    }

    @Test
    void catchesSwappedNeighboursInTheSample() {
        for (int pos = 0; pos < SAMPLE.length() - 1; pos++) {
            char a = SAMPLE.charAt(pos);
            char b = SAMPLE.charAt(pos + 1);
            if (a == b) {
                continue;
            }
            String swapped = SAMPLE.substring(0, pos) + b + a + SAMPLE.substring(pos + 2);
            assertFalse(Mod36.isValid(swapped), swapped);
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"A", "27abcpe1234f1zB", "27ABCPE1234F1Z-", "27ABC E1234F1ZB"})
    void invalidInputIsNotValid(String value) {
        assertFalse(Mod36.isValid(value));
    }

    @Test
    void checkCharRejectsBadInput() {
        assertThrows(IllegalArgumentException.class, () -> Mod36.checkChar(""));
        assertThrows(IllegalArgumentException.class, () -> Mod36.checkChar("ab"));
    }
}
