package io.github.tejes49.dpdp.keys;

/**
 * Thrown when a stored subject key cannot be unwrapped: the master key is wrong, or the
 * stored bytes were changed, damaged or belong to a different subject.
 */
public class KeyWrappingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message what went wrong
     */
    public KeyWrappingException(String message) {
        super(message);
    }

    /**
     * @param message what went wrong
     * @param cause   the underlying error
     */
    public KeyWrappingException(String message, Throwable cause) {
        super(message, cause);
    }
}
