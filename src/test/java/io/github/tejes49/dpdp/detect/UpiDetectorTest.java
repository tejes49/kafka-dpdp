package io.github.tejes49.dpdp.detect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class UpiDetectorTest {

    private final PiiDetector detector = new UpiDetector();

    @Test
    void typeIsUpi() {
        assertEquals(PiiType.UPI, detector.type());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "ravi.kumar@okaxis",
        "9876543210@ybl",
        "ravi_kumar-01@paytm",
        "RAVI@OKSBI",
        "  ravi@upi  ",
    })
    void matchesValidUpiIds(String value) {
        assertTrue(detector.matches(value), value);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ravi@gmail.com", "ravi.kumar@company.co.in"})
    void doesNotMatchEmailAddresses(String value) {
        assertFalse(detector.matches(value), value);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "@ybl",           // no name
        "r@ybl",          // name too short
        ".ravi@ybl",      // name starts with a dot
        "ravi@",          // no handle
        "ravi@y",         // handle too short
        "ravi@ok1",       // digit in handle
        "ravi kumar@ybl", // space in name
        "ravi@@ybl",      // two @
        "pay ravi@ybl",   // only contains a UPI ID
    })
    void rejectsWrongShape(String value) {
        assertFalse(detector.matches(value), value);
    }

    @Test
    void rejectsNameLongerThan256() {
        assertTrue(detector.matches("a".repeat(256) + "@ybl"));
        assertFalse(detector.matches("a".repeat(257) + "@ybl"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsNullAndBlank(String value) {
        assertFalse(detector.matches(value));
    }
}
