package io.github.tejes49.dpdp.kafka;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import org.apache.kafka.common.config.ConfigException;
import org.apache.kafka.common.errors.SerializationException;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.tejes49.dpdp.crypto.FieldEncryptionException;
import io.github.tejes49.dpdp.crypto.FieldEncryptor;
import io.github.tejes49.dpdp.detect.PiiScanner;
import io.github.tejes49.dpdp.keys.InMemoryKeyStore;

@SuppressWarnings("resource") // close() does nothing for these classes
class DpdpDeserializerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TOPIC = "customers";

    // SAMPLE values only, never real people's data.
    private static final String MESSAGE = """
            {
              "customerId": "C-1001",
              "name": "Ravi",
              "aadhaar": "2345 6789 0124",
              "amount": 1500,
              "kyc": { "pan": "ABCPE1234F", "verified": true },
              "contacts": [
                { "type": "mobile", "value": "+91 98765 43210" },
                { "type": "upi", "value": "ravi.kumar@okaxis" }
              ],
              "phones": ["9876543210", "not a phone"]
            }
            """;

    // Producer and consumer share one key store, as they would with a real shared store.
    private final InMemoryKeyStore keyStore = new InMemoryKeyStore();
    private final DpdpSerializer serializer =
            new DpdpSerializer(keyStore, PiiScanner.allTypes(), "customerId");
    private final DpdpDeserializer deserializer = new DpdpDeserializer(keyStore);

    private static JsonNode json(String text) throws Exception {
        return MAPPER.readTree(text);
    }

    // ---- 4.5 roundtrip ----

    @Test
    void roundtripGivesBackTheOriginalMessage() throws Exception {
        byte[] inKafka = serializer.serialize(TOPIC, MESSAGE);

        assertEquals(json(MESSAGE), deserializer.deserialize(TOPIC, inKafka));
    }

    @Test
    void roundtripWithTwoSubjectsInOneTopic() throws Exception {
        String ravi = "{\"customerId\":\"C-1\",\"pan\":\"ABCPE1234F\"}";
        String sita = "{\"customerId\":\"C-2\",\"pan\":\"XYZPA9876K\"}";

        assertEquals(json(ravi), deserializer.deserialize(TOPIC, serializer.serialize(TOPIC, ravi)));
        assertEquals(json(sita), deserializer.deserialize(TOPIC, serializer.serialize(TOPIC, sita)));
    }

    @Test
    void numbersComeBackAsStrings() {
        byte[] inKafka = serializer.serialize(TOPIC, "{\"customerId\":\"C-1001\",\"aadhaar\":234567890124}");

        JsonNode out = deserializer.deserialize(TOPIC, inKafka);

        assertTrue(out.get("aadhaar").isTextual());
        assertEquals("234567890124", out.get("aadhaar").asText());
    }

    @Test
    void plainJsonWithoutEncryptedValuesPassesThrough() throws Exception {
        String plain = "{\"event\":\"login\",\"tags\":[\"a\",\"b\"],\"n\":3}";

        assertEquals(json(plain), deserializer.deserialize(TOPIC, plain.getBytes(StandardCharsets.UTF_8)));
    }

    // ---- 4.5 forget, then deserialize ----

    @Test
    void forgottenSubjectShowsErasedEverywhere() throws Exception {
        byte[] inKafka = serializer.serialize(TOPIC, MESSAGE);

        keyStore.forget("C-1001");
        JsonNode out = deserializer.deserialize(TOPIC, inKafka);

        assertEquals(DpdpDeserializer.ERASED, out.get("aadhaar").asText());
        assertEquals(DpdpDeserializer.ERASED, out.at("/kyc/pan").asText());
        assertEquals(DpdpDeserializer.ERASED, out.at("/contacts/0/value").asText());
        assertEquals(DpdpDeserializer.ERASED, out.at("/contacts/1/value").asText());
        assertEquals(DpdpDeserializer.ERASED, out.at("/phones/0").asText());
        // Fields that were never personal data are still there.
        assertEquals("C-1001", out.get("customerId").asText());
        assertEquals("Ravi", out.get("name").asText());
        assertEquals(1500, out.get("amount").asInt());
        assertEquals("not a phone", out.at("/phones/1").asText());
    }

    @Test
    void forgettingOneSubjectDoesNotAffectAnother() throws Exception {
        byte[] ravi = serializer.serialize(TOPIC, "{\"customerId\":\"C-1\",\"pan\":\"ABCPE1234F\"}");
        byte[] sita = serializer.serialize(TOPIC, "{\"customerId\":\"C-2\",\"pan\":\"XYZPA9876K\"}");

        keyStore.forget("C-1");

        assertEquals(DpdpDeserializer.ERASED, deserializer.deserialize(TOPIC, ravi).get("pan").asText());
        assertEquals("XYZPA9876K", deserializer.deserialize(TOPIC, sita).get("pan").asText());
    }

    // ---- 4.5 nested JSON ----

    @Test
    void decryptsDeeplyNestedValues() throws Exception {
        String deep = """
                {
                  "customerId": "C-1001",
                  "a": { "b": { "c": [ [ { "d": "ABCPE1234F" } ], "x" ] } },
                  "list": [ [ "9876543210" ], { "upi": [ "ravi@ybl" ] } ]
                }
                """;
        byte[] inKafka = serializer.serialize(TOPIC, deep);
        assertTrue(FieldEncryptor.isEncrypted(MAPPER.readTree(inKafka).at("/a/b/c/0/0/d").asText()),
                "precondition: the deep value really was encrypted");

        JsonNode out = deserializer.deserialize(TOPIC, inKafka);

        assertEquals(json(deep), out);
        assertEquals("ABCPE1234F", out.at("/a/b/c/0/0/d").asText());
        assertEquals("9876543210", out.at("/list/0/0").asText());
        assertEquals("ravi@ybl", out.at("/list/1/upi/0").asText());
    }

    // ---- 4.6 key missing but NOT forgotten ----

    @Test
    void missingKeyThatWasNotForgottenFails() {
        byte[] inKafka = serializer.serialize(TOPIC, MESSAGE);
        // A different, empty key store: like a restarted InMemoryKeyStore.
        DpdpDeserializer wrongStore = new DpdpDeserializer(new InMemoryKeyStore());

        SerializationException e = assertThrows(SerializationException.class,
                () -> wrongStore.deserialize(TOPIC, inKafka));
        assertTrue(e.getMessage().contains("C-1001"), e.getMessage());
        assertTrue(e.getMessage().contains("not forgotten"), e.getMessage());
    }

    // ---- bad input ----

    @Test
    void tamperedValueFails() throws Exception {
        JsonNode stored = MAPPER.readTree(serializer.serialize(TOPIC, MESSAGE));
        String enc = stored.get("aadhaar").asText();
        int lastColon = enc.lastIndexOf(':');
        byte[] bytes = Base64.getDecoder().decode(enc.substring(lastColon + 1));
        bytes[bytes.length - 1] ^= 1;
        ((com.fasterxml.jackson.databind.node.ObjectNode) stored).put("aadhaar",
                enc.substring(0, lastColon + 1) + Base64.getEncoder().encodeToString(bytes));

        SerializationException e = assertThrows(SerializationException.class,
                () -> deserializer.deserialize(TOPIC, MAPPER.writeValueAsBytes(stored)));
        assertInstanceOf(FieldEncryptionException.class, e.getCause());
    }

    @Test
    void malformedEncryptedValueFails() {
        byte[] bad = "{\"x\":\"enc:v1:\"}".getBytes(StandardCharsets.UTF_8);

        assertThrows(SerializationException.class, () -> deserializer.deserialize(TOPIC, bad));
    }

    @Test
    void invalidJsonFails() {
        byte[] bad = "{not json".getBytes(StandardCharsets.UTF_8);

        assertThrows(SerializationException.class, () -> deserializer.deserialize(TOPIC, bad));
    }

    @Test
    void nullAndEmptyBecomeNull() {
        assertNull(deserializer.deserialize(TOPIC, null));
        assertNull(deserializer.deserialize(TOPIC, new byte[0]));
    }

    // ---- setup through Kafka properties ----

    @Test
    void canBeConfiguredWithoutASubjectField() {
        DpdpDeserializer fromProps = new DpdpDeserializer();
        fromProps.configure(Map.of("bootstrap.servers", "localhost:9092"), false);

        assertEquals("login", fromProps.deserialize(TOPIC,
                "{\"event\":\"login\"}".getBytes(StandardCharsets.UTF_8)).get("event").asText());
    }

    @Test
    void serializerStillNeedsASubjectField() {
        assertThrows(ConfigException.class, () -> new DpdpSerializer().configure(Map.of(), false));
    }

    @Test
    void failsIfUsedBeforeConfigure() {
        assertThrows(IllegalStateException.class,
                () -> new DpdpDeserializer().deserialize(TOPIC, new byte[] {'{', '}'}));
    }
}
