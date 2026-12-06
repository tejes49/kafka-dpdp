package io.github.tejes49.dpdp.kafka;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.tejes49.dpdp.keys.KafkaKeyStore;
import io.github.tejes49.dpdp.keys.MasterKey;

/**
 * The whole library, set up only through properties, the way a real app would:
 * producer with DpdpSerializer, consumer with DpdpDeserializer, both using
 * dpdp.keystore.class=KafkaKeyStore. The producer, the consumer and the "erasure service"
 * each have their own KafkaKeyStore, as if they were separate applications.
 */
@Testcontainers
@Timeout(120)
class DpdpEndToEndIT {

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    // SAMPLE values only, never real people's data.
    private static final String MESSAGE =
            "{\"customerId\":\"C-1001\",\"name\":\"Ravi\",\"aadhaar\":\"234567890124\","
            + "\"kyc\":{\"pan\":\"ABCPE1234F\"}}";

    private final String dataTopic = "customers-" + UUID.randomUUID();
    private final String keyTopic = "dpdp-keys-" + UUID.randomUUID();

    @BeforeAll
    static void needsMasterKey() {
        // Set by the failsafe plugin in pom.xml (test-only key).
        assumeTrue(System.getenv(MasterKey.ENV_VAR) != null, "DPDP_MASTER_KEY not set; run with mvn verify");
    }

    private Map<String, Object> common() {
        Map<String, Object> props = new HashMap<>();
        props.put(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(DpdpConfig.KEYSTORE_CLASS, KafkaKeyStore.class.getName());
        props.put(KafkaKeyStore.TOPIC_CONFIG, keyTopic);
        return props;
    }

    private List<JsonNode> readAll() {
        Map<String, Object> props = common();
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "reader-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, DpdpDeserializer.class.getName());
        List<JsonNode> values = new ArrayList<>();
        try (KafkaConsumer<String, JsonNode> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(dataTopic));
            long deadline = System.currentTimeMillis() + 30_000;
            while (values.isEmpty() && System.currentTimeMillis() < deadline) {
                for (ConsumerRecord<String, JsonNode> r : consumer.poll(Duration.ofMillis(500))) {
                    values.add(r.value());
                }
            }
        } // closing the consumer closes its deserializer, which closes its KafkaKeyStore
        return values;
    }

    private String readRawValue() {
        Map<String, Object> props = new HashMap<>();
        props.put(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "raw-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (KafkaConsumer<String, byte[]> consumer =
                     new KafkaConsumer<>(props, new StringDeserializer(), new ByteArrayDeserializer())) {
            consumer.subscribe(List.of(dataTopic));
            long deadline = System.currentTimeMillis() + 30_000;
            while (System.currentTimeMillis() < deadline) {
                for (ConsumerRecord<String, byte[]> r : consumer.poll(Duration.ofMillis(500))) {
                    return new String(r.value(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("no record in " + dataTopic);
    }

    @Test
    void encryptInProducerDecryptInConsumerThenEraseEverywhere() throws Exception {
        // 1. Producer app: plain JSON in, encrypted JSON into Kafka.
        Map<String, Object> producerProps = common();
        producerProps.put(DpdpConfig.SUBJECT_FIELD, "customerId");
        producerProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        producerProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, DpdpSerializer.class.getName());
        try (KafkaProducer<String, Object> producer = new KafkaProducer<>(producerProps)) {
            producer.send(new ProducerRecord<>(dataTopic, "C-1001", MESSAGE)).get();
        }

        // 2. What is stored in Kafka: no plain Aadhaar or PAN.
        String raw = readRawValue();
        assertFalse(raw.contains("234567890124"), raw);
        assertFalse(raw.contains("ABCPE1234F"), raw);
        assertTrue(raw.contains("enc:v1:C-1001:"), raw);

        // 3. Consumer app (its own KafkaKeyStore) reads the original values.
        JsonNode decrypted = readAll().get(0);
        assertEquals("234567890124", decrypted.get("aadhaar").asText());
        assertEquals("ABCPE1234F", decrypted.at("/kyc/pan").asText());

        // 4. Erasure service (another KafkaKeyStore, master key from DPDP_MASTER_KEY).
        try (KafkaKeyStore eraser = new KafkaKeyStore()) {
            eraser.configure(common());
            assertTrue(eraser.forget("C-1001"));
        }

        // 5. A new consumer re-reads the same old message: the personal data is gone.
        JsonNode afterErasure = readAll().get(0);
        assertEquals(DpdpDeserializer.ERASED, afterErasure.get("aadhaar").asText());
        assertEquals(DpdpDeserializer.ERASED, afterErasure.at("/kyc/pan").asText());
        assertEquals("Ravi", afterErasure.get("name").asText());
        assertEquals("C-1001", afterErasure.get("customerId").asText());
    }
}
