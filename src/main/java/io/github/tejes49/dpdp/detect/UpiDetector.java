package io.github.tejes49.dpdp.detect;

import java.util.regex.Pattern;

/**
 * Detects UPI IDs (virtual payment addresses) such as {@code ravi.kumar@okaxis}.
 *
 * <p>A UPI ID is {@code <name>@<handle>}:
 * <ul>
 *   <li>name: 2 to 256 letters, digits, dots, hyphens or underscores, starting with a
 *       letter or digit;</li>
 *   <li>handle: 2 to 64 letters only, the bank or app (ybl, okaxis, paytm, ...).</li>
 * </ul>
 *
 * <p>Because the handle has no dot, e-mail addresses such as {@code ravi@gmail.com}
 * are <em>not</em> matched. Surrounding spaces are ignored; case does not matter.
 */
public final class UpiDetector implements PiiDetector {

    //  [a-zA-Z0-9]          name starts with a letter or digit
    //  [a-zA-Z0-9._-]{1,255} then 1-255 more letters, digits, '.', '_' or '-'
    //  @                    the separator
    //  [a-zA-Z]{2,64}       handle: 2-64 letters, no dot
    private static final Pattern FORMAT =
            Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._-]{1,255}@[a-zA-Z]{2,64}");

    /** Creates a UPI ID detector. It has no state, so one instance can be shared by all threads. */
    public UpiDetector() {
    }

    @Override
    public PiiType type() {
        return PiiType.UPI;
    }

    @Override
    public boolean matches(String value) {
        if (value == null) {
            return false;
        }
        return FORMAT.matcher(value.strip()).matches();
    }
}
