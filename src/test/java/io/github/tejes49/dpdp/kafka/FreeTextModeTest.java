package io.github.tejes49.dpdp.kafka;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.kafka.common.errors.SerializationException;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.github.tejes49.dpdp.crypto.FieldEncryptor;
import io.github.tejes49.dpdp.detect.PiiScanner;
import io.github.tejes49.dpdp.keys.InMemoryKeyStore;

/** Free-text mode: personal data inside longer texts. SAMPLE values only. */
@SuppressWarnings("resource") // with a key store passed in, close() does nothing
class FreeTextModeTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TOPIC = "support-tickets";

    private static final String SENTENCE =
            "Call me on +91 98765 43210 or pay ravi.kumar@okaxis. My Aadhaar is 2345 6789 0124.";

    private final InMemoryKeyStore keyStore = new InMemoryKeyStore();
    private final DpdpSerializer freeText = new DpdpSerializer(keyStore, PiiScanner.allTypes(),
            "customerId", PiiScanner.allTypes());
    private final DpdpDeserializer deserializer = new DpdpDeserializer(keyStore);

    private static String message(String field, String value) {
        ObjectNode node = MAPPER.createObjectNode().put("customerId", "C-1001").put(field, value);
        return node.toString();
    }

    private static JsonNode json(byte[] bytes) throws Exception {
        return MAPPER.readTree(bytes);
    }

    // ---- roundtrip ----

    @Test
    void mixedSentenceRoundtrip() throws Exception {
        byte[] bytes = freeText.serialize(TOPIC, message("comment", SENTENCE));
        String stored = json(bytes).get("comment").asText();

        // In Kafka: the words are readable, the personal data is not.
        assertFalse(stored.contains("98765"), stored);
        assertFalse(stored.contains("ravi.kumar"), stored);
        assertFalse(stored.contains("2345 6789"), stored);
        assertTrue(stored.startsWith("Call me on [[enc:v1:C-1001:"), stored);
        assertTrue(stored.contains("]] or pay [[enc:v1:C-1001:"), stored);
        assertTrue(stored.endsWith("]]."), stored);
        assertEquals(3, InlineTokens.find(stored).size());

        // Back in the consumer: exactly the original sentence.
        assertEquals(SENTENCE, deserializer.deserialize(TOPIC, bytes).get("comment").asText());
    }

    @Test
    void wholeFieldValuesKeepThe010Format() throws Exception {
        String in = "{\"customerId\":\"C-1001\",\"aadhaar\":\"2345 6789 0124\",\"note\":\"PAN ABCPE1234F\"}";
        JsonNode out = json(freeText.serialize(TOPIC, in));

        String aadhaar = out.get("aadhaar").asText();
        assertTrue(FieldEncryptor.isEncrypted(aadhaar), "plain enc:v1 value, no brackets: " + aadhaar);
        assertTrue(out.get("note").asText().startsWith("PAN [[enc:v1:"));
    }

    @Test
    void nestedObjectsAndArraysAreSearchedToo() throws Exception {
        String in = """
                {"customerId":"C-1001",
                 "ticket":{"notes":["no PII here","PAN is ABCPE1234F"],"subject":"refund"}}
                """;
        byte[] bytes = freeText.serialize(TOPIC, in);
        JsonNode stored = json(bytes);
        assertEquals("no PII here", stored.at("/ticket/notes/0").asText());
        assertTrue(stored.at("/ticket/notes/1").asText().startsWith("PAN is [[enc:v1:"));

        JsonNode back = deserializer.deserialize(TOPIC, bytes);
        assertEquals("PAN is ABCPE1234F", back.at("/ticket/notes/1").asText());
        assertEquals("refund", back.at("/ticket/subject").asText());
    }

    @Test
    void sendingAgainKeepsTheTokensAndAddsNoNewOnes() throws Exception {
        byte[] once = freeText.serialize(TOPIC, message("comment", SENTENCE));
        byte[] twice = freeText.serialize(TOPIC, once);

        assertEquals(json(once), json(twice));
        assertEquals(SENTENCE, deserializer.deserialize(TOPIC, twice).get("comment").asText());
    }

    @Test
    void newPiiNextToAnExistingTokenIsAlsoEncrypted() throws Exception {
        String stored = json(freeText.serialize(TOPIC, message("c", "PAN ABCPE1234F"))).get("c").asText();
        byte[] bytes = freeText.serialize(TOPIC, message("c", stored + ", phone 9876543210"));

        String again = json(bytes).get("c").asText();
        assertEquals(2, InlineTokens.find(again).size());
        assertEquals("PAN ABCPE1234F, phone 9876543210",
                deserializer.deserialize(TOPIC, bytes).get("c").asText());
    }

    // ---- forget ----

    @Test
    void afterForgetOnlyThePersonalPartsAreErased() {
        byte[] bytes = freeText.serialize(TOPIC, message("comment", SENTENCE));
        keyStore.forget("C-1001");

        assertEquals("Call me on [ERASED] or pay [ERASED]. My Aadhaar is [ERASED].",
                deserializer.deserialize(TOPIC, bytes).get("comment").asText());
    }

    @Test
    void missingKeyThatWasNotForgottenFails() {
        byte[] bytes = freeText.serialize(TOPIC, message("comment", SENTENCE));
        DpdpDeserializer wrongStore = new DpdpDeserializer(new InMemoryKeyStore());
        assertThrows(SerializationException.class, () -> wrongStore.deserialize(TOPIC, bytes));
    }

    @Test
    void tamperedTokenFails() throws Exception {
        String stored = json(freeText.serialize(TOPIC, message("c", "PAN ABCPE1234F"))).get("c").asText();
        int data = stored.lastIndexOf(':') + 5;
        char flipped = stored.charAt(data) == 'A' ? 'B' : 'A';
        String tampered = stored.substring(0, data) + flipped + stored.substring(data + 1);
        byte[] bytes = message("c", tampered).getBytes(StandardCharsets.UTF_8);

        assertThrows(SerializationException.class, () -> deserializer.deserialize(TOPIC, bytes));
    }

    // ---- dpdp.freetext.detect: leaving PHONE out ----

    @Test
    void withoutPhoneInFreeTextOrderNumbersStayReadable() throws Exception {
        DpdpSerializer noPhone = new DpdpSerializer(keyStore, PiiScanner.allTypes(), "customerId",
                PiiScanner.fromConfig("AADHAAR,PAN,UPI"));
        String in = "{\"customerId\":\"C-1001\",\"phone\":\"9876543210\","
                + "\"comment\":\"Order 9876543210 shipped; PAN ABCPE1234F\"}";
        JsonNode out = json(noPhone.serialize(TOPIC, in));

        String comment = out.get("comment").asText();
        assertTrue(comment.startsWith("Order 9876543210 shipped; PAN [[enc:v1:"), comment);
        // A phone field on its own is still found by dpdp.detect, as in 0.1.0.
        assertTrue(FieldEncryptor.isEncrypted(out.get("phone").asText()));
    }

    // ---- off by default, and from properties ----

    @Test
    void offByDefaultTextFieldsAreLeftAsIn010() throws Exception {
        DpdpSerializer configured = new DpdpSerializer();
        configured.configure(Map.of(DpdpConfig.SUBJECT_FIELD, "customerId"), false);

        JsonNode out = json(configured.serialize(TOPIC, message("comment", SENTENCE)));
        assertEquals(SENTENCE, out.get("comment").asText());
    }

    @Test
    void turnedOnWithProperties() throws Exception {
        Map<String, Object> props = new HashMap<>();
        props.put(DpdpConfig.SUBJECT_FIELD, "customerId");
        props.put(DpdpConfig.FREETEXT_ENABLED, "true");
        props.put(DpdpConfig.FREETEXT_DETECT, "PAN");
        DpdpSerializer configured = new DpdpSerializer();
        configured.configure(props, false);

        String comment = json(configured.serialize(TOPIC, message("c", "PAN ABCPE1234F, call 9876543210")))
                .get("c").asText();
        assertTrue(comment.startsWith("PAN [[enc:v1:C-1001:"), comment);
        assertTrue(comment.endsWith("]], call 9876543210"), comment);
    }

    @Test
    void consumerNeedsNoSettingToReadTokens() {
        byte[] bytes = freeText.serialize(TOPIC, message("comment", SENTENCE));
        DpdpDeserializer configured = new DpdpDeserializer();
        configured.configure(Map.of(), false); // makes its own InMemoryKeyStore, without our keys

        assertThrows(SerializationException.class, () -> configured.deserialize(TOPIC, bytes),
                "proves the tokens were looked at: the new store has no key for C-1001");
    }

    // ---- tokens that are not ours ----

    @Test
    void textThatOnlyLooksLikeATokenIsLeftAlone() throws Exception {
        String odd = "Use the syntax [[enc:v1: hello]] in your template";
        byte[] bytes = freeText.serialize(TOPIC, message("c", odd));
        assertEquals(odd, json(bytes).get("c").asText());
        assertEquals(odd, deserializer.deserialize(TOPIC, bytes).get("c").asText());
    }

    @Test
    void aFakeTokenIsRefusedAtTheProducer() {
        String fake = "Hi [[enc:v1:C-1001:QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVowMTIzNDU2Nzg5]]";
        DpdpSerializer plain = new DpdpSerializer(keyStore, PiiScanner.allTypes(), "customerId");

        for (DpdpSerializer serializer : List.of(freeText, plain)) {
            SerializationException e = assertThrows(SerializationException.class,
                    () -> serializer.serialize(TOPIC, message("c", fake)));
            assertTrue(e.getMessage().contains("cannot decrypt"), e.getMessage());
        }
    }

    @Test
    void aTokenOfAnotherSubjectIsRefused() throws Exception {
        String ravis = json(freeText.serialize(TOPIC, message("c", "PAN ABCPE1234F"))).get("c").asText();
        String other = "{\"customerId\":\"C-2002\",\"c\":" + MAPPER.writeValueAsString(ravis) + "}";

        SerializationException e = assertThrows(SerializationException.class,
                () -> freeText.serialize(TOPIC, other));
        assertTrue(e.getMessage().contains("another subject"), e.getMessage());
    }

    // ---- subject ID rules ----

    @Test
    void subjectIdWithBracketsCannotBeUsedInTokens() {
        String in = "{\"customerId\":\"C[1]\",\"c\":\"PAN ABCPE1234F\"}";
        SerializationException e = assertThrows(SerializationException.class,
                () -> freeText.serialize(TOPIC, in));
        assertTrue(e.getMessage().contains("[ or ]"), e.getMessage());
    }

    @Test
    void subjectIdWithPersonalDataInsideIsRefused() {
        String in = "{\"customerId\":\"cust 9876543210\",\"c\":\"PAN ABCPE1234F\"}";
        SerializationException e = assertThrows(SerializationException.class,
                () -> freeText.serialize(TOPIC, in));
        assertTrue(e.getMessage().contains("looks like personal data"), e.getMessage());
    }

    @Test
    void erasedSubjectCannotGetNewTokens() {
        keyStore.getOrCreate("C-1001");
        keyStore.forget("C-1001");
        assertThrows(SerializationException.class,
                () -> freeText.serialize(TOPIC, message("c", "PAN ABCPE1234F")));
    }

    @Test
    void textWithoutPiiNeedsNoSubject() throws Exception {
        String in = "{\"comment\":\"Order 1234 shipped\"}";
        assertEquals(MAPPER.readTree(in), json(freeText.serialize(TOPIC, in)));
    }
}
