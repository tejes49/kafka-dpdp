package io.github.tejes49.dpdp.keys;

import java.security.NoSuchAlgorithmException;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Small helpers shared by the key stores in this package. */
final class SubjectKeys {

    private SubjectKeys() {
    }

    /** A new random AES-256 key from the JDK's KeyGenerator. */
    static SecretKey newAes256Key() {
        try {
            // A new KeyGenerator per call, because KeyGenerator is not thread-safe.
            KeyGenerator generator = KeyGenerator.getInstance("AES");
            generator.init(256);
            return generator.generateKey();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("AES is not available in this JVM", e);
        }
    }

    static void checkSubjectId(String subjectId) {
        if (subjectId == null || subjectId.isEmpty()) {
            throw new IllegalArgumentException("subjectId must not be null or empty");
        }
    }
}
