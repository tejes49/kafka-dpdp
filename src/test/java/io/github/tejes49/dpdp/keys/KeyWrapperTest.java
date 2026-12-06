package io.github.tejes49.dpdp.keys;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import io.github.tejes49.dpdp.crypto.FieldEncryptor;

class KeyWrapperTest {

    // SAMPLE Aadhaar number with a valid checksum, not a real person's.
    private static final String SAMPLE_AADHAAR = "234567890124";

    private static MasterKey newMasterKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return MasterKey.fromBase64(Base64.getEncoder().encodeToString(bytes));
    }

    private final KeyWrapper wrapper = new KeyWrapper(newMasterKey());
    private final SecretKey subjectKey = new InMemoryKeyStore().getOrCreate("alice");

    // ---- roundtrip ----

    @Test
    void unwrapGivesBackTheSameKey() {
        byte[] wrapped = wrapper.wrap(subjectKey, "alice");

        SecretKey unwrapped = wrapper.unwrap(wrapped, "alice");

        assertArrayEquals(subjectKey.getEncoded(), unwrapped.getEncoded());
        assertEquals("AES", unwrapped.getAlgorithm());
    }

    @Test
    void unwrappedKeyDecryptsDataEncryptedWithTheOriginal() {
        String stored = FieldEncryptor.encrypt("alice", subjectKey, SAMPLE_AADHAAR);

        SecretKey unwrapped = wrapper.unwrap(wrapper.wrap(subjectKey, "alice"), "alice");

        assertEquals(SAMPLE_AADHAAR, FieldEncryptor.decrypt(stored, unwrapped));
    }

    @Test
    void wrappedBytesHaveTheDocumentedShapeAndDoNotContainTheKey() {
        byte[] wrapped = wrapper.wrap(subjectKey, "alice");

        assertEquals(61, wrapped.length, "1 version + 12 IV + 32 key + 16 tag");
        assertEquals(1, wrapped[0], "version byte");
        assertFalse(contains(wrapped, subjectKey.getEncoded()), "raw key must not appear");
    }

    @Test
    void wrappingTheSameKeyTwiceGivesDifferentBytes() {
        byte[] first = wrapper.wrap(subjectKey, "alice");
        byte[] second = wrapper.wrap(subjectKey, "alice");

        assertFalse(Arrays.equals(first, second), "a fresh random IV every time");
        assertArrayEquals(wrapper.unwrap(first, "alice").getEncoded(),
                wrapper.unwrap(second, "alice").getEncoded());
    }

    // ---- must fail ----

    @Test
    void wrongMasterKeyFails() {
        byte[] wrapped = wrapper.wrap(subjectKey, "alice");
        KeyWrapper otherMaster = new KeyWrapper(newMasterKey());

        assertThrows(KeyWrappingException.class, () -> otherMaster.unwrap(wrapped, "alice"));
    }

    @Test
    void keyMovedToAnotherSubjectFails() {
        byte[] alicesWrappedKey = wrapper.wrap(subjectKey, "alice");

        assertThrows(KeyWrappingException.class, () -> wrapper.unwrap(alicesWrappedKey, "bob"));
    }

    @Test
    void tamperedBytesFail() {
        byte[] wrapped = wrapper.wrap(subjectKey, "alice");
        for (int i = 1; i < wrapped.length; i++) { // every byte after the version
            byte[] tampered = wrapped.clone();
            tampered[i] ^= 1;
            assertThrows(KeyWrappingException.class, () -> wrapper.unwrap(tampered, "alice"), "byte " + i);
        }
    }

    @Test
    void wrongLengthOrVersionFails() {
        byte[] wrapped = wrapper.wrap(subjectKey, "alice");

        assertThrows(KeyWrappingException.class,
                () -> wrapper.unwrap(Arrays.copyOf(wrapped, 60), "alice"));
        assertThrows(KeyWrappingException.class,
                () -> wrapper.unwrap(Arrays.copyOf(wrapped, 62), "alice"));
        byte[] version2 = wrapped.clone();
        version2[0] = 2;
        assertThrows(KeyWrappingException.class, () -> wrapper.unwrap(version2, "alice"));
    }

    // ---- input checks ----

    @Test
    void rejectsSubjectKeysThatAreNot256Bit() {
        SecretKey aes128 = new SecretKeySpec(new byte[16], "AES");

        assertThrows(IllegalArgumentException.class, () -> wrapper.wrap(aes128, "alice"));
    }

    @Test
    void rejectsEmptySubjectIdAndNulls() {
        assertThrows(IllegalArgumentException.class, () -> wrapper.wrap(subjectKey, ""));
        assertThrows(IllegalArgumentException.class, () -> wrapper.unwrap(new byte[61], ""));
        assertThrows(NullPointerException.class, () -> wrapper.wrap(null, "alice"));
        assertThrows(NullPointerException.class, () -> wrapper.unwrap(null, "alice"));
        assertThrows(NullPointerException.class, () -> new KeyWrapper(null));
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
