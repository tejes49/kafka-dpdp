package io.github.tejes49.dpdp.crypto;

/**
 * Thrown when a field cannot be encrypted or decrypted: for example the key is wrong,
 * the data was changed (tampered), or the text is not in the {@code enc:v1:...} format.
 */
public class FieldEncryptionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param message what went wrong
     */
    public FieldEncryptionException(String message) {
        super(message);
    }

    /**
     * Creates the exception with a message and the error that caused it.
     *
     * @param message what went wrong
     * @param cause   the underlying error
     */
    public FieldEncryptionException(String message, Throwable cause) {
        super(message, cause);
    }
}
