package io.github.tejes49.dpdp.kafka;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.kafka.common.errors.SerializationException;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.tejes49.dpdp.crypto.FieldEncryptor;
import io.github.tejes49.dpdp.detect.PiiScanner;
import io.github.tejes49.dpdp.detect.PiiType;
import io.github.tejes49.dpdp.keys.InMemoryKeyStore;
import io.github.tejes49.dpdp.keys.SubjectErasedException;

@SuppressWarnings("resource") // DpdpSerializer.close() does nothing, so not closing it is fine
class DpdpSerializerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TOPIC = "customers";

    // SAMPLE values only, never real people's data.
    private static final String MESSAGE = """
            {
              "customerId": "C-1001",
              "name": "Ravi",
              "aadhaar": "2345 6789 0124",
              "aadhaarAsNumber": 234567890124,
              "amount": 1500,
              "kyc": { "pan": "ABCPE1234F", "verified": true },
              "contacts": [
                { "type": "mobile", "value": "+91 98765 43210" },
                { "type": "upi", "value": "ravi.kumar@okaxis" }
              ],
              "phones": ["9876543210", "not a phone"]
            }
            """;

    private final InMemoryKeyStore keyStore = new InMemoryKeyStore();
    private final DpdpSerializer serializer =
            new DpdpSerializer(keyStore, PiiScanner.allTypes(), "customerId");

    private static JsonNode json(byte[] bytes) throws Exception {
        return MAPPER.readTree(bytes);
    }

    /** Decrypts one encrypted field using the test's key store. */
    private String decrypt(JsonNode field) {
        String value = field.asText();
        assertTrue(FieldEncryptor.isEncrypted(value), "expected encrypted, got: " + value);
        String subject = FieldEncryptor.subjectIdOf(value);
        return FieldEncryptor.decrypt(value, keyStore.find(subject).orElseThrow());
    }

    // ---- what gets encrypted ----

    @Test
    void encryptsPiiAtTheTopLevelAndLeavesOtherFieldsAlone() throws Exception {
        JsonNode out = json(serializer.serialize(TOPIC, MESSAGE));

        assertEquals("2345 6789 0124", decrypt(out.get("aadhaar")));
        assertEquals("C-1001", out.get("customerId").asText(), "subject ID stays readable");
        assertEquals("Ravi", out.get("name").asText());
        assertEquals(1500, out.get("amount").asInt());
    }

    @Test
    void encryptsPiiInNestedObjectsAndArrays() throws Exception {
        JsonNode out = json(serializer.serialize(TOPIC, MESSAGE));

        assertEquals("ABCPE1234F", decrypt(out.at("/kyc/pan")));
        assertTrue(out.at("/kyc/verified").asBoolean());
        assertEquals("+91 98765 43210", decrypt(out.at("/contacts/0/value")));
        assertEquals("ravi.kumar@okaxis", decrypt(out.at("/contacts/1/value")));
        assertEquals("mobile", out.at("/contacts/0/type").asText());
        assertEquals("9876543210", decrypt(out.at("/phones/0")));
        assertEquals("not a phone", out.at("/phones/1").asText());
    }

    @Test
    void encryptsPiiSentAsANumber() throws Exception {
        JsonNode out = json(serializer.serialize(TOPIC, MESSAGE));

        assertTrue(out.get("aadhaarAsNumber").isTextual(), "becomes a string once encrypted");
        assertEquals("234567890124", decrypt(out.get("aadhaarAsNumber")));
    }

    @Test
    void noPlainPiiIsLeftInTheBytes() {
        String out = new String(serializer.serialize(TOPIC, MESSAGE), StandardCharsets.UTF_8);

        for (String pii : List.of("2345 6789 0124", "234567890124", "ABCPE1234F",
                "98765 43210", "9876543210", "ravi.kumar@okaxis")) {
            assertFalse(out.contains(pii), "leaked: " + pii);
        }
    }

    @Test
    void usesTheSubjectsOwnKey() throws Exception {
        JsonNode out = json(serializer.serialize(TOPIC, MESSAGE));

        assertEquals("C-1001", FieldEncryptor.subjectIdOf(out.get("aadhaar").asText()));
        assertTrue(keyStore.find("C-1001").isPresent());
    }

    @Test
    void gstinIsLeftAloneByDefaultLikeIn010() throws Exception {
        String message = "{\"customerId\":\"C-1001\",\"gstin\":\"27ABCPE1234F1ZB\"}"; // made-up sample

        JsonNode out = json(serializer.serialize(TOPIC, message));

        assertEquals("27ABCPE1234F1ZB", out.get("gstin").asText());
    }

    @Test
    void gstinIsEncryptedWhenEnabled() throws Exception {
        DpdpSerializer withGstin = new DpdpSerializer(
                keyStore, PiiScanner.fromConfig("AADHAAR,PAN,UPI,PHONE,GSTIN"), "customerId");
        String message = "{\"customerId\":\"C-1001\",\"gstin\":\"27ABCPE1234F1ZB\"}"; // made-up sample

        JsonNode out = json(withGstin.serialize(TOPIC, message));

        assertEquals("27ABCPE1234F1ZB", decrypt(out.get("gstin")));
    }

    @Test
    void encryptsOnlyTheEnabledTypes() throws Exception {
        DpdpSerializer aadhaarOnly = new DpdpSerializer(
                keyStore, new PiiScanner(EnumSet.of(PiiType.AADHAAR)), "customerId");

        JsonNode out = json(aadhaarOnly.serialize(TOPIC, MESSAGE));

        assertEquals("2345 6789 0124", decrypt(out.get("aadhaar")));
        assertEquals("ABCPE1234F", out.at("/kyc/pan").asText(), "PAN not enabled");
        assertEquals("9876543210", out.at("/phones/0").asText(), "PHONE not enabled");
    }

    @Test
    void alreadyEncryptedValuesAreNotEncryptedTwice() {
        byte[] once = serializer.serialize(TOPIC, MESSAGE);
        byte[] twice = serializer.serialize(TOPIC, once);

        assertArrayEquals(once, twice);
    }

    // ---- subject ID ----

    @Test
    void readsANestedSubjectField() throws Exception {
        DpdpSerializer nested = new DpdpSerializer(keyStore, PiiScanner.allTypes(), "customer.id");

        JsonNode out = json(nested.serialize(TOPIC,
                "{\"customer\":{\"id\":\"C-7\"},\"pan\":\"ABCPE1234F\"}"));

        assertEquals("C-7", FieldEncryptor.subjectIdOf(out.get("pan").asText()));
        assertEquals("ABCPE1234F", decrypt(out.get("pan")));
    }

    @Test
    void acceptsANumericSubjectId() throws Exception {
        JsonNode out = json(serializer.serialize(TOPIC, "{\"customerId\":1001,\"pan\":\"ABCPE1234F\"}"));

        assertEquals("1001", FieldEncryptor.subjectIdOf(out.get("pan").asText()));
    }

    @Test
    void failsWhenThereIsPiiButNoSubjectId() {
        assertThrows(SerializationException.class,
                () -> serializer.serialize(TOPIC, "{\"pan\":\"ABCPE1234F\"}"));
        assertThrows(SerializationException.class,
                () -> serializer.serialize(TOPIC, "{\"customerId\":\"\",\"pan\":\"ABCPE1234F\"}"));
        assertThrows(SerializationException.class,
                () -> serializer.serialize(TOPIC, "{\"customerId\":{\"x\":1},\"pan\":\"ABCPE1234F\"}"));
    }

    @Test
    void noSubjectIdNeededWhenThereIsNoPii() throws Exception {
        String noPii = "{\"event\":\"login\",\"count\":3}";

        assertEquals(MAPPER.readTree(noPii), json(serializer.serialize(TOPIC, noPii)));
    }

    @Test
    void failsWhenTheSubjectIdIsItselfPii() {
        assertThrows(SerializationException.class,
                () -> serializer.serialize(TOPIC, "{\"customerId\":\"9876543210\",\"pan\":\"ABCPE1234F\"}"));
        assertThrows(SerializationException.class,
                () -> serializer.serialize(TOPIC, "{\"customerId\":\"9876543210\"}"));
    }

    @Test
    void failsForAnErasedSubject() {
        keyStore.forget("C-1001");

        SerializationException e = assertThrows(SerializationException.class,
                () -> serializer.serialize(TOPIC, MESSAGE));
        assertInstanceOf(SubjectErasedException.class, e.getCause());
    }

    // ---- input kinds ----

    @Test
    void nullStaysNull() {
        assertNull(serializer.serialize(TOPIC, null));
    }

    @Test
    void acceptsAMap() throws Exception {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("customerId", "C-1001");
        message.put("kyc", Map.of("pan", "ABCPE1234F"));

        JsonNode out = json(serializer.serialize(TOPIC, message));

        assertEquals("ABCPE1234F", decrypt(out.at("/kyc/pan")));
    }

    @Test
    void acceptsAJavaObject() throws Exception {
        record Customer(String customerId, String aadhaar) { }

        JsonNode out = json(serializer.serialize(TOPIC, new Customer("C-1001", "234567890124")));

        assertEquals("234567890124", decrypt(out.get("aadhaar")));
    }

    @Test
    void doesNotChangeTheCallersJsonNode() throws Exception {
        JsonNode original = MAPPER.readTree(MESSAGE);
        JsonNode before = original.deepCopy();

        serializer.serialize(TOPIC, original);

        assertEquals(before, original);
    }

    @Test
    void invalidJsonFails() {
        assertThrows(SerializationException.class, () -> serializer.serialize(TOPIC, "{not json"));
    }

    // ---- set up through Kafka properties ----

    @Test
    void canBeConfiguredFromKafkaProperties() throws Exception {
        DpdpSerializer fromProps = new DpdpSerializer();
        fromProps.configure(Map.of(
                DpdpConfig.SUBJECT_FIELD, "customerId",
                DpdpConfig.DETECT, "PAN"), false);

        JsonNode out = json(fromProps.serialize(TOPIC, MESSAGE));

        assertTrue(FieldEncryptor.isEncrypted(out.at("/kyc/pan").asText()));
        assertEquals("2345 6789 0124", out.get("aadhaar").asText(), "AADHAAR not enabled");
    }

    @Test
    void failsIfUsedBeforeConfigure() {
        assertThrows(IllegalStateException.class, () -> new DpdpSerializer().serialize(TOPIC, MESSAGE));
    }
}
