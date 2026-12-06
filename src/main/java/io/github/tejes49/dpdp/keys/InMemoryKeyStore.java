package io.github.tejes49.dpdp.keys;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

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
    private final ErasureListeners listeners = new ErasureListeners();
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
        SubjectKeys.checkSubjectId(subjectId);
        // computeIfAbsent runs atomically for this subject: only one thread can create the key.
        Slot slot = slots.computeIfAbsent(subjectId, id -> new Slot(SubjectKeys.newAes256Key()));
        if (slot.isErased()) {
            throw new SubjectErasedException(subjectId);
        }
        return slot.key();
    }

    @Override
    public Optional<SecretKey> find(String subjectId) {
        SubjectKeys.checkSubjectId(subjectId);
        Slot slot = slots.get(subjectId);
        return slot == null || slot.isErased() ? Optional.empty() : Optional.of(slot.key());
    }

    @Override
    public boolean forget(String subjectId) {
        SubjectKeys.checkSubjectId(subjectId);
        // put is atomic: it swaps in the ERASED marker and hands back what was there before.
        Slot previous = slots.put(subjectId, ERASED);
        boolean newlyErased = previous == null || !previous.isErased();
        if (newlyErased) {
            listeners.notifyErased(subjectId, clock.instant());
        }
        return newlyErased;
    }

    @Override
    public boolean isForgotten(String subjectId) {
        SubjectKeys.checkSubjectId(subjectId);
        Slot slot = slots.get(subjectId);
        return slot != null && slot.isErased();
    }

    @Override
    public void addErasureListener(ErasureListener listener) {
        listeners.add(listener);
    }
}
