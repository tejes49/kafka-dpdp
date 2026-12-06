package io.github.tejes49.dpdp.detect;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Detects PAN (Permanent Account Number) values such as {@code ABCPE1234F}.
 *
 * <p>A PAN is 10 characters: 5 letters, 4 digits, 1 letter. The 4th letter tells what
 * kind of holder it is, so only these are accepted there:
 * A (association of persons), B (body of individuals), C (company), F (firm),
 * G (government), H (Hindu undivided family), J (artificial juridical person),
 * L (local authority), P (person), T (trust).
 *
 * <p>Surrounding spaces are ignored and lower case is accepted ({@code abcpe1234f}).
 * The last letter is a check letter, but its formula is not public, so it is not verified.
 */
public final class PanDetector implements PiiDetector {

    //  [A-Z]{3}        3 letters (the series)
    //  [ABCFGHJLPT]    holder type
    //  [A-Z]           first letter of the holder's surname or name
    //  \d{4}           4 digits
    //  [A-Z]           check letter
    private static final Pattern FORMAT = Pattern.compile("[A-Z]{3}[ABCFGHJLPT][A-Z]\\d{4}[A-Z]");

    /** Creates a PAN detector. It has no state, so one instance can be shared by all threads. */
    public PanDetector() {
    }

    @Override
    public PiiType type() {
        return PiiType.PAN;
    }

    @Override
    public boolean matches(String value) {
        if (value == null) {
            return false;
        }
        return FORMAT.matcher(value.strip().toUpperCase(Locale.ROOT)).matches();
    }
}
