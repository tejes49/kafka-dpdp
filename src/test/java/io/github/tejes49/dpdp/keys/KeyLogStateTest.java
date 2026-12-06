package io.github.tejes49.dpdp.keys;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The rules for reading the key topic, tested without Kafka: each test feeds records
 * in the order Kafka would deliver them.
 */
class KeyLogStateTest {

    private static final byte[] MARKER = KeyLogState.ERASED_MARKER;

    private final KeyWrapper wrapper = new KeyWrapper(newMasterKey());
    private final KeyLogState state = new KeyLogState(wrapper);
    private long nextOffset = 0;

    private static MasterKey newMasterKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return MasterKey.fromBase64(Base64.getEncoder().encodeToString(bytes));
    }

    private byte[] newWrappedKey(String subjectId) {
        return wrapper.wrap(SubjectKeys.newAes256Key(), subjectId);
    }

    /** Feeds one record at the next offset of partition 0. */
    private long feed(String subjectId, byte[] value) {
        long offset = nextOffset++;
        state.apply(subjectId, value, 0, offset);
        return offset;
    }

    // ---- basics ----

    @Test
    void unknownSubjectHasNoEntry() {
        assertNull(state.get("alice"));
    }

    @Test
    void keyRecordGivesTheUnwrappedKey() {
        byte[] wrapped = newWrappedKey("alice");
        long offset = feed("alice", wrapped);

        KeyLogState.Entry entry = state.get("alice");
        assertFalse(entry.isErased());
        assertArrayEquals(wrapper.unwrap(wrapped, "alice").getEncoded(), entry.key.getEncoded());
        assertEquals(offset, entry.offset);
        assertTrue(state.drainHeals().isEmpty());
    }

    @Test
    void markerErasesAndRemembersWhichRecordDidIt() {
        feed("alice", newWrappedKey("alice"));
        long markerOffset = feed("alice", MARKER);

        KeyLogState.Entry entry = state.get("alice");
        assertTrue(entry.isErased());
        assertNull(entry.key, "the key is dropped from memory");
        assertEquals(markerOffset, entry.offset);
    }

    @Test
    void markerForASubjectThatNeverHadAKeyStillErases() {
        feed("carol", MARKER);

        assertTrue(state.get("carol").isErased());
    }

    // ---- first key wins ----

    @Test
    void firstKeyWinsAndTheLoserMustBeOverwritten() {
        byte[] first = newWrappedKey("alice");
        byte[] second = newWrappedKey("alice"); // another instance, same moment
        feed("alice", first);
        feed("alice", second);

        assertArrayEquals(first, state.get("alice").wrapped, "first record wins");
        Map<String, byte[]> heals = state.drainHeals();
        assertArrayEquals(first, heals.get("alice"), "winner must be written again");
        assertTrue(state.drainHeals().isEmpty(), "drain clears the list");
    }

    @Test
    void healIsCancelledWhenTheWinnerIsWrittenAgain() {
        byte[] first = newWrappedKey("alice");
        feed("alice", first);
        feed("alice", newWrappedKey("alice")); // loser
        feed("alice", first);                  // healed by another instance

        assertTrue(state.drainHeals().isEmpty());
    }

    @Test
    void replayingAHealedLogAfterRestartGivesTheSameWinner() {
        byte[] first = newWrappedKey("alice");
        byte[] loser = newWrappedKey("alice");
        for (byte[] value : new byte[][] {first, loser, first}) {
            feed("alice", value);
        }

        assertArrayEquals(first, state.get("alice").wrapped);
        assertTrue(state.drainHeals().isEmpty());
    }

    // ---- erased is final ----

    @Test
    void keyAfterMarkerIsIgnoredAndTheMarkerMustBeWrittenAgain() {
        byte[] oldKey = newWrappedKey("alice");
        feed("alice", oldKey);
        feed("alice", MARKER);
        feed("alice", oldKey); // an old record written again, by mistake or by an attacker

        assertTrue(state.get("alice").isErased(), "erased stays erased");
        assertArrayEquals(MARKER, state.drainHeals().get("alice"));
    }

    @Test
    void secondMarkerDoesNotMoveTheErasureOffset() {
        feed("alice", newWrappedKey("alice"));
        long first = feed("alice", MARKER);
        feed("alice", MARKER); // another instance also called forget

        assertEquals(first, state.get("alice").offset);
        assertTrue(state.drainHeals().isEmpty());
    }

    @Test
    void afterCompactionOnlyTheMarkerIsLeftAndThatIsEnough() {
        feed("alice", MARKER); // what a restarted instance reads after compaction

        assertTrue(state.get("alice").isErased());
    }

    // ---- unusual records ----

    @Test
    void nullTombstonesAndMissingKeysAreIgnored() {
        feed("alice", null);
        feed(null, newWrappedKey("alice"));
        feed("", MARKER);

        assertNull(state.get("alice"));
        assertNull(state.get(""));
    }

    @Test
    void keyWrappedWithAnotherMasterKeyIsKeptButUnreadable() {
        byte[] foreign = new KeyWrapper(newMasterKey()).wrap(SubjectKeys.newAes256Key(), "alice");
        feed("alice", foreign);

        KeyLogState.Entry entry = state.get("alice");
        assertNotNull(entry, "still counts as alice's key, so no second key is made");
        assertNull(entry.key);
        assertNotNull(entry.error);
    }

    @Test
    void keyOfAnotherSubjectCannotBeUsed() {
        feed("bob", newWrappedKey("alice")); // alice's key copied into bob's record

        assertNotNull(state.get("bob").error);
    }

    @Test
    void subjectsAreIndependent() {
        feed("alice", newWrappedKey("alice"));
        feed("bob", newWrappedKey("bob"));
        feed("alice", MARKER);

        assertTrue(state.get("alice").isErased());
        assertFalse(state.get("bob").isErased());
    }

    @Test
    void markerCannotBeMistakenForAWrappedKey() {
        assertTrue(MARKER.length != KeyWrapper.WRAPPED_LENGTH);
        assertTrue(KeyLogState.isErasedMarker(MARKER.clone()));
        assertFalse(KeyLogState.isErasedMarker(newWrappedKey("alice")));
    }
}
