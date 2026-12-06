package io.github.tejes49.dpdp.keys;

/**
 * Thrown by {@link KeyStore#getOrCreate} when the subject was forgotten, so no new data
 * can be encrypted (and stored) for a person who asked to be erased.
 */
public class SubjectErasedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String subjectId;

    /**
     * @param subjectId the erased person's ID
     */
    public SubjectErasedException(String subjectId) {
        super("Subject was erased and cannot get a new key: " + subjectId);
        this.subjectId = subjectId;
    }

    /**
     * @return the erased person's ID
     */
    public String getSubjectId() {
        return subjectId;
    }
}
