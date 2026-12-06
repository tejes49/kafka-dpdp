package io.github.tejes49.dpdp.keys;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Instant;

/**
 * Is told when a subject's key is deleted, so the erasure can be recorded, for example
 * in an audit log that proves a DPDP erasure request was carried out.
 *
 * <p>It is called once per subject, right after the key is deleted, on the thread that
 * called {@link KeyStore#forget}. It is never given the key itself.
 */
@FunctionalInterface
public interface ErasureListener {

    /**
     * Called once, right after the subject's key was deleted.
     *
     * @param subjectId the person whose key was deleted
     * @param erasedAt  when it was deleted
     */
    void onErased(String subjectId, Instant erasedAt);

    /**
     * A ready-made listener that writes one INFO line per erasure to the
     * {@code io.github.tejes49.dpdp.audit} logger (Java's built-in {@link System.Logger},
     * which goes to SLF4J/Log4j/JUL if your application has one of them set up).
     *
     * @return a logging listener
     */
    static ErasureListener logging() {
        Logger log = System.getLogger("io.github.tejes49.dpdp.audit");
        return (subjectId, erasedAt) ->
                log.log(Level.INFO, "DPDP erasure: key deleted for subject={0} at={1}", subjectId, erasedAt);
    }
}
