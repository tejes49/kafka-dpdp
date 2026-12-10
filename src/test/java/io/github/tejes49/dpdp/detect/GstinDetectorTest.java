package io.github.tejes49.dpdp.detect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class GstinDetectorTest {

    // All GSTINs here are MADE-UP samples with a correct check character, never real ones.
    // They are built from sample PANs (ABCPE1234F, XYZPA9876K, ABCCE1234F).
    private final PiiDetector detector = new GstinDetector();

    /** Builds a sample GSTIN with the correct check character. */
    private static String gstin(String state, String pan, char entity, char fourteenth) {
        String body = state + pan + entity + fourteenth;
        return body + Mod36.checkChar(body);
    }

    @Test
    void typeIsGstin() {
        assertEquals(PiiType.GSTIN, detector.type());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "27ABCPE1234F1ZB",       // Maharashtra, person
        "29XYZPA9876K1ZJ",       // Karnataka, association of persons
        "07ABCCE1234F2Z3",       // Delhi, company, second registration
        "27abcpe1234f1zb",       // lower case
        "  27ABCPE1234F1ZB  ",   // surrounding spaces
    })
    void matchesValidSampleGstins(String value) {
        assertTrue(detector.matches(value), value);
    }

    @Test
    void samplesAreChecksumValidAccordingToMod36() {
        // Guards against a typo in the hard-coded samples above.
        assertEquals("27ABCPE1234F1ZB", gstin("27", "ABCPE1234F", '1', 'Z'));
        assertEquals("29XYZPA9876K1ZJ", gstin("29", "XYZPA9876K", '1', 'Z'));
        assertEquals("07ABCCE1234F2Z3", gstin("07", "ABCCE1234F", '2', 'Z'));
    }

    // ---- state code ----

    @Test
    void acceptsEveryValidStateCode() {
        for (int code = 1; code <= 38; code++) {
            String g = gstin(String.format("%02d", code), "ABCPE1234F", '1', 'Z');
            assertTrue(detector.matches(g), g);
        }
        assertTrue(detector.matches(gstin("97", "ABCPE1234F", '1', 'Z')), "other territory");
        assertTrue(detector.matches(gstin("99", "ABCPE1234F", '1', 'Z')), "centre jurisdiction");
    }

    @ParameterizedTest
    @ValueSource(strings = {"00", "39", "50", "96", "98"})
    void rejectsUnknownStateCodesEvenWithAValidCheckCharacter(String state) {
        String g = gstin(state, "ABCPE1234F", '1', 'Z');
        assertTrue(Mod36.isValid(g), "precondition: checksum is valid");

        assertFalse(detector.matches(g), g);
    }

    // ---- embedded PAN ----

    @Test
    void acceptsEveryPanHolderType() {
        for (char holder : "ABCFGHJLPT".toCharArray()) {
            String g = gstin("27", "ABC" + holder + "E1234F", '1', 'Z');
            assertTrue(detector.matches(g), g);
        }
    }

    @ParameterizedTest
    @ValueSource(chars = {'D', 'K', 'Z', 'E'})
    void rejectsAnUnknownPanHolderTypeEvenWithAValidCheckCharacter(char holder) {
        String g = gstin("27", "ABC" + holder + "E1234F", '1', 'Z');
        assertTrue(Mod36.isValid(g), "precondition: checksum is valid");

        assertFalse(detector.matches(g), g);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1BCPE1234F", "ABCPEX234F", "ABCPE12345"})
    void rejectsAnEmbeddedPanWithTheWrongShape(String badPan) {
        assertFalse(detector.matches(gstin("27", badPan, '1', 'Z')));
    }

    // ---- entity number and 14th character ----

    @Test
    void entityNumberCanBe1To9OrALetterButNot0() {
        assertTrue(detector.matches(gstin("27", "ABCPE1234F", '9', 'Z')));
        assertTrue(detector.matches(gstin("27", "ABCPE1234F", 'A', 'Z')));
        String zero = gstin("27", "ABCPE1234F", '0', 'Z');
        assertTrue(Mod36.isValid(zero), "precondition: checksum is valid");
        assertFalse(detector.matches(zero));
    }

    @Test
    void fourteenthCharacterIsUsuallyZButOthersAreAccepted() {
        assertTrue(detector.matches(gstin("27", "ABCPE1234F", '1', 'Y')));
        assertTrue(detector.matches(gstin("27", "ABCPE1234F", '1', '5')));
    }

    // ---- check character ----

    @Test
    void rejectsEveryWrongCheckCharacter() {
        String valid = "27ABCPE1234F1ZB";
        for (char c : "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".toCharArray()) {
            if (c != 'B') {
                assertFalse(detector.matches(valid.substring(0, 14) + c), "check char " + c);
            }
        }
    }

    // ---- wrong shape ----

    @ParameterizedTest
    @ValueSource(strings = {
        "27ABCPE1234F1Z",        // 14 characters
        "27ABCPE1234F1ZBB",      // 16 characters
        "ABCPE1234F",            // a PAN alone
        "27 ABCPE1234F 1ZB",     // spaces inside
        "27-ABCPE1234F-1ZB",     // hyphens inside
        "GSTIN 27ABCPE1234F1ZB", // only contains a GSTIN
        "2XABCPE1234F1ZB",       // letter in the state code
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

    @Test
    void panDetectorDoesNotMatchAGstin() {
        // Why GSTIN needs its own detector: the whole value is not a PAN.
        assertFalse(new PanDetector().matches("27ABCPE1234F1ZB"));
    }
}
