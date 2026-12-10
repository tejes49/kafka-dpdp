package io.github.tejes49.dpdp.detect;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;

/**
 * Finding personal data inside free text: which pieces of the text to try, and what to do
 * when two matches overlap. Used by {@link PiiDetector#findAll} and {@link PiiScanner#findAll}.
 */
final class TextMatching {

    /** Longest piece tried. A UPI ID can be 256 + 1 + 64 = 321 characters. */
    static final int MAX_CANDIDATE_LENGTH = 330;
    /** Most spaces inside one piece: "+91 98765 43210" and "2345 6789 0124" have two. */
    static final int MAX_SPACES = 3;
    /**
     * Characters that join two parts of one token, like the "-" in ORD-9876543210 or the "."
     * in an e-mail address. ":" is not one: in "PAN:ABCPE1234F" the PAN must still be found.
     */
    private static final String CONNECTORS = "-._@/";

    private TextMatching() {
    }

    /**
     * Tries every piece of {@code text} that starts and ends on a boundary, and keeps the
     * pieces the detector accepts as a whole value. Overlaps are resolved (longest wins).
     */
    static List<PiiMatch> findAll(PiiDetector detector, String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        Shape shape = shapeOf(detector);
        List<PiiMatch> candidates = new ArrayList<>();
        for (int start = 0; start < text.length(); start++) {
            if (!isStart(text, start)) {
                continue;
            }
            int spaces = 0;
            int limit = Math.min(text.length(), start + shape.maxLength());
            for (int end = start + 1; end <= limit; end++) {
                char last = text.charAt(end - 1);
                if (!shape.allowed().test(last)) {
                    break; // this detector can never accept a value with this character
                }
                if (Character.isWhitespace(last)) {
                    if (last != ' ' || ++spaces > MAX_SPACES) {
                        break; // no line breaks or tabs inside, and only a few spaces
                    }
                    continue;
                }
                if (isEnd(text, end) && detector.matches(text.substring(start, end))) {
                    candidates.add(new PiiMatch(detector.type(), start, end));
                }
            }
        }
        return resolveOverlaps(candidates, m -> 0);
    }

    /**
     * What a detector's values can look like: at most {@code maxLength} characters, each one
     * {@code allowed}. Only used to stop trying longer pieces early, so it may allow more than
     * the detector does, but never less.
     */
    record Shape(int maxLength, IntPredicate allowed) {
    }

    /** For detectors we don't know: try everything up to {@link #MAX_CANDIDATE_LENGTH}. */
    static final Shape ANY = new Shape(MAX_CANDIDATE_LENGTH, c -> true);

    /**
     * The shape of a built-in detector's values. The built-in detectors are final classes, so a
     * custom detector can never be mistaken for one; it gets {@link #ANY}.
     */
    static Shape shapeOf(PiiDetector detector) {
        if (detector instanceof AadhaarDetector) {       // 2345 6789 0124
            return new Shape(14, c -> isAsciiDigit(c) || c == ' ' || c == '-');
        }
        if (detector instanceof PhoneDetector) {         // +91 98765 43210
            return new Shape(15, c -> isAsciiDigit(c) || c == '+' || c == ' ' || c == '-');
        }
        if (detector instanceof PanDetector) {           // ABCPE1234F, any letter case
            return new Shape(10, Character::isLetterOrDigit);
        }
        if (detector instanceof GstinDetector) {         // 27ABCPE1234F1ZB, any letter case
            return new Shape(15, Character::isLetterOrDigit);
        }
        if (detector instanceof UpiDetector) {           // 256 + "@" + 64, no spaces
            return new Shape(321, c -> isAsciiDigit(c) || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || c == '.' || c == '_' || c == '-' || c == '@');
        }
        return ANY;
    }

    private static boolean isAsciiDigit(int c) {
        return c >= '0' && c <= '9';
    }

    /**
     * Keeps a set of matches in which no two overlap.
     *
     * <ol>
     *   <li>Sort: longest first; for equal length, lower {@code priority} first; then leftmost first.</li>
     *   <li>Go down that list and keep each match that does not overlap one already kept.</li>
     *   <li>Return the kept matches from left to right.</li>
     * </ol>
     */
    static List<PiiMatch> resolveOverlaps(List<PiiMatch> matches, ToIntFunction<PiiMatch> priority) {
        List<PiiMatch> sorted = new ArrayList<>(matches);
        sorted.sort(Comparator.comparingInt(PiiMatch::length).reversed()
                .thenComparingInt(priority)
                .thenComparingInt(PiiMatch::start));
        BitSet taken = new BitSet();
        List<PiiMatch> kept = new ArrayList<>();
        for (PiiMatch m : sorted) {
            if (taken.nextSetBit(m.start()) == -1 || taken.nextSetBit(m.start()) >= m.end()) {
                kept.add(m);
                taken.set(m.start(), m.end());
            }
        }
        kept.sort(Comparator.comparingInt(PiiMatch::start));
        return List.copyOf(kept);
    }

    /**
     * A piece may start here if this is a letter, digit or "+", and it is not glued to
     * something before it: not right after a letter/digit, and not after a connector that
     * itself follows a letter/digit (so not inside "ORD-9876543210" or "ravi.kumar@...").
     */
    static boolean isStart(String text, int i) {
        char c = text.charAt(i);
        if (!(Character.isLetterOrDigit(c) || c == '+')) {
            return false;
        }
        if (i == 0) {
            return true;
        }
        char before = text.charAt(i - 1);
        if (Character.isLetterOrDigit(before)) {
            return false;
        }
        return !(CONNECTORS.indexOf(before) >= 0 && i >= 2 && Character.isLetterOrDigit(text.charAt(i - 2)));
    }

    /**
     * A piece may end just before index {@code end} if its last character is a letter or digit,
     * and it is not glued to what follows: not followed by a letter/digit, and not by a
     * connector that is followed by a letter/digit (so "ravi@okaxis" in "ravi@okaxis.com" is
     * not an end, but "9876543210." at the end of a sentence is).
     */
    static boolean isEnd(String text, int end) {
        if (!Character.isLetterOrDigit(text.charAt(end - 1))) {
            return false;
        }
        if (end == text.length()) {
            return true;
        }
        char after = text.charAt(end);
        if (Character.isLetterOrDigit(after)) {
            return false;
        }
        return !(CONNECTORS.indexOf(after) >= 0 && end + 1 < text.length()
                && Character.isLetterOrDigit(text.charAt(end + 1)));
    }
}
