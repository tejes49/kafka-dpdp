package io.github.tejes49.dpdp.detect;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects Aadhaar numbers.
 *
 * <p>A value matches when, after trimming surrounding spaces:
 * <ul>
 *   <li>it is 12 digits, written either together ({@code 234567890124}) or in groups of
 *       four separated by the same single space or hyphen ({@code 2345 6789 0124},
 *       {@code 2345-6789-0124});</li>
 *   <li>the first digit is 2 to 9 (Aadhaar numbers never start with 0 or 1); and</li>
 *   <li>the last digit is a correct Verhoeff check digit.</li>
 * </ul>
 *
 * <p>The checksum check means a random 12-digit number (an order ID, say) is only
 * mistaken for Aadhaar about 1 time in 10.
 */
public final class AadhaarDetector implements PiiDetector {

    // \1 means "the same separator as the first one", so "2345 6789-0124" does not match.
    private static final Pattern FORMAT = Pattern.compile("[2-9]\\d{3}([ -]?)\\d{4}\\1\\d{4}");

    /** Creates an Aadhaar detector. It has no state, so one instance can be shared by all threads. */
    public AadhaarDetector() {
    }

    @Override
    public PiiType type() {
        return PiiType.AADHAAR;
    }

    @Override
    public boolean matches(String value) {
        if (value == null) {
            return false;
        }
        Matcher m = FORMAT.matcher(value.strip());
        if (!m.matches()) {
            return false;
        }
        String digits = m.group().replace(" ", "").replace("-", "");
        return Verhoeff.isValid(digits);
    }
}
