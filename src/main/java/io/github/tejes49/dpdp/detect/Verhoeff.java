package io.github.tejes49.dpdp.detect;

/**
 * The Verhoeff check-digit algorithm, used by Aadhaar for its last digit.
 *
 * <p>It catches every single-digit typo and every swap of two neighbouring digits.
 * The three tables below are the standard published ones (Verhoeff, 1969).
 */
final class Verhoeff {

    /** Multiplication table of the dihedral group D5. */
    private static final int[][] D = {
        {0, 1, 2, 3, 4, 5, 6, 7, 8, 9},
        {1, 2, 3, 4, 0, 6, 7, 8, 9, 5},
        {2, 3, 4, 0, 1, 7, 8, 9, 5, 6},
        {3, 4, 0, 1, 2, 8, 9, 5, 6, 7},
        {4, 0, 1, 2, 3, 9, 5, 6, 7, 8},
        {5, 9, 8, 7, 6, 0, 4, 3, 2, 1},
        {6, 5, 9, 8, 7, 1, 0, 4, 3, 2},
        {7, 6, 5, 9, 8, 2, 1, 0, 4, 3},
        {8, 7, 6, 5, 9, 3, 2, 1, 0, 4},
        {9, 8, 7, 6, 5, 4, 3, 2, 1, 0},
    };

    /** Permutation table: how a digit is "shuffled" depending on its position. */
    private static final int[][] P = {
        {0, 1, 2, 3, 4, 5, 6, 7, 8, 9},
        {1, 5, 7, 6, 2, 8, 3, 0, 9, 4},
        {5, 8, 0, 3, 7, 9, 6, 1, 4, 2},
        {8, 9, 1, 6, 0, 4, 3, 5, 2, 7},
        {9, 4, 5, 3, 1, 2, 8, 7, 6, 0},
        {4, 2, 8, 6, 5, 7, 3, 9, 0, 1},
        {2, 7, 9, 3, 8, 0, 6, 4, 1, 5},
        {7, 0, 4, 6, 9, 1, 3, 2, 5, 8},
    };

    /** Inverse table: INV[x] is the digit that brings x back to 0. */
    private static final int[] INV = {0, 4, 3, 2, 1, 5, 6, 7, 8, 9};

    private Verhoeff() {
    }

    /**
     * @param digits a string of digits whose last digit is the check digit
     * @return {@code true} if the check digit is correct; {@code false} for empty or non-digit input
     */
    static boolean isValid(String digits) {
        if (!isAllDigits(digits)) {
            return false;
        }
        int c = 0;
        // Walk from right to left; position 0 is the check digit itself.
        for (int i = 0; i < digits.length(); i++) {
            int digit = digits.charAt(digits.length() - 1 - i) - '0';
            c = D[c][P[i % 8][digit]];
        }
        return c == 0;
    }

    /**
     * @param digits a string of digits without a check digit
     * @return the check digit to append so that {@link #isValid} returns {@code true}
     * @throws IllegalArgumentException if the input is empty or has non-digits
     */
    static int checkDigit(String digits) {
        if (!isAllDigits(digits)) {
            throw new IllegalArgumentException("Only digits allowed: " + digits);
        }
        int c = 0;
        // Same walk, but shifted by one position to leave room for the check digit.
        for (int i = 0; i < digits.length(); i++) {
            int digit = digits.charAt(digits.length() - 1 - i) - '0';
            c = D[c][P[(i + 1) % 8][digit]];
        }
        return INV[c];
    }

    private static boolean isAllDigits(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < '0' || ch > '9') {
                return false;
            }
        }
        return true;
    }
}
