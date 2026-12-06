package io.github.tejes49.dpdp.keys;

import java.util.Arrays;
import java.util.Base64;
import java.util.function.Function;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * The one AES-256 key that protects (wraps) every subject key before it is stored.
 *
 * <p>Load it from the {@value #ENV_VAR} environment variable, which must hold 32 random bytes
 * in Base64. Create one with:
 * <pre>openssl rand -base64 32</pre>
 * Keep it in a secret manager, never in Git or in Kafka. If it is lost, every stored subject
 * key, and so all encrypted data, becomes unreadable.
 *
 * <p>The key bytes are never shown by {@link #toString()} or in error messages.
 */
public final class MasterKey {

    /** The environment variable read by {@link #fromEnvironment()}. */
    public static final String ENV_VAR = "DPDP_MASTER_KEY";

    private static final int KEY_LENGTH_BYTES = 32; // 256 bits

    private final SecretKey key;

    private MasterKey(SecretKey key) {
        this.key = key;
    }

    /**
     * Loads the master key from the {@value #ENV_VAR} environment variable.
     *
     * @return the master key
     * @throws IllegalStateException if the variable is missing or not a Base64 256-bit key
     */
    public static MasterKey fromEnvironment() {
        return fromEnvironment(System::getenv);
    }

    /** For tests: reads variables through {@code env} instead of the real environment. */
    static MasterKey fromEnvironment(Function<String, String> env) {
        String value = env.apply(ENV_VAR);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Environment variable " + ENV_VAR
                    + " is not set. Create a key with: openssl rand -base64 32");
        }
        try {
            return fromBase64(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Environment variable " + ENV_VAR + " is invalid: "
                    + e.getMessage(), e);
        }
    }

    /**
     * Creates a master key from Base64 text, for example read from a secret manager.
     * Spaces and line breaks around the text are ignored.
     *
     * @param base64 32 bytes encoded as standard Base64
     * @return the master key
     * @throws IllegalArgumentException if the text is not Base64 or not exactly 32 bytes
     */
    public static MasterKey fromBase64(String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalArgumentException("master key is empty");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64.strip());
        } catch (IllegalArgumentException e) {
            // Do not chain the cause: its message could contain part of the secret.
            throw new IllegalArgumentException("master key is not valid Base64");
        }
        try {
            if (bytes.length != KEY_LENGTH_BYTES) {
                throw new IllegalArgumentException("master key must be 32 bytes (256 bits) but was "
                        + bytes.length + " bytes");
            }
            return new MasterKey(new SecretKeySpec(bytes, "AES")); // SecretKeySpec keeps its own copy
        } finally {
            Arrays.fill(bytes, (byte) 0); // wipe our copy of the secret
        }
    }

    /** The AES key itself; only for {@link KeyWrapper} in this package. */
    SecretKey secretKey() {
        return key;
    }

    /** Never shows the key. */
    @Override
    public String toString() {
        return "MasterKey[hidden]";
    }
}
