package io.github.tejes49.dpdp.keys;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import javax.crypto.SecretKey;

/**
 * What the {@code dpdp-keys} topic says about each subject, built by reading its records
 * in order. No Kafka code here, so the rules can be tested on their own.
 *
 * <p>A subject only ever moves forward: <b>no key &rarr; key &rarr; erased</b>.
 * <ul>
 *   <li>The <em>first</em> key record for a subject wins. A later, different key record
 *       (two instances created a key at the same time) is ignored.</li>
 *   <li>An ERASED marker always wins and is final. A key record that comes after it
 *       (for example an old record written again) is ignored.</li>
 *   <li>Ignored records are remembered in "needs heal": the winner's value must be written
 *       again, because compaction keeps only the <em>last</em> record per subject.</li>
 * </ul>
 *
 * <p>{@link #apply} and {@link #drainHeals} are called by one thread only (the poller).
 * {@link #get} may be called by any thread.
 */
final class KeyLogState {

    /** The value of an ERASED marker record. Can never be confused with a 61-byte wrapped key. */
    static final byte[] ERASED_MARKER = "dpdp-erased:v1".getBytes(StandardCharsets.US_ASCII);

    /** One subject's state. */
    static final class Entry {
        final byte[] wrapped;              // null when erased
        final SecretKey key;               // null when erased or unreadable
        final KeyWrappingException error;  // set when the wrapped key could not be unwrapped
        final int partition;
        final long offset;                 // offset of the record that set this state

        private Entry(byte[] wrapped, SecretKey key, KeyWrappingException error, int partition, long offset) {
            this.wrapped = wrapped;
            this.key = key;
            this.error = error;
            this.partition = partition;
            this.offset = offset;
        }

        boolean isErased() {
            return wrapped == null;
        }
    }

    private final KeyWrapper wrapper;
    private final ConcurrentMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final Set<String> needsHeal = new HashSet<>();

    KeyLogState(KeyWrapper wrapper) {
        this.wrapper = wrapper;
    }

    KeyWrapper wrapper() {
        return wrapper;
    }

    static boolean isErasedMarker(byte[] value) {
        return Arrays.equals(value, ERASED_MARKER);
    }

    /** @return the subject's state, or {@code null} if the topic has no record for them */
    Entry get(String subjectId) {
        return entries.get(subjectId);
    }

    /** Applies one record from the topic. Records must be given in offset order per partition. */
    void apply(String subjectId, byte[] value, int partition, long offset) {
        if (subjectId == null || subjectId.isEmpty() || value == null) {
            return; // not written by us (we never write null tombstones); ignore
        }
        Entry current = entries.get(subjectId);
        boolean marker = isErasedMarker(value);

        if (current == null) {
            entries.put(subjectId, marker ? erased(partition, offset) : key(subjectId, value, partition, offset));
            needsHeal.remove(subjectId);
        } else if (current.isErased()) {
            // Final state. Another marker is fine; a key after the marker must be overwritten.
            markHeal(subjectId, !marker);
        } else if (marker) {
            entries.put(subjectId, erased(partition, offset));
            needsHeal.remove(subjectId);
        } else {
            // A key record after a key: fine if it is the winner written again, otherwise a loser.
            markHeal(subjectId, !Arrays.equals(current.wrapped, value));
        }
    }

    /**
     * @return for every subject whose last record is not its real state: the value to write
     *         again (the winning wrapped key or the ERASED marker). Clears the list.
     */
    Map<String, byte[]> drainHeals() {
        Map<String, byte[]> heals = new LinkedHashMap<>();
        for (String subjectId : needsHeal) {
            Entry entry = entries.get(subjectId);
            heals.put(subjectId, entry.isErased() ? ERASED_MARKER.clone() : entry.wrapped.clone());
        }
        needsHeal.clear();
        return heals;
    }

    private void markHeal(String subjectId, boolean heal) {
        if (heal) {
            needsHeal.add(subjectId);
        } else {
            needsHeal.remove(subjectId);
        }
    }

    private Entry key(String subjectId, byte[] wrapped, int partition, long offset) {
        try {
            return new Entry(wrapped.clone(), wrapper.unwrap(wrapped, subjectId), null, partition, offset);
        } catch (KeyWrappingException e) {
            // Keep it as the subject's key (so no second key is ever made), but unreadable.
            return new Entry(wrapped.clone(), null, e, partition, offset);
        }
    }

    private static Entry erased(int partition, long offset) {
        return new Entry(null, null, null, partition, offset);
    }
}
