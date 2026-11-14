package io.hyperraft.server;

import io.hyperraft.transport.peer.PeerTransport;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns one transport release attempt after the execution owner establishes exit.
 *
 * <p>Concurrent callers await the same outcome without a monitor. Reentrant
 * provider callbacks never join their own close; a failed close is not proof
 * that native handles have been released.
 */
final class PeerTransportRelease {
    private final PeerTransport transport;
    private final AtomicBoolean claimed = new AtomicBoolean();
    private final CompletableFuture<Void> completion = new CompletableFuture<>();
    private volatile Thread caller;

    PeerTransportRelease(PeerTransport transport) {
        this.transport = Objects.requireNonNull(transport, "transport");
    }

    void close() {
        if (onCallerThread()) {
            return;
        }
        if (claimed.compareAndSet(false, true)) {
            caller = Thread.currentThread();
            try {
                transport.close();
                completion.complete(null);
            } catch (RuntimeException | Error failure) {
                completion.completeExceptionally(failure);
            } finally {
                caller = null;
            }
        }
        completion.join();
    }

    boolean onCallerThread() {
        return caller == Thread.currentThread();
    }

    boolean complete() {
        return completion.isDone() && !completion.isCompletedExceptionally();
    }
}
