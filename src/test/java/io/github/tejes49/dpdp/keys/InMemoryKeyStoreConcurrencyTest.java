package io.github.tejes49.dpdp.keys;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Starts 100 threads at exactly the same moment to try to break InMemoryKeyStore.
 */
@Timeout(30)
class InMemoryKeyStoreConcurrencyTest {

    private static final int THREADS = 100;

    /**
     * Runs {@code task(i)} for i = 0..99 on 100 threads. A latch holds every thread at the
     * start line until all are ready, so they really run at the same time.
     */
    private static <T> List<Future<T>> runAtOnce(IntFunction<Callable<T>> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            CountDownLatch ready = new CountDownLatch(THREADS);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                Callable<T> work = task.apply(i);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return work.call();
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "threads did not start");
            go.countDown();
            for (Future<T> f : futures) {
                try {
                    f.get(10, TimeUnit.SECONDS); // wait; errors are checked by the caller
                } catch (java.util.concurrent.ExecutionException ignored) {
                    // the caller decides whether an exception was expected
                }
            }
            return futures;
        } finally {
            pool.shutdownNow();
        }
    }

    @RepeatedTest(5)
    void hundredThreadsAskingForTheSameSubjectGetTheSameKey() throws Exception {
        InMemoryKeyStore store = new InMemoryKeyStore();

        List<Future<SecretKey>> results = runAtOnce(i -> () -> store.getOrCreate("alice"));

        SecretKey expected = store.find("alice").orElseThrow();
        for (Future<SecretKey> f : results) {
            assertSame(expected, f.get(), "every thread must see one single key");
        }
    }

    @Test
    void hundredThreadsWithDifferentSubjectsGetDifferentKeys() throws Exception {
        InMemoryKeyStore store = new InMemoryKeyStore();

        List<Future<SecretKey>> results = runAtOnce(i -> () -> store.getOrCreate("user-" + i));

        Set<SecretKey> distinct = new HashSet<>();
        for (int i = 0; i < THREADS; i++) {
            SecretKey key = results.get(i).get();
            distinct.add(key);
            assertEquals(Optional.of(key), store.find("user-" + i));
        }
        assertEquals(THREADS, distinct.size());
    }

    @RepeatedTest(5)
    void forgetRacingWithGetOrCreateNeverLeavesAKeyBehind() throws Exception {
        InMemoryKeyStore store = new InMemoryKeyStore();
        AtomicInteger auditCalls = new AtomicInteger();
        store.addErasureListener((subject, at) -> auditCalls.incrementAndGet());

        // Even threads call getOrCreate, odd threads call forget, all at once.
        List<Future<Object>> results = InMemoryKeyStoreConcurrencyTest.<Object>runAtOnce(i -> i % 2 == 0
                ? () -> store.getOrCreate("alice")
                : () -> store.forget("alice"));

        // Afterwards the subject must be erased, with no key, and stay blocked.
        assertTrue(store.isForgotten("alice"));
        assertEquals(Optional.empty(), store.find("alice"));
        assertThrows(SubjectErasedException.class, () -> store.getOrCreate("alice"));

        // Exactly one forget call "won" and the audit listener ran exactly once.
        int winners = 0;
        for (int i = 1; i < THREADS; i += 2) {
            if ((Boolean) results.get(i).get()) {
                winners++;
            }
        }
        assertEquals(1, winners);
        assertEquals(1, auditCalls.get());

        // Every getOrCreate either got a key (before forget) or was blocked (after) - nothing else.
        Set<Object> keysHandedOut = new HashSet<>();
        for (int i = 0; i < THREADS; i += 2) {
            try {
                keysHandedOut.add(results.get(i).get());
            } catch (java.util.concurrent.ExecutionException e) {
                assertTrue(e.getCause() instanceof SubjectErasedException, e.getCause().toString());
            }
        }
        assertTrue(keysHandedOut.size() <= 1, "at most one key was ever created");
    }
}
