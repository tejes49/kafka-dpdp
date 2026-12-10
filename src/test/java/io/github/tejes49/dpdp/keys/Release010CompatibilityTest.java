package io.github.tejes49.dpdp.keys;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.tejes49.dpdp.crypto.FieldEncryptor;
import io.github.tejes49.dpdp.kafka.DpdpDeserializer;

/**
 * Data written by the released 0.1.0 must stay readable in every later version.
 *
 * <p>The values below were made <b>once</b> by running the published
 * {@code io.github.tejes49:kafka-dpdp:0.1.0} jar (not this code), and pasted in here. They must
 * <b>never be regenerated or edited</b>: if a test here fails, the change that broke it would
 * break real users' data in Kafka, so fix the change, not the test.
 *
 * <p>TEST-ONLY keys: made at random just for these fixtures. They protect nothing real, and
 * the personal data is SAMPLE data, not real people's.
 */
class Release010CompatibilityTest {

    // ---- the two keys used by 0.1.0 to make the fixtures ----
    private static final String MASTER_KEY_BASE64 = "kt5LIPJzva9qnDBaVhujMb4uaCY2VL6iHcWfwFMLQOA=";
    private static final String SUBJECT_KEY_BASE64 = "3QLtHYwKiqi3qhdJEAZ/YWZ1v56wEvBcs9iPhxQBDYU=";
    private static final String SUBJECT = "C-1001";

    // ---- made by 0.1.0 ----

    /** FieldEncryptor.encrypt("C-1001", subjectKey, "234567890124"). */
    private static final String WHOLE_FIELD_VALUE =
            "enc:v1:C-1001:97esoyy7AcP9P1r1hZWwloIW9oBiQi2KMiEQcQbd6mt2cziRmsL9+g==";

    /** The value KafkaKeyStore writes to dpdp-keys for C-1001: the subject key wrapped (61 bytes). */
    private static final String WRAPPED_KEY_RECORD =
            "AR2WfJBL9dz6PGu6RrrRh/LoaRZog6y6qsCLIQjQU9Uh1ORQcbcz6we1G3WiIa7Y3jWovVBDkz7lpj3T6g==";

    /** The value KafkaKeyStore writes to dpdp-keys on forget(). */
    private static final String ERASED_MARKER_RECORD = "dpdp-erased:v1";

    /** A whole message as written to Kafka by the 0.1.0 DpdpSerializer (all four types enabled). */
    private static final String MESSAGE = "{\"customerId\":\"C-1001\",\"name\":\"Ravi\","
            + "\"aadhaar\":\"enc:v1:C-1001:eDU5i0+RWZpFvcASLvYy1AlNcHVYRORtHo6koZWxM5Fbwwm3OL3uIeC7\","
            + "\"kyc\":{\"pan\":\"enc:v1:C-1001:eCd7GG6mxyDHRmIUWYRdli9/IaLainiMO9sjpeh0VdEPewJ9Aqw=\"},"
            + "\"contacts\":[\"enc:v1:C-1001:rsqRdZHG1BwMGEPQybk+5/3LGU0SnQC7WFS8NKSL9mOyMv4w9XqwM1hUyw==\","
            + "\"enc:v1:C-1001:7rQjgpWkRnb4OnXg/FEyorK/kRAwK9lX0Xlxcqv10IwLZzfVaS5LZZSHfxiN\"],"
            + "\"note\":\"Call me on 9876543210\"}";

    private static SecretKey subjectKey() {
        return new SecretKeySpec(Base64.getDecoder().decode(SUBJECT_KEY_BASE64), "AES");
    }

    private static KeyWrapper wrapper() {
        return new KeyWrapper(MasterKey.fromBase64(MASTER_KEY_BASE64));
    }

    private static byte[] wrappedRecord() {
        return Base64.getDecoder().decode(WRAPPED_KEY_RECORD);
    }

    /** A KeyStore that answers from the key-topic state, like KafkaKeyStore does. */
    private static KeyStore storeReading(KeyLogState state) {
        return new KeyStore() {
            @Override
            public SecretKey getOrCreate(String subjectId) {
                throw new UnsupportedOperationException("read-only");
            }

            @Override
            public Optional<SecretKey> find(String subjectId) {
                KeyLogState.Entry entry = state.get(subjectId);
                return entry == null ? Optional.empty() : Optional.ofNullable(entry.key);
            }

            @Override
            public boolean forget(String subjectId) {
                throw new UnsupportedOperationException("read-only");
            }

            @Override
            public boolean isForgotten(String subjectId) {
                KeyLogState.Entry entry = state.get(subjectId);
                return entry != null && entry.isErased();
            }

            @Override
            public void addErasureListener(ErasureListener listener) {
            }
        };
    }

    // ---- the encrypted field ----

    @Test
    void wholeFieldValueFrom010StillDecrypts() {
        assertTrue(FieldEncryptor.isEncrypted(WHOLE_FIELD_VALUE));
        assertEquals(SUBJECT, FieldEncryptor.subjectIdOf(WHOLE_FIELD_VALUE));
        assertEquals("234567890124", FieldEncryptor.decrypt(WHOLE_FIELD_VALUE, subjectKey()));
    }

    // ---- the key topic records ----

    @Test
    void wrappedKeyRecordFrom010StillUnwraps() {
        byte[] record = wrappedRecord();
        assertEquals(61, record.length);
        assertEquals(1, record[0], "wrapped-key format version");

        SecretKey unwrapped = wrapper().unwrap(record, SUBJECT);

        assertArrayEquals(subjectKey().getEncoded(), unwrapped.getEncoded());
    }

    @Test
    void keyTopicRecordsFrom010AreReadTheSameWay() {
        KeyLogState state = new KeyLogState(wrapper());

        state.apply(SUBJECT, wrappedRecord(), 0, 0);
        KeyLogState.Entry entry = state.get(SUBJECT);
        assertNotNull(entry.key, "key record from 0.1.0 is usable");
        assertNull(entry.error);
        assertArrayEquals(subjectKey().getEncoded(), entry.key.getEncoded());

        state.apply(SUBJECT, ERASED_MARKER_RECORD.getBytes(StandardCharsets.US_ASCII), 0, 1);
        assertTrue(state.get(SUBJECT).isErased(), "erased marker from 0.1.0 is still recognised");
    }

    @Test
    void erasedMarkerValueHasNotChanged() {
        assertArrayEquals(ERASED_MARKER_RECORD.getBytes(StandardCharsets.US_ASCII), KeyLogState.ERASED_MARKER);
    }

    // ---- the whole path: key topic -> key -> message ----

    @Test
    void messageFrom010IsReadBackByThe020Deserializer() {
        KeyLogState state = new KeyLogState(wrapper());
        state.apply(SUBJECT, wrappedRecord(), 0, 0);

        JsonNode out = new DpdpDeserializer(storeReading(state))
                .deserialize("customers", MESSAGE.getBytes(StandardCharsets.UTF_8));

        assertEquals("2345 6789 0124", out.get("aadhaar").asText());
        assertEquals("ABCPE1234F", out.at("/kyc/pan").asText());
        assertEquals("+91 98765 43210", out.at("/contacts/0").asText());
        assertEquals("ravi.kumar@okaxis", out.at("/contacts/1").asText());
        // 0.1.0 had no free-text mode, so this stayed plain text, and 0.2.0 leaves it alone.
        assertEquals("Call me on 9876543210", out.get("note").asText());
        assertEquals("Ravi", out.get("name").asText());
        assertEquals(SUBJECT, out.get("customerId").asText());
    }

    @Test
    void messageFrom010IsErasedAfterA010EraseRecord() {
        KeyLogState state = new KeyLogState(wrapper());
        state.apply(SUBJECT, wrappedRecord(), 0, 0);
        state.apply(SUBJECT, ERASED_MARKER_RECORD.getBytes(StandardCharsets.US_ASCII), 0, 1);

        JsonNode out = new DpdpDeserializer(storeReading(state))
                .deserialize("customers", MESSAGE.getBytes(StandardCharsets.UTF_8));

        assertEquals(DpdpDeserializer.ERASED, out.get("aadhaar").asText());
        assertEquals(DpdpDeserializer.ERASED, out.at("/contacts/1").asText());
        assertEquals("Ravi", out.get("name").asText());
    }
}
