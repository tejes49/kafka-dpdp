package io.github.tejes49.dpdp.keys;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.SecretKey;

import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/**
 * KafkaKeyStore against a real Kafka broker in Docker. Each test uses its own key topic.
 * Several KafkaKeyStore objects on the same topic play the part of several app instances.
 */
@Testcontainers
@Timeout(120)
class KafkaKeyStoreIT {

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    private final String topic = "dpdp-keys-" + UUID.randomUUID();
    private final MasterKey masterKey = newMasterKey();
    private final List<AutoCloseable> toClose = new ArrayList<>();

    private static MasterKey newMasterKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return MasterKey.fromBase64(Base64.getEncoder().encodeToString(bytes));
    }

    private static Map<String, Object> connection() {
        return Map.of(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
    }

    /** Starts one "app instance". */
    private KafkaKeyStore open(MasterKey key) {
        Map<String, Object> config = new HashMap<>(connection());
        config.put(KafkaKeyStore.TOPIC_CONFIG, topic);
        KafkaKeyStore store = new KafkaKeyStore(config, key);
        toClose.add(store);
        return store;
    }

    private KafkaKeyStore open() {
        return open(masterKey);
    }

    @AfterEach
    void closeAll() throws Exception {
        for (AutoCloseable c : toClose) {
            c.close();
        }
    }

    /** Reads every record currently in the key topic, without KafkaKeyStore. */
    private List<ConsumerRecord<String, byte[]>> rawRecords() {
        Map<String, Object> props = new HashMap<>(connection());
        try (KafkaConsumer<String, byte[]> consumer =
                     new KafkaConsumer<>(props, new StringDeserializer(), new ByteArrayDeserializer())) {
            List<TopicPartition> parts = consumer.partitionsFor(topic).stream()
                    .map(p -> new TopicPartition(topic, p.partition())).toList();
            consumer.assign(parts);
            consumer.seekToBeginning(parts);
            Map<TopicPartition, Long> end = consumer.endOffsets(parts);
            List<ConsumerRecord<String, byte[]>> records = new ArrayList<>();
            while (parts.stream().anyMatch(tp -> consumer.position(tp) < end.get(tp))) {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
            }
            return records;
        }
    }

    private void writeRaw(String subjectId, byte[] value) throws Exception {
        try (KafkaProducer<String, byte[]> producer =
                     new KafkaProducer<>(connection(), new StringSerializer(), new ByteArraySerializer())) {
            producer.send(new ProducerRecord<>(topic, subjectId, value)).get();
        }
    }

    /** Waits (max 20 s) until the LAST record for the subject has exactly this value. */
    private void awaitLastRecord(String subjectId, byte[] expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 20_000;
        while (true) {
            byte[] last = null;
            for (ConsumerRecord<String, byte[]> r : rawRecords()) {
                if (subjectId.equals(r.key())) {
                    last = r.value();
                }
            }
            if (java.util.Arrays.equals(expected, last)) {
                return;
            }
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("last record for " + subjectId + " was never healed");
            }
            Thread.sleep(200);
        }
    }

    // ---------------------------------------------------------------- topic

    @Test
    void createsACompactedTopicWithErasureFriendlySettings() throws Exception {
        open();

        try (Admin admin = Admin.create(connection())) {
            ConfigResource resource = new ConfigResource(ConfigResource.Type.TOPIC, topic);
            Config config = admin.describeConfigs(List.of(resource)).all().get().get(resource);
            Map<String, String> settings = KafkaKeyStore.topicSettings(KafkaKeyStore.DEFAULT_MIN_COMPACTION_LAG_MS);
            for (Map.Entry<String, String> expected : settings.entrySet()) {
                assertEquals(expected.getValue(), config.get(expected.getKey()).value(), expected.getKey());
            }
            assertEquals("604800000", config.get(TopicConfig.MIN_COMPACTION_LAG_MS_CONFIG).value(), "7 days");
        }
    }

    @Test
    void minCompactionLagCanBeConfigured() throws Exception {
        Map<String, Object> config = new HashMap<>(connection());
        config.put(KafkaKeyStore.TOPIC_CONFIG, topic);
        config.put(KafkaKeyStore.MIN_COMPACTION_LAG_MS_CONFIG, "172800000"); // 2 days, as a properties-file string
        toClose.add(new KafkaKeyStore(config, masterKey));

        try (Admin admin = Admin.create(connection())) {
            ConfigResource resource = new ConfigResource(ConfigResource.Type.TOPIC, topic);
            Config topicConfig = admin.describeConfigs(List.of(resource)).all().get().get(resource);
            assertEquals("172800000", topicConfig.get(TopicConfig.MIN_COMPACTION_LAG_MS_CONFIG).value());
            assertEquals("172800000", topicConfig.get(TopicConfig.MAX_COMPACTION_LAG_MS_CONFIG).value());
        }
    }

    @Test
    void refusesATopicThatIsNotCompacted() throws Exception {
        try (Admin admin = Admin.create(connection())) {
            admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1)
                    .configs(Map.of(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE))))
                    .all().get();
        }

        KafkaException e = assertThrows(KafkaException.class, this::open);
        assertTrue(e.getMessage().contains("cleanup.policy=compact"), e.getMessage());
    }

    // ---------------------------------------------------------------- 5.2 keys

    @Test
    void getOrCreateReturnsTheSameKeyEveryTime() {
        KafkaKeyStore store = open();

        SecretKey key = store.getOrCreate("alice");

        assertArrayEquals(key.getEncoded(), store.getOrCreate("alice").getEncoded());
        assertEquals(32, key.getEncoded().length);
    }

    @Test
    void keysSurviveARestart() {
        KafkaKeyStore first = open();
        byte[] key = first.getOrCreate("alice").getEncoded();
        first.close();

        KafkaKeyStore afterRestart = open(); // rebuilds its cache by reading the whole topic

        assertArrayEquals(key, afterRestart.find("alice").orElseThrow().getEncoded());
    }

    @Test
    void anotherRunningInstanceSeesTheNewKeyImmediately() {
        KafkaKeyStore a = open();
        KafkaKeyStore b = open(); // already running before the key exists

        byte[] key = a.getOrCreate("alice").getEncoded();

        assertArrayEquals(key, b.find("alice").orElseThrow().getEncoded());
        assertArrayEquals(key, b.getOrCreate("alice").getEncoded());
    }

    @Test
    void topicHoldsOnlyWrappedKeysAndMarkersNeverRawKeys() {
        KafkaKeyStore store = open();
        byte[] aliceKey = store.getOrCreate("alice").getEncoded();
        store.getOrCreate("bob");
        store.forget("bob");

        for (ConsumerRecord<String, byte[]> r : rawRecords()) {
            byte[] v = r.value();
            boolean wrapped = v.length == KeyWrapper.WRAPPED_LENGTH && v[0] == 1;
            assertTrue(wrapped || KeyLogState.isErasedMarker(v), "unexpected record for " + r.key());
            assertFalse(java.util.Arrays.equals(v, aliceKey));
        }
    }

    @Test
    void withTheWrongMasterKeyKeysCannotBeRead() {
        open().getOrCreate("alice");

        KafkaKeyStore wrongMaster = open(newMasterKey());

        assertThrows(KeyWrappingException.class, () -> wrongMaster.find("alice"));
        assertThrows(KeyWrappingException.class, () -> wrongMaster.getOrCreate("alice"),
                "must not quietly create a second key");
    }

    // ---------------------------------------------------------------- 5.4 forget

    @Test
    void forgetIsSeenByOtherInstances() {
        KafkaKeyStore a = open();
        KafkaKeyStore b = open();
        a.getOrCreate("alice");
        assertTrue(b.find("alice").isPresent());

        assertTrue(a.forget("alice"));

        assertTrue(b.isForgotten("alice"));
        assertTrue(b.find("alice").isEmpty());
        assertThrows(SubjectErasedException.class, () -> b.getOrCreate("alice"));
    }

    @Test
    void erasureSurvivesARestart() {
        KafkaKeyStore a = open();
        a.getOrCreate("alice");
        a.forget("alice");
        a.forget("never-had-a-key");
        a.close();

        KafkaKeyStore afterRestart = open();

        assertTrue(afterRestart.isForgotten("alice"));
        assertTrue(afterRestart.isForgotten("never-had-a-key"));
        assertThrows(SubjectErasedException.class, () -> afterRestart.getOrCreate("alice"));
    }

    @Test
    void forgetWritesAMarkerNotATombstone() {
        KafkaKeyStore store = open();
        store.getOrCreate("alice");
        store.forget("alice");

        List<ConsumerRecord<String, byte[]>> records = rawRecords();
        ConsumerRecord<String, byte[]> last = records.get(records.size() - 1);
        assertEquals("alice", last.key());
        assertTrue(KeyLogState.isErasedMarker(last.value()), "value is the ERASED marker, not null");
    }

    @Test
    void onlyOneForgetCallReportsTheErasureAcrossInstances() {
        KafkaKeyStore a = open();
        KafkaKeyStore b = open();
        AtomicInteger auditA = new AtomicInteger();
        AtomicInteger auditB = new AtomicInteger();
        a.addErasureListener((s, t) -> auditA.incrementAndGet());
        b.addErasureListener((s, t) -> auditB.incrementAndGet());
        a.getOrCreate("alice");

        assertTrue(a.forget("alice"));
        assertFalse(b.forget("alice"));

        assertEquals(1, auditA.get());
        assertEquals(0, auditB.get());
    }

    // ---------------------------------------------------------------- safe across instances

    @Test
    void instancesRacingToCreateKeysAllAgreeOnOneKeyPerSubject() throws Exception {
        List<KafkaKeyStore> instances = List.of(open(), open(), open());
        int threads = 30;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Map.Entry<String, byte[]>>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                KafkaKeyStore store = instances.get(i % instances.size());
                String subject = "subject-" + (i % 5);
                results.add(pool.submit(() -> {
                    go.await();
                    return Map.entry(subject, store.getOrCreate(subject).getEncoded());
                }));
            }
            go.countDown();

            Map<String, Set<String>> keysPerSubject = new HashMap<>();
            for (Future<Map.Entry<String, byte[]>> f : results) {
                Map.Entry<String, byte[]> r = f.get(60, TimeUnit.SECONDS);
                keysPerSubject.computeIfAbsent(r.getKey(), k -> new HashSet<>())
                        .add(Base64.getEncoder().encodeToString(r.getValue()));
            }
            assertEquals(5, keysPerSubject.size());
            keysPerSubject.forEach((subject, keys) -> assertEquals(1, keys.size(), subject + " got different keys"));

            // A fresh instance agrees too.
            KafkaKeyStore later = open();
            keysPerSubject.forEach((subject, keys) -> assertEquals(keys.iterator().next(),
                    Base64.getEncoder().encodeToString(later.find(subject).orElseThrow().getEncoded())));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aLosingKeyRecordIsHealedSoCompactionKeepsTheWinner() throws Exception {
        KafkaKeyStore store = open();
        byte[] winnerKey = store.getOrCreate("alice").getEncoded();
        byte[] winnerRecord = rawRecords().get(0).value();

        // Simulate another instance that lost the race and wrote a different key afterwards.
        writeRaw("alice", new KeyWrapper(masterKey).wrap(SubjectKeys.newAes256Key(), "alice"));

        awaitLastRecord("alice", winnerRecord);                  // re-written by the running store
        assertArrayEquals(winnerKey, store.find("alice").orElseThrow().getEncoded());
        assertArrayEquals(winnerKey, open().find("alice").orElseThrow().getEncoded());
    }

    @Test
    void anOldKeyRecordWrittenAfterErasureIsHealedBackToErased() throws Exception {
        KafkaKeyStore store = open();
        store.getOrCreate("alice");
        byte[] oldKeyRecord = rawRecords().get(0).value();
        store.forget("alice");

        writeRaw("alice", oldKeyRecord); // replay of the old key record

        awaitLastRecord("alice", KeyLogState.ERASED_MARKER);
        assertTrue(store.isForgotten("alice"));
        assertTrue(open().isForgotten("alice"), "a restarted instance is still erased");
    }
}
