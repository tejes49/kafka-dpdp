package io.github.tejes49.dpdp.detect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** findAll on real-looking sentences. SAMPLE values only, never real people's data. */
class FindAllTest {

    private static final PiiScanner DEFAULT = PiiScanner.allTypes();
    private static final PiiScanner EVERYTHING = new PiiScanner(EnumSet.allOf(PiiType.class));

    /** The expected match for {@code sample}, found at its (only) place in {@code text}. */
    private static PiiMatch at(String text, String sample, PiiType type) {
        int start = text.indexOf(sample);
        assertTrue(start >= 0 && text.indexOf(sample, start + 1) < 0, "sample must occur once");
        return new PiiMatch(type, start, start + sample.length());
    }

    // ---- the sentences from the plan ----

    @Test
    void findsAadhaarWrittenWithSpaces() {
        String text = "My Aadhaar is 2345 6789 0124, please verify.";
        assertEquals(List.of(at(text, "2345 6789 0124", PiiType.AADHAAR)), DEFAULT.findAll(text));
    }

    @Test
    void findsAGstinAndNotThePanInsideIt() {
        String text = "Invoice from Sharma Traders, GSTIN 27ABCPE1234F1ZB, due on 5 March.";
        assertEquals(List.of(at(text, "27ABCPE1234F1ZB", PiiType.GSTIN)), EVERYTHING.findAll(text));
    }

    @Test
    void withGstinOffThePanInsideAGstinIsNotReported() {
        // Same as scan(): the whole GSTIN is not a PAN, and the PAN inside is glued to "27".
        String text = "GSTIN 27ABCPE1234F1ZB";
        assertEquals(List.of(), DEFAULT.findAll(text));
    }

    @Test
    void findsTheUpiIdButNotTheEmailNextToIt() {
        String text = "Pay ravi.kumar@okaxis or email ravi.kumar@gmail.com for the receipt.";
        assertEquals(List.of(at(text, "ravi.kumar@okaxis", PiiType.UPI)), DEFAULT.findAll(text));
    }

    @Test
    void upiAndEmailSeparatedOnlyByAComma() {
        String text = "ravi.kumar@okaxis,ravi.kumar@gmail.com";
        assertEquals(List.of(new PiiMatch(PiiType.UPI, 0, 17)), DEFAULT.findAll(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Order 1234567890 has shipped.",       // 10 digits, but a mobile number starts with 6-9
        "Order ORD-9876543210 has shipped.",   // glued to "ORD-"
        "Order #98765432101 has shipped.",     // 11 digits: the 10 inside are not on a boundary
        "Tracking 2349876543210 is ready.",    // 10 digits at the end of a longer number
        "Batch 9876543210X was packed."        // followed by a letter
    })
    void tenDigitOrderNumbersThatAreNotPhones(String text) {
        assertEquals(List.of(), DEFAULT.findAll(text));
    }

    @Test
    void knownLimitAPlainTenDigitOrderNumberLooksLikeAPhone() {
        // Without context, "9876543210" is a valid Indian mobile number. Step 3 must deal with this.
        String text = "Order 9876543210 has shipped.";
        assertEquals(List.of(at(text, "9876543210", PiiType.PHONE)), DEFAULT.findAll(text));
    }

    // ---- boundaries ----

    @ParameterizedTest
    @ValueSource(strings = {
        "ID X234567890124 Y",      // letter before
        "ID 2345678901245",        // digit after
        "ID 1234567890124",        // 13 digits
        "code ABCPE1234FX",        // PAN followed by a letter
        "code ZABCPE1234F",        // PAN after a letter
        "mail ravi@okaxis.com",    // looks like UPI, but is an e-mail
        "split 2345\n6789 0124"    // no line breaks inside a match
    })
    void piiInsideLongerNumbersOrWordsIsNotMatched(String text) {
        assertEquals(List.of(), EVERYTHING.findAll(text));
    }

    @Test
    void valueAfterALabelAndColonIsFound() {
        String text = "PAN:ABCPE1234F Phone:9876543210";
        assertEquals(List.of(at(text, "ABCPE1234F", PiiType.PAN), at(text, "9876543210", PiiType.PHONE)),
                DEFAULT.findAll(text));
    }

    @Test
    void valueAtTheEndOfASentenceIsFound() {
        String text = "Send it to ravi.kumar@okaxis.";
        assertEquals(List.of(at(text, "ravi.kumar@okaxis", PiiType.UPI)), DEFAULT.findAll(text));
    }

    // ---- several matches and overlaps ----

    @Test
    void findsSeveralTypesFromLeftToRight() {
        String text = "Name: Ravi, PAN ABCPE1234F, Aadhaar 234567890124, call +91 98765 43210 "
                + "or pay ravi.kumar@okaxis.";
        assertEquals(List.of(
                at(text, "ABCPE1234F", PiiType.PAN),
                at(text, "234567890124", PiiType.AADHAAR),
                at(text, "+91 98765 43210", PiiType.PHONE),
                at(text, "ravi.kumar@okaxis", PiiType.UPI)), DEFAULT.findAll(text));
    }

    @Test
    void theLongestPhoneFormWins() {
        // "98765 43210" and "91 98765 43210" also match on their own; the longest is kept.
        String text = "Call +91 98765 43210 now";
        assertEquals(List.of(at(text, "+91 98765 43210", PiiType.PHONE)), DEFAULT.findAll(text));
        assertEquals(List.of(at(text, "+91 98765 43210", PiiType.PHONE)),
                new PhoneDetector().findAll(text));
    }

    @Test
    void sameLengthAadhaarBeatsPhoneAsInScan() {
        String body = "91987654321";
        String value = body + Verhoeff.checkDigit(body); // both a valid Aadhaar and 91 + a mobile
        String text = "Number " + value + " was given.";
        assertEquals(List.of(at(text, value, PiiType.AADHAAR)), DEFAULT.findAll(text));
        assertEquals(List.of(at(text, value, PiiType.PHONE)),
                new PiiScanner(EnumSet.of(PiiType.PHONE)).findAll(text));
    }

    @Test
    void onlyEnabledTypesAreFound() {
        String text = "PAN ABCPE1234F, phone 9876543210";
        assertEquals(List.of(at(text, "ABCPE1234F", PiiType.PAN)),
                PiiScanner.fromConfig("PAN").findAll(text));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "Nothing personal here, order 42 is on its way."})
    void returnsEmptyWhenThereIsNothing(String text) {
        assertEquals(List.of(), DEFAULT.findAll(text));
        assertEquals(List.of(), new AadhaarDetector().findAll(text));
    }

    // ---- unchanged and compatible ----

    @Test
    void wholeFieldScanIsUnchanged() {
        // A sentence is not a whole PII value, even though findAll finds PII inside it.
        String text = "My Aadhaar is 2345 6789 0124";
        assertTrue(DEFAULT.scan(text).isEmpty());
        assertEquals(PiiType.AADHAAR, DEFAULT.scan("2345 6789 0124").orElseThrow());
    }

    @Test
    void aCustomDetectorGetsFindAllForFree() {
        // Written like a 0.1.0 user would: only type() and matches().
        PiiDetector employeeId = new PiiDetector() {
            @Override
            public PiiType type() {
                return PiiType.PAN;
            }

            @Override
            public boolean matches(String value) {
                return value != null && value.matches("EMP\\d{4}");
            }
        };
        String text = "EMP1234 reports to EMP5678; EMP99999 left.";
        assertEquals(List.of(new PiiMatch(PiiType.PAN, 0, 7), new PiiMatch(PiiType.PAN, 19, 26)),
                employeeId.findAll(text));
    }
}
