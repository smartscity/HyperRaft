package io.hyperraft.runtime.state;

import java.util.concurrent.CompletableFuture;

/**
 * Marks that earlier State work has left the stripe before its log is closed.
 *
 * <p>The Group stops admission before this FIFO barrier is published. A discard
 * is also terminal because only the retiring stripe drains accepted commands
 * after its current callback has returned. No business callback is executed.
 */
final class StateRetirement implements StateWork {
    private final CompletableFuture<Void> completion = new CompletableFuture<>();

    CompletableFuture<Void> completion() {
        return completion;
    }

    @Override
    public void execute() {
        completion.complete(null);
    }

    @Override
    public void discard() {
        completion.complete(null);
    }
}
