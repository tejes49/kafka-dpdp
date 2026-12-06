package io.github.tejes49.dpdp.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Encrypts and decrypts a single text field with AES-256-GCM.
 *
 * <p>Encrypted values look like this:
 * <pre>enc:v1:&lt;subjectId&gt;:&lt;base64(iv + ciphertext)&gt;</pre>
 *
 * <ul>
 *   <li>A new random 12-byte IV is used for every call to {@link #encrypt}, so the same
 *       text encrypts to a different value each time.</li>
 *   <li>The header {@code enc:v1:<subjectId>} is authenticated (GCM "associated data"),
 *       so changing the subject ID in a stored value makes decryption fail.</li>
 *   <li>Decryption fails with {@link FieldEncryptionException} if the key is wrong or
 *       any part of the value was changed.</li>
 * </ul>
 *
 * <p>This class is thread-safe.
 */
public final class FieldEncryptor {

    /** Every encrypted value starts with this. */
    public static final String PREFIX = "enc:v1:";

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private static final int KEY_LENGTH_BYTES = 32; // 256 bits

    private static final SecureRandom RANDOM = new SecureRandom();

    private FieldEncryptor() {
        // static methods only
    }

    /**
     * Encrypts {@code plaintext} for the given subject.
     *
     * @param subjectId the person the data belongs to; must not be empty
     * @param key       that person's AES-256 key
     * @param plaintext the text to protect
     * @return a value in the form {@code enc:v1:<subjectId>:<base64>}
     * @throws FieldEncryptionException if the key is not a 256-bit AES key
     */
    public static String encrypt(String subjectId, SecretKey key, String plaintext) {
        Objects.requireNonNull(plaintext, "plaintext");
        checkSubjectId(subjectId);
        checkKey(key);

        String header = PREFIX + subjectId;
        byte[] iv = new byte[IV_LENGTH_BYTES];
        RANDOM.nextBytes(iv);

        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            cipher.updateAAD(header.getBytes(StandardCharsets.UTF_8));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            byte[] ivAndCiphertext = ByteBuffer.allocate(iv.length + ciphertext.length)
                    .put(iv)
                    .put(ciphertext)
                    .array();
            return header + ":" + Base64.getEncoder().encodeToString(ivAndCiphertext);
        } catch (GeneralSecurityException e) {
            throw new FieldEncryptionException("Encryption failed", e);
        }
    }

    /**
     * Decrypts a value made by {@link #encrypt}.
     *
     * @param encrypted a value in the form {@code enc:v1:<subjectId>:<base64>}
     * @param key       the subject's AES-256 key
     * @return the original text
     * @throws FieldEncryptionException if the value is malformed, the key is wrong,
     *                                  or the value was tampered with
     */
    public static String decrypt(String encrypted, SecretKey key) {
        checkKey(key);
        int lastColon = checkFormat(encrypted);
        String header = encrypted.substring(0, lastColon);

        byte[] ivAndCiphertext;
        try {
            ivAndCiphertext = Base64.getDecoder().decode(encrypted.substring(lastColon + 1));
        } catch (IllegalArgumentException e) {
            throw new FieldEncryptionException("Encrypted value is not valid Base64", e);
        }
        if (ivAndCiphertext.length < IV_LENGTH_BYTES + TAG_LENGTH_BITS / 8) {
            throw new FieldEncryptionException("Encrypted value is too short");
        }

        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key,
                    new GCMParameterSpec(TAG_LENGTH_BITS, ivAndCiphertext, 0, IV_LENGTH_BYTES));
            cipher.updateAAD(header.getBytes(StandardCharsets.UTF_8));
            byte[] plaintext = cipher.doFinal(ivAndCiphertext, IV_LENGTH_BYTES,
                    ivAndCiphertext.length - IV_LENGTH_BYTES);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (AEADBadTagException e) {
            throw new FieldEncryptionException("Wrong key or tampered data", e);
        } catch (GeneralSecurityException e) {
            throw new FieldEncryptionException("Decryption failed", e);
        }
    }

    /**
     * Tells whether a value looks like it was made by {@link #encrypt}.
     *
     * @param value any text, may be {@code null}
     * @return {@code true} if it starts with {@code enc:v1:}
     */
    public static boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    /**
     * Reads the subject ID out of an encrypted value, without decrypting it.
     * Use it to find which key to decrypt with.
     *
     * @param encrypted a value in the form {@code enc:v1:<subjectId>:<base64>}
     * @return the subject ID
     * @throws FieldEncryptionException if the value is malformed
     */
    public static String subjectIdOf(String encrypted) {
        int lastColon = checkFormat(encrypted);
        return encrypted.substring(PREFIX.length(), lastColon);
    }

    /** Checks the shape of an encrypted value and returns the index of its last ':'. */
    private static int checkFormat(String encrypted) {
        if (!isEncrypted(encrypted)) {
            throw new FieldEncryptionException("Value does not start with " + PREFIX);
        }
        // Base64 never contains ':', so the last ':' separates the header from the data.
        // This also lets a subject ID contain ':' itself.
        int lastColon = encrypted.lastIndexOf(':');
        if (lastColon <= PREFIX.length()) {
            throw new FieldEncryptionException("Encrypted value has no subject ID or no data");
        }
        return lastColon;
    }

    private static void checkSubjectId(String subjectId) {
        if (subjectId == null || subjectId.isEmpty()) {
            throw new IllegalArgumentException("subjectId must not be null or empty");
        }
    }

    private static void checkKey(SecretKey key) {
        Objects.requireNonNull(key, "key");
        byte[] encoded = key.getEncoded();
        if (!"AES".equalsIgnoreCase(key.getAlgorithm())
                || encoded == null || encoded.length != KEY_LENGTH_BYTES) {
            throw new FieldEncryptionException("Key must be a 256-bit AES key");
        }
    }
}
