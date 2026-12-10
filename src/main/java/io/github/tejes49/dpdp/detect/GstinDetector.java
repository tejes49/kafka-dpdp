package io.github.tejes49.dpdp.detect;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects GSTINs (GST Identification Numbers) such as {@code 27ABCPE1234F1ZB}.
 *
 * <p>A GSTIN is 15 characters:
 * <pre>
 *  27   ABCPE1234F   1        Z        B
 *  │    │            │        │        └ check character (mod 36)
 *  │    │            │        └ usually Z
 *  │    │            └ entity number: 1-9, then A-Z (registrations of the same PAN in one state)
 *  │    └ the holder's PAN
 *  └ state code
 * </pre>
 *
 * <p>A value matches when, after trimming surrounding spaces (lower case is accepted):
 * <ul>
 *   <li>the state code is 01 to 38, 97 (other territory) or 99 (centre jurisdiction);</li>
 *   <li>characters 3-12 are a valid PAN, including its holder type (the PAN's 4th letter);</li>
 *   <li>the entity number is 1-9 or A-Z;</li>
 *   <li>the 15th character is the correct mod-36 check character.</li>
 * </ul>
 * The 14th character is usually {@code Z} but is not required to be: missing a real GSTIN
 * would leave it unencrypted, and the other checks already make false matches rare.
 * GSTINs that are not based on a PAN (such as those of TDS deductors) are not detected.
 *
 * <p>A GSTIN contains a PAN, and a proprietor's PAN is their personal PAN, so a GSTIN can be
 * personal data. It is not in the default {@code dpdp.detect} list: enable it with
 * {@code dpdp.detect=AADHAAR,PAN,UPI,PHONE,GSTIN}.
 */
public final class GstinDetector implements PiiDetector {

    //  (\d{2})           state code (checked against the list below)
    //  ([A-Z0-9]{10})    the embedded PAN (checked by PanDetector)
    //  [1-9A-Z]          entity number
    //  [0-9A-Z]          usually Z
    //  [0-9A-Z]          check character (checked by Mod36)
    private static final Pattern FORMAT = Pattern.compile("(\\d{2})([A-Z0-9]{10})[1-9A-Z][0-9A-Z][0-9A-Z]");

    private static final PanDetector PAN = new PanDetector();

    /** Creates a GSTIN detector. It has no state, so one instance can be shared by all threads. */
    public GstinDetector() {
    }

    @Override
    public PiiType type() {
        return PiiType.GSTIN;
    }

    @Override
    public boolean matches(String value) {
        if (value == null) {
            return false;
        }
        String gstin = value.strip().toUpperCase(Locale.ROOT);
        Matcher m = FORMAT.matcher(gstin);
        return m.matches()
                && isStateCode(Integer.parseInt(m.group(1)))
                && PAN.matches(m.group(2))
                && Mod36.isValid(gstin);
    }

    /** 01-38 are the states and union territories; 97 = other territory; 99 = centre jurisdiction. */
    private static boolean isStateCode(int code) {
        return (code >= 1 && code <= 38) || code == 97 || code == 99;
    }
}
