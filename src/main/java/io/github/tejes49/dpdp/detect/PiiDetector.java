package io.github.tejes49.dpdp.detect;

/**
 * Decides whether a single field value is one kind of personal data.
 *
 * <p>Each detector handles exactly one {@link PiiType}. The library ships detectors for
 * Aadhaar, PAN, UPI and phone numbers; you can add your own by implementing this interface.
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
}
