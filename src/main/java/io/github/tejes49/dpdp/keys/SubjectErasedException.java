package io.github.tejes49.dpdp.keys;

/**
 * Thrown by {@link KeyStore#getOrCreate} when the subject was forgotten, so no new data
 * can be encrypted (and stored) for a person who asked to be erased.
 */
public class SubjectErasedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The ID of the erased person. */
    private final String subjectId;

    /**
     * Creates the exception for an erased subject.
     *
     * @param subjectId the erased person's ID
     */
    public SubjectErasedException(String subjectId) {
        super("Subject was erased and cannot get a new key: " + subjectId);
        this.subjectId = subjectId;
    }

    /**
     * Returns which subject was erased.
     *
     * @return the erased person's ID
     */
    public String getSubjectId() {
        return subjectId;
    }
}
