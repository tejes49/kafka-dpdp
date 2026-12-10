package io.github.tejes49.dpdp.kafka;

import java.io.Closeable;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

import javax.crypto.SecretKey;

import org.apache.kafka.common.Configurable;

import io.github.tejes49.dpdp.keys.ErasureListener;
import io.github.tejes49.dpdp.keys.KafkaKeyStore;
import io.github.tejes49.dpdp.keys.KeyStore;
import io.github.tejes49.dpdp.keys.MasterKey;

/**
 * TEST ONLY. A {@link KafkaKeyStore} for {@code dpdp.keystore.class} that uses a master key
 * made fresh for each test run, instead of reading {@code DPDP_MASTER_KEY}. So no master key
 * is ever stored in the project. Every instance in the same JVM shares the same key, just like
 * apps that all read the same environment variable.
 */
public final class TestKafkaKeyStore implements KeyStore, Configurable, Closeable {

    /** Random for each test run; lives only in memory. */
    static final MasterKey MASTER_KEY = randomMasterKey();

    private KafkaKeyStore delegate;

    private static MasterKey randomMasterKey() {
        byte[] bytes = new byte[32]; // 256 bits
        new SecureRandom().nextBytes(bytes);
        return MasterKey.fromBase64(Base64.getEncoder().encodeToString(bytes));
    }

    /** Needed by {@code dpdp.keystore.class}; the store starts in {@link #configure}. */
    public TestKafkaKeyStore() {
    }

    @Override
    public void configure(Map<String, ?> configs) {
        delegate = new KafkaKeyStore(configs, MASTER_KEY);
    }

    @Override
    public SecretKey getOrCreate(String subjectId) {
        return delegate.getOrCreate(subjectId);
    }

    @Override
    public Optional<SecretKey> find(String subjectId) {
        return delegate.find(subjectId);
    }

    @Override
    public boolean forget(String subjectId) {
        return delegate.forget(subjectId);
    }

    @Override
    public boolean isForgotten(String subjectId) {
        return delegate.isForgotten(subjectId);
    }

    @Override
    public void addErasureListener(ErasureListener listener) {
        delegate.addErasureListener(listener);
    }

    @Override
    public void close() {
        if (delegate != null) {
            delegate.close();
        }
    }
}
