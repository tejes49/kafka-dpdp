package io.github.tejes49.dpdp.keys;

import java.io.Closeable;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import javax.crypto.SecretKey;

import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.Configurable;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.AbstractConfig;
import org.apache.kafka.common.config.ConfigDef;
import org.apache.kafka.common.config.ConfigDef.Importance;
import org.apache.kafka.common.config.ConfigDef.Type;
import org.apache.kafka.common.config.ConfigException;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.errors.InterruptException;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

/**
 * A {@link KeyStore} that keeps subject keys in a compacted Kafka topic (default
 * {@value #DEFAULT_TOPIC}), so they survive restarts and are shared by every instance of
 * every application that uses the same topic.
 *
 * <p><b>Records</b> (record key = subject ID):
 * <ul>
 *   <li>a key: the subject's AES-256 key wrapped with the {@link MasterKey} (61 bytes);</li>
 *   <li>an erasure: the ERASED marker. A marker, not a null tombstone, so that "this person
 *       was erased" is remembered for ever, even after restarts and compaction.</li>
 * </ul>
 *
 * <p><b>How it works.</b> At start it creates the topic if needed (compacted), reads it from
 * the beginning to rebuild its cache, and then keeps reading in a background thread to see
 * changes made by other instances. {@code getOrCreate} for a new subject writes a key record,
 * waits until it has read the topic up to that record, and returns whichever key was
 * written <em>first</em> for that subject; so all instances agree on one key. If two instances
 * raced, the loser's record is overwritten again with the winner (self-healing), because
 * compaction keeps the last record.
 *
 * <p><b>Setup.</b> With {@code dpdp.keystore.class=io.github.tejes49.dpdp.keys.KafkaKeyStore}
 * it is created by the serializer/deserializer, reads {@code bootstrap.servers} (and the
 * security settings) from the same properties, and loads the master key from the
 * {@value MasterKey#ENV_VAR} environment variable. Or create it yourself with
 * {@link #KafkaKeyStore(Map, MasterKey)}.
 *
 * <p><b>Rules.</b> Never change the topic's partition count, never write to it yourself,
 * and restrict write access to it with Kafka ACLs. Call {@link #close()} when done.
 * Thread-safe.
 */
public final class KafkaKeyStore implements KeyStore, Configurable, Closeable {

    /** Topic name. Default {@value #DEFAULT_TOPIC}. */
    public static final String TOPIC_CONFIG = "dpdp.keystore.topic";
    /** Partitions when the topic is created. Default 1. Never change it afterwards. */
    public static final String PARTITIONS_CONFIG = "dpdp.keystore.topic.partitions";
    /** Replication factor when the topic is created. Default -1: the broker's default. */
    public static final String REPLICATION_FACTOR_CONFIG = "dpdp.keystore.topic.replication.factor";
    /** How long to wait for Kafka at start and per operation. Default 30000 ms. */
    public static final String TIMEOUT_MS_CONFIG = "dpdp.keystore.timeout.ms";
    /**
     * The topic's {@code min.compaction.lag.ms} when it is created: how long every record is
     * kept before compaction may remove it. This is the time window in which a lost race
     * between instances can still be healed (even if all instances were down for a while).
     * Default {@value #DEFAULT_MIN_COMPACTION_LAG_MS} ms (7 days). The price: an erased
     * subject's old wrapped key can stay on disk for up to this long (see the README).
     */
    public static final String MIN_COMPACTION_LAG_MS_CONFIG = "dpdp.keystore.topic.min.compaction.lag.ms";

    /** The default topic name. */
    public static final String DEFAULT_TOPIC = "dpdp-keys";
    /** Default for {@link #MIN_COMPACTION_LAG_MS_CONFIG}: 7 days. */
    public static final long DEFAULT_MIN_COMPACTION_LAG_MS = 7L * 24 * 60 * 60 * 1000;

    private static final long ONE_HOUR_MS = 60L * 60 * 1000;
    private static final long ONE_DAY_MS = 24 * ONE_HOUR_MS;

    /**
     * Settings for a newly created topic. Compaction keeps only the last record per subject,
     * so an erased subject's old wrapped key is physically removed:
     * <ul>
     *   <li>min.compaction.lag.ms: every record is kept at least this long (healing window);</li>
     *   <li>max.compaction.lag.ms: compaction must happen within this time. Kafka requires
     *       it to be at least the min, so it is {@code max(min, 24 hours)};</li>
     *   <li>segments roll every hour, so records become eligible for compaction.</li>
     * </ul>
     */
    static Map<String, String> topicSettings(long minCompactionLagMs) {
        return Map.of(
                TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT,
                TopicConfig.SEGMENT_MS_CONFIG, String.valueOf(ONE_HOUR_MS),
                TopicConfig.MIN_COMPACTION_LAG_MS_CONFIG, String.valueOf(minCompactionLagMs),
                TopicConfig.MAX_COMPACTION_LAG_MS_CONFIG, String.valueOf(Math.max(minCompactionLagMs, ONE_DAY_MS)),
                TopicConfig.MIN_CLEANABLE_DIRTY_RATIO_CONFIG, "0.01");
    }

    private static final ConfigDef CONFIG_DEF = new ConfigDef()
            .define(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, Type.LIST, ConfigDef.NO_DEFAULT_VALUE,
                    Importance.HIGH, CommonClientConfigs.BOOTSTRAP_SERVERS_DOC)
            .define(TOPIC_CONFIG, Type.STRING, DEFAULT_TOPIC, new ConfigDef.NonEmptyString(),
                    Importance.MEDIUM, "Compacted topic that stores the wrapped subject keys")
            .define(PARTITIONS_CONFIG, Type.INT, 1, ConfigDef.Range.atLeast(1),
                    Importance.LOW, "Partitions when the key topic is created; never change it later")
            .define(REPLICATION_FACTOR_CONFIG, Type.SHORT, (short) -1, KafkaKeyStore::validateReplication,
                    Importance.MEDIUM, "Replication factor when the key topic is created; -1 = broker default")
            .define(TIMEOUT_MS_CONFIG, Type.LONG, 30_000L, ConfigDef.Range.atLeast(1),
                    Importance.LOW, "Max wait for Kafka at start and per operation")
            .define(MIN_COMPACTION_LAG_MS_CONFIG, Type.LONG, DEFAULT_MIN_COMPACTION_LAG_MS,
                    ConfigDef.Range.atLeast(0), Importance.MEDIUM,
                    "min.compaction.lag.ms of a newly created key topic: the window for healing a race "
                    + "between instances, and how long an erased subject's old wrapped key may stay on disk");

    private static final Logger LOG = System.getLogger(KafkaKeyStore.class.getName());
    private static final int LOCK_STRIPES = 64;

    private final ErasureListeners listeners = new ErasureListeners();
    private final Object[] createLocks = new Object[LOCK_STRIPES];
    private final Map<Integer, Long> consumedUpTo = new ConcurrentHashMap<>();
    private final Object progress = new Object();
    private final CountDownLatch caughtUp = new CountDownLatch(1);
    private final Clock clock = Clock.systemUTC();

    private String topic;
    private Duration timeout;
    private KeyLogState state;
    private Admin admin;
    private Producer<String, byte[]> producer;
    private Consumer<String, byte[]> consumer;
    private List<TopicPartition> partitions;
    private Thread poller;

    private volatile boolean started;
    private volatile boolean closed;
    private volatile RuntimeException pollerFailure;

    /** For {@code dpdp.keystore.class}: creates an empty store that is started by {@link #configure}. */
    public KafkaKeyStore() {
        for (int i = 0; i < LOCK_STRIPES; i++) {
            createLocks[i] = new Object();
        }
    }

    /**
     * Creates and starts a key store: connects, creates the topic if needed and reads it.
     *
     * @param configs   Kafka connection settings ({@code bootstrap.servers}, security) and the
     *                  {@code dpdp.keystore.*} settings
     * @param masterKey the key that wraps every subject key
     * @throws ConfigException  if a setting is missing or invalid
     * @throws KafkaException   if Kafka cannot be reached or the topic is not compacted
     */
    public KafkaKeyStore(Map<String, ?> configs, MasterKey masterKey) {
        this();
        start(configs, masterKey);
    }

    /**
     * Starts the store, with the master key from the {@value MasterKey#ENV_VAR} environment
     * variable. Called by Kafka/{@code DpdpConfig} when used through {@code dpdp.keystore.class}.
     */
    @Override
    public void configure(Map<String, ?> configs) {
        start(configs, MasterKey.fromEnvironment());
    }

    // ------------------------------------------------------------------ KeyStore

    @Override
    public SecretKey getOrCreate(String subjectId) {
        SubjectKeys.checkSubjectId(subjectId);
        checkRunning();
        SecretKey key = keyFromState(subjectId);
        if (key != null) {
            return key;
        }
        // One creator per subject inside this instance; other instances are handled by "first wins".
        synchronized (createLocks[Math.floorMod(subjectId.hashCode(), LOCK_STRIPES)]) {
            key = keyFromState(subjectId);
            if (key != null) {
                return key;
            }
            catchUpWithTopic(); // maybe another instance already made one
            key = keyFromState(subjectId);
            if (key != null) {
                return key;
            }
            SecretKey candidate = SubjectKeys.newAes256Key();
            writeAndWait(subjectId, state.wrapper().wrap(candidate, subjectId));
            key = keyFromState(subjectId); // our candidate, or the key another instance wrote first
            if (key == null) {
                throw new KafkaException("Key record for subject " + subjectId + " was written but not read back");
            }
            return key;
        }
    }

    @Override
    public Optional<SecretKey> find(String subjectId) {
        SubjectKeys.checkSubjectId(subjectId);
        checkRunning();
        KeyLogState.Entry entry = state.get(subjectId);
        if (entry == null) {
            catchUpWithTopic(); // another instance may have just created it
            entry = state.get(subjectId);
        }
        if (entry == null || entry.isErased()) {
            return Optional.empty();
        }
        return Optional.of(usableKey(subjectId, entry));
    }

    @Override
    public boolean forget(String subjectId) {
        SubjectKeys.checkSubjectId(subjectId);
        checkRunning();
        KeyLogState.Entry entry = state.get(subjectId);
        if (entry != null && entry.isErased()) {
            return false;
        }
        RecordMetadata written = writeAndWait(subjectId, KeyLogState.ERASED_MARKER.clone());
        KeyLogState.Entry after = state.get(subjectId);
        // We erased the subject only if OUR marker is the record that moved them to "erased".
        boolean erasedByUs = after != null && after.isErased()
                && after.partition == written.partition() && after.offset == written.offset();
        if (erasedByUs) {
            listeners.notifyErased(subjectId, clock.instant());
        }
        return erasedByUs;
    }

    @Override
    public boolean isForgotten(String subjectId) {
        SubjectKeys.checkSubjectId(subjectId);
        checkRunning();
        KeyLogState.Entry entry = state.get(subjectId);
        if (entry == null || !entry.isErased()) {
            catchUpWithTopic(); // another instance may have just erased them
            entry = state.get(subjectId);
        }
        return entry != null && entry.isErased();
    }

    /** Listeners run only on the instance whose {@code forget} call erased the subject. */
    @Override
    public void addErasureListener(ErasureListener listener) {
        listeners.add(listener);
    }

    /** Stops the background reader and closes the Kafka clients. Safe to call twice. */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        Thread thread = poller;
        if (thread != null) {
            consumer.wakeup();
            try {
                thread.join(timeout.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } else if (consumer != null) {
            consumer.close(); // the poller never started, so this thread owns the consumer
        }
        if (producer != null) {
            producer.close(timeout);
        }
        if (admin != null) {
            admin.close(timeout);
        }
    }

    // ------------------------------------------------------------------ start-up

    private synchronized void start(Map<String, ?> configs, MasterKey masterKey) {
        if (started || closed) {
            throw new IllegalStateException("KafkaKeyStore can only be started once");
        }
        AbstractConfig config = new AbstractConfig(CONFIG_DEF, configs, false);
        this.topic = config.getString(TOPIC_CONFIG);
        this.timeout = Duration.ofMillis(config.getLong(TIMEOUT_MS_CONFIG));
        this.state = new KeyLogState(new KeyWrapper(masterKey));
        Map<String, Object> connection = connectionSettings(configs);
        try {
            admin = Admin.create(connection);
            partitions = ensureCompactedTopic(config.getInt(PARTITIONS_CONFIG),
                    config.getShort(REPLICATION_FACTOR_CONFIG), config.getLong(MIN_COMPACTION_LAG_MS_CONFIG));
            producer = new KafkaProducer<>(producerSettings(connection), new StringSerializer(),
                    new ByteArraySerializer());
            consumer = new KafkaConsumer<>(consumerSettings(connection), new StringDeserializer(),
                    new ByteArrayDeserializer());
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> endAtStart = consumer.endOffsets(partitions, timeout);

            poller = new Thread(() -> pollLoop(endAtStart), "dpdp-keystore-" + topic);
            poller.setDaemon(true);
            poller.start();

            if (!caughtUp.await(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new TimeoutException("Timed out reading key topic " + topic + " at start");
            }
            checkPollerHealthy();
            started = true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            close();
            throw new InterruptException(e);
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    /** Creates the topic if missing, then checks it is compacted. Returns its partitions. */
    private List<TopicPartition> ensureCompactedTopic(int partitionCount, short replication, long minCompactionLagMs) {
        NewTopic newTopic = new NewTopic(topic, Optional.of(partitionCount),
                replication == -1 ? Optional.empty() : Optional.of(replication))
                .configs(topicSettings(minCompactionLagMs));
        try {
            admin.createTopics(List.of(newTopic)).all().get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            LOG.log(Level.INFO, "Created compacted key topic {0}", topic);
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof TopicExistsException)) {
                throw new KafkaException("Could not create key topic " + topic, e.getCause());
            }
        } catch (java.util.concurrent.TimeoutException e) {
            throw new TimeoutException("Timed out creating key topic " + topic, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptException(e);
        }

        ConfigResource resource = new ConfigResource(ConfigResource.Type.TOPIC, topic);
        Config topicConfig = adminGet(admin.describeConfigs(List.of(resource)).all()).get(resource);
        String policy = topicConfig.get(TopicConfig.CLEANUP_POLICY_CONFIG).value();
        if (!TopicConfig.CLEANUP_POLICY_COMPACT.equals(policy.strip())) {
            throw new KafkaException("Key topic " + topic + " must have cleanup.policy=compact but has '"
                    + policy + "': with 'delete', keys would expire and all data would become unreadable");
        }
        // Settings only apply when the topic is created; tell the operator if an existing one differs.
        String actualLag = topicConfig.get(TopicConfig.MIN_COMPACTION_LAG_MS_CONFIG).value();
        if (!String.valueOf(minCompactionLagMs).equals(actualLag)) {
            LOG.log(Level.WARNING, "Key topic {0} already exists with min.compaction.lag.ms={1}, not the configured {2}; "
                    + "change it with kafka-configs.sh --alter if needed", topic, actualLag, minCompactionLagMs);
        }
        TopicDescription description = adminGet(admin.describeTopics(List.of(topic)).allTopicNames()).get(topic);
        return description.partitions().stream()
                .map(p -> new TopicPartition(topic, p.partition()))
                .collect(Collectors.toUnmodifiableList());
    }

    /** Only connection and security settings are passed on to our own clients. */
    private static Map<String, Object> connectionSettings(Map<String, ?> configs) {
        Map<String, Object> result = new HashMap<>();
        for (Map.Entry<String, ?> e : configs.entrySet()) {
            if (AdminClientConfig.configNames().contains(e.getKey())
                    && !CommonClientConfigs.CLIENT_ID_CONFIG.equals(e.getKey())) {
                result.put(e.getKey(), e.getValue());
            }
        }
        return result;
    }

    private static Map<String, Object> producerSettings(Map<String, Object> connection) {
        Map<String, Object> props = new HashMap<>(connection);
        props.put(ProducerConfig.ACKS_CONFIG, "all");               // a key must never be lost
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);  // no duplicates on retry
        return props;
    }

    private static Map<String, Object> consumerSettings(Map<String, Object> connection) {
        Map<String, Object> props = new HashMap<>(connection);
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false); // no group: every instance reads everything
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        return props;
    }

    // ------------------------------------------------------------------ background reader

    private void pollLoop(Map<TopicPartition, Long> endAtStart) {
        try {
            while (!closed) {
                for (ConsumerRecord<String, byte[]> r : consumer.poll(Duration.ofMillis(200))) {
                    state.apply(r.key(), r.value(), r.partition(), r.offset());
                }
                for (TopicPartition tp : partitions) {
                    consumedUpTo.put(tp.partition(), consumer.position(tp));
                }
                if (caughtUp.getCount() > 0 && reached(endAtStart)) {
                    caughtUp.countDown();
                }
                if (caughtUp.getCount() == 0) {
                    heal();
                }
                synchronized (progress) {
                    progress.notifyAll();
                }
            }
        } catch (WakeupException e) {
            if (!closed) {
                pollerFailure = e;
            }
        } catch (RuntimeException e) {
            LOG.log(Level.ERROR, "Key topic reader for " + topic + " stopped", e);
            pollerFailure = e;
        } finally {
            caughtUp.countDown();
            synchronized (progress) {
                progress.notifyAll();
            }
            consumer.close(); // the poller owns the consumer, so it closes it
        }
    }

    /** Writes the winning value again for subjects whose last record lost a race. */
    private void heal() {
        for (Map.Entry<String, byte[]> h : state.drainHeals().entrySet()) {
            LOG.log(Level.INFO, "Key topic {0}: re-writing the winning record for subject {1}", topic, h.getKey());
            producer.send(new ProducerRecord<>(topic, h.getKey(), h.getValue()), (md, error) -> {
                if (error != null) {
                    LOG.log(Level.WARNING, "Could not heal subject " + h.getKey() + "; will retry at next start", error);
                }
            });
        }
    }

    private boolean reached(Map<TopicPartition, Long> targets) {
        for (Map.Entry<TopicPartition, Long> t : targets.entrySet()) {
            if (consumedUpTo.getOrDefault(t.getKey().partition(), 0L) < t.getValue()) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ helpers

    /** Writes one record, then waits until the background reader has applied it. */
    private RecordMetadata writeAndWait(String subjectId, byte[] value) {
        Future<RecordMetadata> sent = producer.send(new ProducerRecord<>(topic, subjectId, value));
        RecordMetadata md;
        try {
            md = sent.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new KafkaException("Could not write to key topic " + topic, e.getCause());
        } catch (java.util.concurrent.TimeoutException e) {
            throw new TimeoutException("Timed out writing to key topic " + topic, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptException(e);
        }
        waitUntilRead(Map.of(new TopicPartition(topic, md.partition()), md.offset() + 1));
        return md;
    }

    /** Waits until every record that is in the topic right now has been read. */
    private void catchUpWithTopic() {
        Map<TopicPartition, OffsetSpec> latest = partitions.stream()
                .collect(Collectors.toMap(Function.identity(), tp -> OffsetSpec.latest()));
        Map<TopicPartition, Long> ends = adminGet(admin.listOffsets(latest).all()).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().offset()));
        waitUntilRead(ends);
    }

    private void waitUntilRead(Map<TopicPartition, Long> targets) {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (progress) {
            while (!reached(targets)) {
                checkPollerHealthy();
                if (closed) {
                    throw new IllegalStateException("KafkaKeyStore is closed");
                }
                long leftMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (leftMs <= 0) {
                    throw new TimeoutException("Timed out reading key topic " + topic);
                }
                try {
                    progress.wait(leftMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptException(e);
                }
            }
        }
    }

    /** @return the key, or null if the subject has none; throws if erased or unreadable */
    private SecretKey keyFromState(String subjectId) {
        KeyLogState.Entry entry = state.get(subjectId);
        if (entry == null) {
            return null;
        }
        if (entry.isErased()) {
            throw new SubjectErasedException(subjectId);
        }
        return usableKey(subjectId, entry);
    }

    private static SecretKey usableKey(String subjectId, KeyLogState.Entry entry) {
        if (entry.error != null) {
            throw new KeyWrappingException("Stored key for subject " + subjectId
                    + " cannot be unwrapped (wrong master key?)", entry.error);
        }
        return entry.key;
    }

    private <T> T adminGet(org.apache.kafka.common.KafkaFuture<T> future) {
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new KafkaException("Kafka admin request for key topic " + topic + " failed", e.getCause());
        } catch (java.util.concurrent.TimeoutException e) {
            throw new TimeoutException("Timed out talking to Kafka about key topic " + topic, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptException(e);
        }
    }

    private void checkRunning() {
        if (closed) {
            throw new IllegalStateException("KafkaKeyStore is closed");
        }
        if (!started) {
            throw new IllegalStateException("KafkaKeyStore is not started: call configure() or use the "
                    + "constructor with settings");
        }
        checkPollerHealthy();
    }

    private void checkPollerHealthy() {
        RuntimeException failure = pollerFailure;
        if (failure != null) {
            throw new KafkaException("Key topic reader for " + topic + " has stopped", failure);
        }
    }

    private static void validateReplication(String name, Object value) {
        short rf = (Short) value;
        if (rf != -1 && rf < 1) {
            throw new ConfigException(name, value, "must be -1 (broker default) or at least 1");
        }
    }
}
