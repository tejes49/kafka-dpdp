package io.github.tejes49.dpdp.keys;

/**
 * Thrown when a stored subject key cannot be unwrapped: the master key is wrong, or the
 * stored bytes were changed, damaged or belong to a different subject.
 */
public class KeyWrappingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param message what went wrong
     */
    public KeyWrappingException(String message) {
        super(message);
    }

    /**
     * Creates the exception with a message and the error that caused it.
     *
     * @param message what went wrong
     * @param cause   the underlying error
     */
    public KeyWrappingException(String message, Throwable cause) {
        super(message, cause);
    }
}
