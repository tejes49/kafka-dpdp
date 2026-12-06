package io.github.tejes49.dpdp.keys;

import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/** The registered {@link ErasureListener}s of one key store. Thread-safe. */
final class ErasureListeners {

    private final CopyOnWriteArrayList<ErasureListener> listeners = new CopyOnWriteArrayList<>();

    void add(ErasureListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Tells every listener, even if an earlier one fails. The key is already deleted at this
     * point; if any listener failed, the first error is re-thrown afterwards so the caller
     * knows the audit record may be missing.
     */
    void notifyErased(String subjectId, Instant erasedAt) {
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
}
