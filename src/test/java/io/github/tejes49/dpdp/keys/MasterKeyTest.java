package io.github.tejes49.dpdp.keys;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class MasterKeyTest {

    private static byte[] randomBytes(int n) {
        byte[] bytes = new byte[n];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    private static final byte[] KEY_BYTES = randomBytes(32);
    private static final String KEY_BASE64 = Base64.getEncoder().encodeToString(KEY_BYTES);

    // ---- fromBase64 ----

    @Test
    void loadsA256BitKeyFromBase64() {
        MasterKey master = MasterKey.fromBase64(KEY_BASE64);

        assertEquals("AES", master.secretKey().getAlgorithm());
        assertArrayEquals(KEY_BYTES, master.secretKey().getEncoded());
    }

    @Test
    void ignoresSurroundingWhitespaceAndNewlines() {
        // "openssl rand -base64 32 > file" leaves a newline at the end
        MasterKey master = MasterKey.fromBase64("  " + KEY_BASE64 + "\n");

        assertArrayEquals(KEY_BYTES, master.secretKey().getEncoded());
    }

    @ParameterizedTest
    @ValueSource(ints = {16, 24, 31, 33, 64})
    void rejectsKeysThatAreNot32Bytes(int length) {
        String base64 = Base64.getEncoder().encodeToString(randomBytes(length));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> MasterKey.fromBase64(base64));
        assertTrue(e.getMessage().contains("32 bytes"), e.getMessage());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "not*base64!", "!!!!"})
    void rejectsEmptyOrNonBase64(String value) {
        assertThrows(IllegalArgumentException.class, () -> MasterKey.fromBase64(value));
    }

    @Test
    void toStringNeverShowsTheKey() {
        String text = MasterKey.fromBase64(KEY_BASE64).toString();

        assertEquals("MasterKey[hidden]", text);
        assertFalse(text.contains(KEY_BASE64));
    }

    // ---- fromEnvironment ----

    @Test
    void loadsFromTheEnvironmentVariable() {
        MasterKey master = MasterKey.fromEnvironment(Map.of("DPDP_MASTER_KEY", KEY_BASE64)::get);

        assertArrayEquals(KEY_BYTES, master.secretKey().getEncoded());
    }

    @Test
    void missingEnvironmentVariableFailsWithAHelpfulMessage() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> MasterKey.fromEnvironment(Map.<String, String>of()::get));

        assertTrue(e.getMessage().contains("DPDP_MASTER_KEY"), e.getMessage());
        assertTrue(e.getMessage().contains("openssl rand -base64 32"), e.getMessage());
    }

    @Test
    void invalidEnvironmentVariableFailsWithoutRevealingIt() {
        String tooShort = Base64.getEncoder().encodeToString(randomBytes(16));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> MasterKey.fromEnvironment(Map.of("DPDP_MASTER_KEY", tooShort)::get));

        assertTrue(e.getMessage().contains("DPDP_MASTER_KEY"), e.getMessage());
        assertFalse(e.getMessage().contains(tooShort), "secret must not appear in the message");
    }

    @Test
    void publicFromEnvironmentReadsTheRealEnvironment() {
        assumeTrue(System.getenv(MasterKey.ENV_VAR) == null, "skipped: DPDP_MASTER_KEY is set on this machine");

        assertThrows(IllegalStateException.class, MasterKey::fromEnvironment);
    }
}
