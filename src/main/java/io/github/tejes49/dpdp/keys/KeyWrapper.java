package io.github.tejes49.dpdp.keys;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encrypts ("wraps") a subject's AES-256 key with the {@link MasterKey}, so subject keys can
 * be stored somewhere others can read (such as a Kafka topic) without being usable.
 *
 * <p>Wrapped format (61 bytes):
 * <pre>[version = 1 (1 byte)][IV (12 bytes)][encrypted key (32 bytes) + GCM tag (16 bytes)]</pre>
 *
 * <p>The subject ID and the version are authenticated (GCM associated data), so a wrapped key
 * copied into another subject's record will not unwrap. Thread-safe. Used inside this package
 * only; applications never need to call it.
 */
final class KeyWrapper {

    private static final byte VERSION = 1;
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private static final int KEY_LENGTH_BYTES = 32;
    static final int WRAPPED_LENGTH = 1 + IV_LENGTH_BYTES + KEY_LENGTH_BYTES + TAG_LENGTH_BITS / 8;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKey masterKey;

    KeyWrapper(MasterKey masterKey) {
        this.masterKey = Objects.requireNonNull(masterKey, "masterKey").secretKey();
    }

    /**
     * @param subjectKey the subject's AES-256 key
     * @param subjectId  the subject it belongs to; bound to the result
     * @return the wrapped key, safe to store
     */
    byte[] wrap(SecretKey subjectKey, String subjectId) {
        Objects.requireNonNull(subjectKey, "subjectKey");
        checkSubjectId(subjectId);
        byte[] raw = subjectKey.getEncoded();
        if (!"AES".equalsIgnoreCase(subjectKey.getAlgorithm()) || raw == null || raw.length != KEY_LENGTH_BYTES) {
            throw new IllegalArgumentException("subject key must be a 256-bit AES key");
        }
        byte[] iv = new byte[IV_LENGTH_BYTES];
        RANDOM.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, masterKey, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            cipher.updateAAD(associatedData(subjectId));
            byte[] encrypted = cipher.doFinal(raw);
            return ByteBuffer.allocate(WRAPPED_LENGTH).put(VERSION).put(iv).put(encrypted).array();
        } catch (GeneralSecurityException e) {
            throw new KeyWrappingException("Could not wrap key for subject " + subjectId, e);
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    /**
     * @param wrapped   bytes made by {@link #wrap}
     * @param subjectId the subject the key must belong to
     * @return the subject's AES-256 key
     * @throws KeyWrappingException if the master key is wrong, the bytes were changed,
     *                              or they belong to another subject
     */
    SecretKey unwrap(byte[] wrapped, String subjectId) {
        Objects.requireNonNull(wrapped, "wrapped");
        checkSubjectId(subjectId);
        if (wrapped.length != WRAPPED_LENGTH) {
            throw new KeyWrappingException("Wrapped key for subject " + subjectId + " has length "
                    + wrapped.length + ", expected " + WRAPPED_LENGTH);
        }
        if (wrapped[0] != VERSION) {
            throw new KeyWrappingException("Unknown wrapped key version " + wrapped[0]
                    + " for subject " + subjectId);
        }
        byte[] raw = null;
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, masterKey,
                    new GCMParameterSpec(TAG_LENGTH_BITS, wrapped, 1, IV_LENGTH_BYTES));
            cipher.updateAAD(associatedData(subjectId));
            int start = 1 + IV_LENGTH_BYTES;
            raw = cipher.doFinal(wrapped, start, wrapped.length - start);
            return new SecretKeySpec(raw, "AES");
        } catch (AEADBadTagException e) {
            throw new KeyWrappingException("Cannot unwrap key for subject " + subjectId
                    + ": wrong master key, tampered data, or key of another subject", e);
        } catch (GeneralSecurityException e) {
            throw new KeyWrappingException("Could not unwrap key for subject " + subjectId, e);
        } finally {
            if (raw != null) {
                Arrays.fill(raw, (byte) 0);
            }
        }
    }

    /** "dpdp-key:v1:<subjectId>": ties the wrapped key to its version and subject. */
    private static byte[] associatedData(String subjectId) {
        return ("dpdp-key:v" + VERSION + ":" + subjectId).getBytes(StandardCharsets.UTF_8);
    }

    private static void checkSubjectId(String subjectId) {
        if (subjectId == null || subjectId.isEmpty()) {
            throw new IllegalArgumentException("subjectId must not be null or empty");
        }
    }
}
