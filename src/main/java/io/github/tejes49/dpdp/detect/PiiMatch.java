package io.github.tejes49.dpdp.detect;

import java.util.Objects;

/**
 * One piece of personal data found inside a longer text.
 *
 * <p>{@code start} and {@code end} work like {@link String#substring(int, int)}: the match is
 * {@code text.substring(start, end)}, with {@code end} not included.
 *
 * @param type  what kind of personal data it is
 * @param start index of the first character
 * @param end   index just after the last character
 */
public record PiiMatch(PiiType type, int start, int end) {

    /**
     * Checks the values.
     *
     * @throws NullPointerException     if {@code type} is null
     * @throws IllegalArgumentException if {@code start} is negative or {@code end <= start}
     */
    public PiiMatch {
        Objects.requireNonNull(type, "type");
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("Need 0 <= start < end, got " + start + ".." + end);
        }
    }

    /**
     * Returns how many characters the match covers.
     *
     * @return {@code end - start}
     */
    public int length() {
        return end - start;
    }

    /**
     * Tells whether this match and another share at least one character.
     *
     * @param other another match in the same text
     * @return {@code true} if they overlap; matches that only touch ({@code end == other.start}) do not
     */
    public boolean overlaps(PiiMatch other) {
        return start < other.end && other.start < end;
    }
}
