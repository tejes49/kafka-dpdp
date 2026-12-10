package io.github.tejes49.dpdp.detect;

import java.util.List;

/**
 * Decides whether a single field value is one kind of personal data, and (since 0.2.0)
 * finds that kind of personal data inside longer text.
 *
 * <p>Each detector handles exactly one {@link PiiType}. The library ships detectors for
 * Aadhaar, PAN, UPI, phone numbers and GSTIN; you can add your own by implementing this
 * interface. Only {@link #type()} and {@link #matches(String)} must be written:
 * {@link #findAll(String)} works for every detector.
 *
 * <p>Implementations must be stateless and thread-safe, because one instance is shared
 * by every Kafka message.
 */
public interface PiiDetector {

    /**
     * Tells which kind of personal data this detector looks for.
     *
     * @return the kind of personal data this detector finds
     */
    PiiType type();

    /**
     * Checks whether the whole value is this kind of personal data.
     * Text that only <em>contains</em> it, such as {@code "my number is ..."}, does not match.
     *
     * @param value a field value, may be {@code null}
     * @return {@code true} if the value matches; {@code false} for {@code null}
     */
    boolean matches(String value);

    /**
     * Finds every place in {@code text} that is this kind of personal data, for example the
     * Aadhaar number in {@code "My Aadhaar is 2345 6789 0124, please verify."}.
     *
     * <p>The default implementation tries each piece of the text that starts and ends on a
     * boundary and asks {@link #matches(String)} about it. A boundary means the piece is not
     * glued to the letters or digits around it, so nothing is found inside a longer number or
     * word ({@code 12345678901245}, {@code XABCPE1234F}), or inside a joined token such as
     * {@code ORD-9876543210} or the e-mail address {@code ravi@okaxis.com}. Pieces are at most
     * 330 characters, with at most 3 single spaces and no line breaks or tabs.
     * If two found pieces overlap, the longer one is kept.
     *
     * <p>Override it if your kind of data has another shape, or for speed.
     *
     * @param text any text, may be {@code null}
     * @return the matches, from left to right, none overlapping; empty if none or {@code text} is null
     * @since 0.2.0
     */
    default List<PiiMatch> findAll(String text) {
        return TextMatching.findAll(this, text);
    }
}
