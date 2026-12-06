package io.github.tejes49.dpdp.detect;

import java.util.regex.Pattern;

/**
 * Detects Indian mobile numbers.
 *
 * <p>The number itself is 10 digits starting with 6, 7, 8 or 9. It may have:
 * <ul>
 *   <li>a prefix {@code +91}, {@code 91} or {@code 0}, optionally followed by one space or hyphen;</li>
 *   <li>one space or hyphen in the middle, after the 5th digit ({@code 98765 43210}).</li>
 * </ul>
 * Examples: {@code 9876543210}, {@code +91 98765 43210}, {@code +91-9876543210},
 * {@code 09876543210}. Surrounding spaces are ignored. Landline numbers are not matched.
 */
public final class PhoneDetector implements PiiDetector {

    //  (?:(?:\+91|91|0)[ -]?)?   optional prefix: +91, 91 or 0, then maybe a space or hyphen
    //  [6-9]                     mobile numbers start with 6-9
    //  \d{4}                     next 4 digits
    //  [ -]?                     optional space or hyphen in the middle
    //  \d{5}                     last 5 digits
    private static final Pattern FORMAT =
            Pattern.compile("(?:(?:\\+91|91|0)[ -]?)?[6-9]\\d{4}[ -]?\\d{5}");

    /** Creates a mobile number detector. It has no state, so one instance can be shared by all threads. */
    public PhoneDetector() {
    }

    @Override
    public PiiType type() {
        return PiiType.PHONE;
    }

    @Override
    public boolean matches(String value) {
        if (value == null) {
            return false;
        }
        return FORMAT.matcher(value.strip()).matches();
    }
}
