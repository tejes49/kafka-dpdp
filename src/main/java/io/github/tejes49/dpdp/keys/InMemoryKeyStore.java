package io.github.tejes49.dpdp.keys;

import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/**
 * A {@link KeyStore} that keeps keys in memory.
 *
 * <p>Good for tests, demos and single-process apps. All keys, and the record of who was
 * forgotten, are lost when the process stops: data encrypted before a restart can then no
 * longer be decrypted. Use a persistent store (such as the planned {@code KafkaKeyStore})
 * in production.
 *
 * <p>Thread-safe: every change to one subject is a single atomic step on a
 * {@link ConcurrentHashMap}, so two threads can never create two different keys for the
 * same subject, and a key can never be created after {@code forget} has run.
 */
public final class InMemoryKeyStore implements KeyStore {

    /**
     * What we hold for one subject: either their key, or the ERASED marker.
     * Keeping the marker (instead of just removing the entry) is what blocks
     * {@code getOrCreate} after {@code forget}.
     */
    private record Slot(SecretKey key) {
        boolean isErased() {
            return key == null;
        }
    }

    private static final Slot ERASED = new Slot(null);

    private final ConcurrentMap<String, Slot> slots = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<ErasureListener> listeners = new CopyOnWriteArrayList<>();
    private final Clock clock;

    /** Creates an empty key store. */
    public InMemoryKeyStore() {
        this(Clock.systemUTC());
    }

    /** For tests: lets them fix the time passed to listeners. */
    InMemoryKeyStore(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public SecretKey getOrCreate(String subjectId) {
        checkSubjectId(subjectId);
        // computeIfAbsent runs atomically for this subject: only one thread can create the key.
        Slot slot = slots.computeIfAbsent(subjectId, id -> new Slot(newAes256Key()));
        if (slot.isErased()) {
            throw new SubjectErasedException(subjectId);
        }
        return slot.key();
    }

    @Override
    public Optional<SecretKey> find(String subjectId) {
        checkSubjectId(subjectId);
        Slot slot = slots.get(subjectId);
        return slot == null || slot.isErased() ? Optional.empty() : Optional.of(slot.key());
    }

    @Override
    public boolean forget(String subjectId) {
        checkSubjectId(subjectId);
        // put is atomic: it swaps in the ERASED marker and hands back what was there before.
        Slot previous = slots.put(subjectId, ERASED);
        boolean newlyErased = previous == null || !previous.isErased();
        if (newlyErased) {
            notifyListeners(subjectId, clock.instant());
        }
        return newlyErased;
    }

    @Override
    public boolean isForgotten(String subjectId) {
        checkSubjectId(subjectId);
        Slot slot = slots.get(subjectId);
        return slot != null && slot.isErased();
    }

    @Override
    public void addErasureListener(ErasureListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Tells every listener, even if an earlier one fails. The key is already deleted at this
     * point; if any listener failed, the first error is re-thrown afterwards so the caller
     * knows the audit record may be missing.
     */
    private void notifyListeners(String subjectId, Instant erasedAt) {
        RuntimeException failure = null;
        for (ErasureListener listener : listeners) {
            try {
                listener.onErased(subjectId, erasedAt);
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private static SecretKey newAes256Key() {
        try {
            // A new KeyGenerator per call, because KeyGenerator is not thread-safe.
            KeyGenerator generator = KeyGenerator.getInstance("AES");
            generator.init(256);
            return generator.generateKey();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("AES is not available in this JVM", e);
        }
    }

    private static void checkSubjectId(String subjectId) {
        if (subjectId == null || subjectId.isEmpty()) {
            throw new IllegalArgumentException("subjectId must not be null or empty");
        }
    }
}
