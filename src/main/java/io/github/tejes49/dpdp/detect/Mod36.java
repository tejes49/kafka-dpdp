package io.github.tejes49.dpdp.detect;

/**
 * The mod-36 check character used as the last (15th) character of a GSTIN.
 *
 * <p>It is the "Luhn mod N" algorithm with N = 36: every character 0-9 and A-Z is a number
 * from 0 to 35, every second character is doubled, and the check character makes the total
 * a multiple of 36. It catches every single mistyped character.
 */
final class Mod36 {

    private static final String CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final int N = CHARS.length(); // 36

    private Mod36() {
    }

    /**
     * @param body the characters before the check character (0-9 and A-Z only)
     * @return the check character to append
     * @throws IllegalArgumentException if the body is empty or has other characters
     */
    static char checkChar(String body) {
        if (body == null || body.isEmpty()) {
            throw new IllegalArgumentException("body must not be empty");
        }
        int sum = 0;
        for (int i = 0; i < body.length(); i++) {
            int value = CHARS.indexOf(body.charAt(i));
            if (value < 0) {
                throw new IllegalArgumentException("Only 0-9 and A-Z allowed: " + body);
            }
            int factor = (i % 2 == 0) ? 1 : 2;        // 1, 2, 1, 2, ... from the left
            int product = value * factor;
            sum += product / N + product % N;          // add the two "base-36 digits" of the product
        }
        return CHARS.charAt((N - sum % N) % N);       // what brings the total up to a multiple of 36
    }

    /**
     * @param value a body followed by its check character
     * @return {@code true} if the last character is the correct check character
     */
    static boolean isValid(String value) {
        if (value == null || value.length() < 2) {
            return false;
        }
        try {
            return checkChar(value.substring(0, value.length() - 1)) == value.charAt(value.length() - 1);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
