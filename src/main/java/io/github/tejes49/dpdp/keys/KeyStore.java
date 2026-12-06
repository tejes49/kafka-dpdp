package io.github.tejes49.dpdp.keys;

import java.util.Optional;

import javax.crypto.SecretKey;

/**
 * Holds one AES-256 key per data subject (person).
 *
 * <p>Deleting a subject's key with {@link #forget} is <em>crypto-shredding</em>: every value
 * that was encrypted with that key can never be decrypted again, wherever it is stored.
 * After {@code forget}, the subject is blocked: {@link #getOrCreate} will not make a new key,
 * so no new data can be written for them by mistake.
 *
 * <p>Implementations must be thread-safe.
 */
public interface KeyStore {

    /**
     * Returns the subject's key, creating a new random one the first time.
     * Use this when <em>encrypting</em>.
     *
     * @param subjectId the person's ID; must not be null or empty
     * @return the subject's AES-256 key; always the same key for the same subject
     * @throws SubjectErasedException if the subject was forgotten
     */
    SecretKey getOrCreate(String subjectId);

    /**
     * Returns the subject's key if it exists. Never creates one.
     * Use this when <em>decrypting</em>.
     *
     * @param subjectId the person's ID; must not be null or empty
     * @return the key, or empty if the subject never had one or was forgotten
     */
    Optional<SecretKey> find(String subjectId);

    /**
     * Deletes the subject's key forever and blocks new keys for them.
     * Calling it again, or for a subject that never had a key, is safe.
     * Registered {@link ErasureListener}s are told only the first time.
     *
     * @param subjectId the person's ID; must not be null or empty
     * @return {@code true} if this call erased the subject, {@code false} if already erased
     */
    boolean forget(String subjectId);

    /**
     * Tells whether the subject was erased. Use it to tell "erased" apart from "key missing"
     * when {@link #find} returns empty.
     *
     * @param subjectId the person's ID; must not be null or empty
     * @return {@code true} if {@link #forget} was called for this subject
     */
    boolean isForgotten(String subjectId);

    /**
     * Registers a listener that is told every time a subject is erased, for example to
     * write an audit log.
     *
     * @param listener the listener; must not be null
     */
    void addErasureListener(ErasureListener listener);
}
