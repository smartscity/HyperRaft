package io.hyperraft.server;

import java.util.ArrayDeque;
import java.util.Objects;

/**
 * Owns reverse-order cleanup until an assembled Server or Replica is published.
 *
 * <p>Only the assembling thread uses this scope. Each accepted cleanup belongs
 * to a successfully constructed resource; transfer releases the scope's references
 * without closing the resources now owned by the normal lifecycle.
 */
final class ServerAssemblyScope implements AutoCloseable {
    private enum Ownership {
        ASSEMBLY,
        TRANSFERRED,
        CLOSED
    }

    private final ArrayDeque<Runnable> cleanup = new ArrayDeque<>();
    private Ownership ownership = Ownership.ASSEMBLY;

    void onFailure(Runnable action) {
        if (ownership != Ownership.ASSEMBLY) {
            throw new IllegalStateException("assembly resource ownership already transferred");
        }
        cleanup.addFirst(Objects.requireNonNull(action, "action"));
    }

    void transferOwnership() {
        if (ownership != Ownership.ASSEMBLY) {
            throw new IllegalStateException("assembly resource ownership already transferred");
        }
        ownership = Ownership.TRANSFERRED;
        cleanup.clear();
    }

    @Override
    public void close() {
        if (ownership != Ownership.ASSEMBLY) {
            return;
        }
        ownership = Ownership.CLOSED;
        Throwable failure = null;
        Runnable action;
        while ((action = cleanup.pollFirst()) != null) {
            try {
                action.run();
            } catch (RuntimeException | Error cause) {
                if (failure == null) {
                    failure = cause;
                } else {
                    failure.addSuppressed(cause);
                }
            }
        }
        if (failure instanceof RuntimeException cause) {
            throw cause;
        }
        if (failure instanceof Error cause) {
            throw cause;
        }
    }
}
