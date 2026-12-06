package io.github.tejes49.dpdp.kafka;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.SecretKey;

import org.apache.kafka.common.config.ConfigException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.tejes49.dpdp.detect.PiiScanner;
import io.github.tejes49.dpdp.keys.ErasureListener;
import io.github.tejes49.dpdp.keys.InMemoryKeyStore;
import io.github.tejes49.dpdp.keys.KeyStore;

/**
 * A key store created from {@code dpdp.keystore.class} belongs to the serializer/deserializer,
 * which must close it. A key store you pass in yourself belongs to you and is left open.
 */
@SuppressWarnings("resource") // closing (or not) is exactly what these tests check
public class KeyStoreOwnershipTest {

    private static final AtomicInteger CREATED = new AtomicInteger();
    private static final AtomicInteger CLOSED = new AtomicInteger();

    /** A closeable key store that counts how often it is created and closed. */
    public static class CountingKeyStore implements KeyStore, AutoCloseable {
        private final InMemoryKeyStore delegate = new InMemoryKeyStore();

        public CountingKeyStore() {
            CREATED.incrementAndGet();
        }

        @Override public SecretKey getOrCreate(String subjectId) { return delegate.getOrCreate(subjectId); }
        @Override public Optional<SecretKey> find(String subjectId) { return delegate.find(subjectId); }
        @Override public boolean forget(String subjectId) { return delegate.forget(subjectId); }
        @Override public boolean isForgotten(String subjectId) { return delegate.isForgotten(subjectId); }
        @Override public void addErasureListener(ErasureListener listener) { delegate.addErasureListener(listener); }
        @Override public void close() { CLOSED.incrementAndGet(); }
    }

    private static final Map<String, Object> PROPS = Map.of(
            DpdpConfig.SUBJECT_FIELD, "customerId",
            DpdpConfig.KEYSTORE_CLASS, CountingKeyStore.class);

    @BeforeEach
    void reset() {
        CREATED.set(0);
        CLOSED.set(0);
    }

    @Test
    void serializerClosesTheKeyStoreItCreated() {
        DpdpSerializer serializer = new DpdpSerializer();
        serializer.configure(PROPS, false);
        assertEquals(1, CREATED.get());

        serializer.close();

        assertEquals(1, CLOSED.get());
    }

    @Test
    void deserializerClosesTheKeyStoreItCreated() {
        DpdpDeserializer deserializer = new DpdpDeserializer();
        deserializer.configure(PROPS, false);

        deserializer.close();

        assertEquals(1, CLOSED.get());
    }

    @Test
    void keyStorePassedInIsNotClosed() {
        CountingKeyStore mine = new CountingKeyStore();

        new DpdpSerializer(mine, PiiScanner.allTypes(), "customerId").close();
        new DpdpDeserializer(mine).close();

        assertEquals(0, CLOSED.get());
    }

    @Test
    void noKeyStoreIsStartedWhenTheSerializerSettingsAreInvalid() {
        DpdpSerializer serializer = new DpdpSerializer();

        assertThrows(ConfigException.class, () -> serializer.configure(
                Map.of(DpdpConfig.KEYSTORE_CLASS, CountingKeyStore.class), false)); // no subject field

        assertEquals(0, CREATED.get(), "would otherwise leak a running key store");
    }
}
