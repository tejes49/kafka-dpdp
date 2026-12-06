package io.github.tejes49.dpdp.keys;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import io.github.tejes49.dpdp.crypto.FieldEncryptor;

class InMemoryKeyStoreTest {

    // SAMPLE Aadhaar number with a valid checksum, not a real person's.
    private static final String SAMPLE_AADHAAR = "234567890124";
    private static final Instant NOW = Instant.parse("2026-12-06T10:15:30Z");

    private final InMemoryKeyStore store = new InMemoryKeyStore(Clock.fixed(NOW, ZoneOffset.UTC));

    // ---- getOrCreate / find ----

    @Test
    void getOrCreateReturnsTheSameKeyEveryTime() {
        SecretKey first = store.getOrCreate("alice");

        assertSame(first, store.getOrCreate("alice"));
        assertEquals("AES", first.getAlgorithm());
        assertEquals(32, first.getEncoded().length, "AES-256 = 32 bytes");
    }

    @Test
    void eachSubjectGetsItsOwnKey() {
        assertNotEquals(store.getOrCreate("alice"), store.getOrCreate("bob"));
    }

    @Test
    void findDoesNotCreateKeys() {
        assertEquals(Optional.empty(), store.find("alice"));
        assertEquals(Optional.empty(), store.find("alice"), "still nothing after a find");

        SecretKey key = store.getOrCreate("alice");
        assertEquals(Optional.of(key), store.find("alice"));
    }

    // ---- forget ----

    @Test
    void forgetDeletesTheKey() {
        store.getOrCreate("alice");

        assertTrue(store.forget("alice"));

        assertEquals(Optional.empty(), store.find("alice"));
        assertTrue(store.isForgotten("alice"));
    }

    @Test
    void getOrCreateIsBlockedAfterForget() {
        store.getOrCreate("alice");
        store.forget("alice");

        SubjectErasedException e = assertThrows(SubjectErasedException.class,
                () -> store.getOrCreate("alice"));
        assertEquals("alice", e.getSubjectId());
    }

    @Test
    void forgettingASubjectWithNoKeyStillBlocksThem() {
        assertTrue(store.forget("carol"));

        assertTrue(store.isForgotten("carol"));
        assertThrows(SubjectErasedException.class, () -> store.getOrCreate("carol"));
    }

    @Test
    void forgetIsSafeToCallTwice() {
        store.getOrCreate("alice");

        assertTrue(store.forget("alice"));
        assertFalse(store.forget("alice"), "second call reports already erased");
        assertTrue(store.isForgotten("alice"));
    }

    @Test
    void forgettingOneSubjectDoesNotAffectOthers() {
        store.getOrCreate("alice");
        SecretKey bobKey = store.getOrCreate("bob");

        store.forget("alice");

        assertEquals(Optional.of(bobKey), store.find("bob"));
        assertFalse(store.isForgotten("bob"));
    }

    @Test
    void cryptoShreddingMakesOldDataUnreadable() {
        String stored = FieldEncryptor.encrypt("alice", store.getOrCreate("alice"), SAMPLE_AADHAAR);
        assertEquals(SAMPLE_AADHAAR, FieldEncryptor.decrypt(stored, store.find("alice").orElseThrow()));

        store.forget("alice");

        // The encrypted value still exists (as it would in Kafka), but there is no key left.
        assertTrue(FieldEncryptor.isEncrypted(stored));
        assertEquals(Optional.empty(), store.find(FieldEncryptor.subjectIdOf(stored)));
    }

    // ---- ErasureListener ----

    @Test
    void listenerIsToldWhoWasErasedAndWhen() {
        List<String> audit = new ArrayList<>();
        store.addErasureListener((subject, at) -> audit.add(subject + "@" + at));

        store.forget("alice");

        assertEquals(List.of("alice@2026-12-06T10:15:30Z"), audit);
    }

    @Test
    void listenerIsToldOnlyOncePerSubject() {
        List<String> audit = new ArrayList<>();
        store.addErasureListener((subject, at) -> audit.add(subject));

        store.forget("alice");
        store.forget("alice");
        store.forget("bob");

        assertEquals(List.of("alice", "bob"), audit);
    }

    @Test
    void allListenersRunEvenIfOneFails() {
        List<String> audit = new ArrayList<>();
        store.addErasureListener((subject, at) -> {
            throw new IllegalStateException("audit DB down");
        });
        store.addErasureListener((subject, at) -> audit.add(subject));
        store.getOrCreate("alice");

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> store.forget("alice"));

        assertEquals("audit DB down", e.getMessage());
        assertEquals(List.of("alice"), audit, "second listener still ran");
        assertTrue(store.isForgotten("alice"), "key is deleted even though a listener failed");
        assertEquals(Optional.empty(), store.find("alice"));
    }

    @Test
    void loggingListenerDoesNotThrow() {
        store.addErasureListener(ErasureListener.logging());

        assertTrue(store.forget("alice"));
    }

    // ---- input checks ----

    @ParameterizedTest
    @NullAndEmptySource
    void rejectsNullOrEmptySubjectId(String subjectId) {
        assertThrows(IllegalArgumentException.class, () -> store.getOrCreate(subjectId));
        assertThrows(IllegalArgumentException.class, () -> store.find(subjectId));
        assertThrows(IllegalArgumentException.class, () -> store.forget(subjectId));
        assertThrows(IllegalArgumentException.class, () -> store.isForgotten(subjectId));
    }

    @Test
    void rejectsNullListener() {
        assertThrows(NullPointerException.class, () -> store.addErasureListener(null));
    }
}
