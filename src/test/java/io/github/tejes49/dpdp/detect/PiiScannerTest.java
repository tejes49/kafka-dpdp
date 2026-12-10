package io.github.tejes49.dpdp.detect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class PiiScannerTest {

    // SAMPLE values only, never real people's data.
    private static final String AADHAAR = "234567890124";
    private static final String PAN = "ABCPE1234F";
    private static final String UPI = "ravi.kumar@okaxis";
    private static final String PHONE = "+91 98765 43210";
    private static final String GSTIN = "27ABCPE1234F1ZB"; // made-up, checksum-valid

    /**
     * "91" + a mobile number, with a last digit chosen so it is ALSO a valid Aadhaar.
     * It matches both the Aadhaar and the Phone detector.
     */
    private static String aadhaarThatIsAlsoAPhone() {
        String body = "91987654321";
        String value = body + Verhoeff.checkDigit(body);
        assertTrue(new AadhaarDetector().matches(value), "precondition: is Aadhaar");
        assertTrue(new PhoneDetector().matches(value), "precondition: is Phone");
        return value;
    }

    // ---- finds each type ----

    @Test
    void findsEachTypeWhenAllAreEnabled() {
        PiiScanner scanner = PiiScanner.allTypes();

        assertEquals(Optional.of(PiiType.AADHAAR), scanner.scan(AADHAAR));
        assertEquals(Optional.of(PiiType.PAN), scanner.scan(PAN));
        assertEquals(Optional.of(PiiType.UPI), scanner.scan(UPI));
        assertEquals(Optional.of(PiiType.PHONE), scanner.scan(PHONE));
    }

    // ---- GSTIN (0.2.0, opt-in) ----

    @Test
    void findsGstinWhenEnabled() {
        PiiScanner scanner = new PiiScanner(EnumSet.allOf(PiiType.class));

        assertEquals(Optional.of(PiiType.GSTIN), scanner.scan(GSTIN));
        assertEquals(Optional.of(PiiType.PAN), scanner.scan(PAN), "a plain PAN is still a PAN");
    }

    @Test
    void allTypesKeepsTheFourTypesFrom010() {
        PiiScanner scanner = PiiScanner.allTypes();

        assertEquals(EnumSet.of(PiiType.AADHAAR, PiiType.PAN, PiiType.UPI, PiiType.PHONE), scanner.enabledTypes());
        assertEquals(Optional.empty(), scanner.scan(GSTIN), "GSTIN is opt-in");
    }

    @Test
    void gstinIsCheckedBeforePan() {
        PiiScanner scanner = new PiiScanner(EnumSet.allOf(PiiType.class));

        assertEquals(List.of(PiiType.AADHAAR, PiiType.GSTIN, PiiType.PAN, PiiType.UPI, PiiType.PHONE),
                scanner.checkOrder());
    }

    @Test
    void fromConfigAcceptsGstin() {
        PiiScanner scanner = PiiScanner.fromConfig("pan, gstin");

        assertEquals(EnumSet.of(PiiType.PAN, PiiType.GSTIN), scanner.enabledTypes());
        assertEquals(List.of(PiiType.GSTIN, PiiType.PAN), scanner.checkOrder());
        assertEquals(Optional.of(PiiType.GSTIN), scanner.scan(GSTIN));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"hello", "ravi@gmail.com", "ORDER-12345", "234567890123"})
    void returnsEmptyForNonPii(String value) {
        assertEquals(Optional.empty(), PiiScanner.allTypes().scan(value));
    }

    // ---- fixed order ----

    @Test
    void aadhaarWinsOverPhoneWhenBothMatch() {
        assertEquals(Optional.of(PiiType.AADHAAR),
                PiiScanner.allTypes().scan(aadhaarThatIsAlsoAPhone()));
    }

    @Test
    void orderDoesNotDependOnHowTypesAreGiven() {
        PiiScanner phoneFirst = new PiiScanner(List.of(PiiType.PHONE, PiiType.AADHAAR));

        assertEquals(Optional.of(PiiType.AADHAAR), phoneFirst.scan(aadhaarThatIsAlsoAPhone()));
    }

    @Test
    void withAadhaarDisabledTheSameValueIsAPhone() {
        PiiScanner phoneOnly = new PiiScanner(EnumSet.of(PiiType.PHONE));

        assertEquals(Optional.of(PiiType.PHONE), phoneOnly.scan(aadhaarThatIsAlsoAPhone()));
    }

    // ---- only enabled types ----

    @Test
    void ignoresTypesThatAreNotEnabled() {
        PiiScanner scanner = new PiiScanner(EnumSet.of(PiiType.AADHAAR, PiiType.PAN));

        assertEquals(Optional.of(PiiType.AADHAAR), scanner.scan(AADHAAR));
        assertEquals(Optional.of(PiiType.PAN), scanner.scan(PAN));
        assertEquals(Optional.empty(), scanner.scan(UPI));
        assertEquals(Optional.empty(), scanner.scan(PHONE));
    }

    @Test
    void emptySetOfTypesIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PiiScanner(EnumSet.noneOf(PiiType.class)));
        assertThrows(IllegalArgumentException.class, () -> new PiiScanner(null));
    }

    @Test
    void enabledTypesCannotBeChangedFromOutside() {
        PiiScanner scanner = new PiiScanner(EnumSet.of(PiiType.PAN));

        assertEquals(EnumSet.of(PiiType.PAN), scanner.enabledTypes());
        assertThrows(UnsupportedOperationException.class,
                () -> scanner.enabledTypes().add(PiiType.UPI));
    }

    // ---- fromConfig("AADHAAR,PAN") ----

    @Test
    void fromConfigReadsACommaSeparatedList() {
        PiiScanner scanner = PiiScanner.fromConfig("AADHAAR,PAN");

        assertEquals(EnumSet.of(PiiType.AADHAAR, PiiType.PAN), scanner.enabledTypes());
        assertEquals(Optional.of(PiiType.PAN), scanner.scan(PAN));
        assertEquals(Optional.empty(), scanner.scan(UPI));
    }

    @Test
    void fromConfigIgnoresSpacesCaseAndDuplicates() {
        PiiScanner scanner = PiiScanner.fromConfig(" aadhaar , Pan,PAN, ");

        assertEquals(EnumSet.of(PiiType.AADHAAR, PiiType.PAN), scanner.enabledTypes());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", ",", "AADHAAR,PASSPORT"})
    void fromConfigRejectsEmptyOrUnknownTypes(String config) {
        assertThrows(IllegalArgumentException.class, () -> PiiScanner.fromConfig(config));
    }
}
