package io.github.tejes49.dpdp.crypto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.NoSuchAlgorithmException;
import java.util.Base64;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FieldEncryptorTest {

    // Checksum-valid SAMPLE Aadhaar number, not a real person's.
    private static final String SAMPLE_AADHAAR = "234567890124";
    private static final String SUBJECT = "user-42";

    private static SecretKey newAes256Key() throws NoSuchAlgorithmException {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        return generator.generateKey();
    }

    // ---- roundtrip ----

    @ParameterizedTest
    @ValueSource(strings = {SAMPLE_AADHAAR, "ABCDE1234F", "", "नमस्ते 🙂"})
    void decryptGivesBackTheOriginalText(String plaintext) throws Exception {
        SecretKey key = newAes256Key();

        String encrypted = FieldEncryptor.encrypt(SUBJECT, key, plaintext);

        assertEquals(plaintext, FieldEncryptor.decrypt(encrypted, key));
    }

    @Test
    void outputHasTheExpectedFormat() throws Exception {
        String encrypted = FieldEncryptor.encrypt(SUBJECT, newAes256Key(), SAMPLE_AADHAAR);

        assertTrue(encrypted.startsWith("enc:v1:user-42:"), encrypted);
        assertFalse(encrypted.contains(SAMPLE_AADHAAR), "plaintext must not leak");
        String base64 = encrypted.substring("enc:v1:user-42:".length());
        // 12-byte IV + 12 bytes of text + 16-byte GCM tag
        assertEquals(12 + 12 + 16, Base64.getDecoder().decode(base64).length);
    }

    // ---- random IV ----

    @Test
    void sameTextEncryptsDifferentlyEachTime() throws Exception {
        SecretKey key = newAes256Key();

        String first = FieldEncryptor.encrypt(SUBJECT, key, SAMPLE_AADHAAR);
        String second = FieldEncryptor.encrypt(SUBJECT, key, SAMPLE_AADHAAR);

        assertNotEquals(first, second);
        assertEquals(SAMPLE_AADHAAR, FieldEncryptor.decrypt(first, key));
        assertEquals(SAMPLE_AADHAAR, FieldEncryptor.decrypt(second, key));
    }

    // ---- wrong key ----

    @Test
    void wrongKeyFails() throws Exception {
        String encrypted = FieldEncryptor.encrypt(SUBJECT, newAes256Key(), SAMPLE_AADHAAR);
        SecretKey otherKey = newAes256Key();

        assertThrows(FieldEncryptionException.class,
                () -> FieldEncryptor.decrypt(encrypted, otherKey));
    }

    // ---- tampering ----

    @Test
    void tamperedCiphertextFails() throws Exception {
        SecretKey key = newAes256Key();
        String encrypted = FieldEncryptor.encrypt(SUBJECT, key, SAMPLE_AADHAAR);

        int lastColon = encrypted.lastIndexOf(':');
        byte[] bytes = Base64.getDecoder().decode(encrypted.substring(lastColon + 1));
        bytes[bytes.length / 2] ^= 1; // flip a single bit
        String tampered = encrypted.substring(0, lastColon + 1)
                + Base64.getEncoder().encodeToString(bytes);

        assertThrows(FieldEncryptionException.class,
                () -> FieldEncryptor.decrypt(tampered, key));
    }

    @Test
    void changingTheSubjectIdFails() throws Exception {
        SecretKey key = newAes256Key();
        String encrypted = FieldEncryptor.encrypt("alice", key, SAMPLE_AADHAAR);

        String movedToBob = encrypted.replace("enc:v1:alice:", "enc:v1:bob:");

        assertThrows(FieldEncryptionException.class,
                () -> FieldEncryptor.decrypt(movedToBob, key));
    }

    // ---- input checks ----

    @Test
    void rejectsKeysThatAreNot256Bit() {
        SecretKey aes128 = new SecretKeySpec(new byte[16], "AES");

        assertThrows(FieldEncryptionException.class,
                () -> FieldEncryptor.encrypt(SUBJECT, aes128, SAMPLE_AADHAAR));
    }

    @ParameterizedTest
    @ValueSource(strings = {"hello", "enc:v1:", "enc:v1:user-42", "enc:v1:user-42:not*base64", "enc:v1:user-42:AAAA"})
    void malformedValuesFail(String bad) throws Exception {
        SecretKey key = newAes256Key();

        assertThrows(FieldEncryptionException.class, () -> FieldEncryptor.decrypt(bad, key));
    }

    @Test
    void subjectIdCanBeReadWithoutTheKey() throws Exception {
        SecretKey key = newAes256Key();
        String encrypted = FieldEncryptor.encrypt("tenant:7:user", key, SAMPLE_AADHAAR);

        assertTrue(FieldEncryptor.isEncrypted(encrypted));
        assertFalse(FieldEncryptor.isEncrypted(SAMPLE_AADHAAR));
        assertEquals("tenant:7:user", FieldEncryptor.subjectIdOf(encrypted));
        assertEquals(SAMPLE_AADHAAR, FieldEncryptor.decrypt(encrypted, key));
    }
}
