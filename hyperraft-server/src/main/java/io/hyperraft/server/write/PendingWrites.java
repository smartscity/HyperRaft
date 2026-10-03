package io.hyperraft.server.write;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.transport.rpc.WriteResponse;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Owns bounded write admission and exactly-once credit release across poll and
 * shutdown.
 */
final class PendingWrites {
    private final Semaphore credits;
    private final ConcurrentLinkedQueue<WriteReceipt> pending = new ConcurrentLinkedQueue<>();

    PendingWrites(int capacity) {
        credits = new Semaphore(capacity);
    }

    boolean admit(Supplier<WriteReceipt> factory) {
        if (!credits.tryAcquire()) {
            return false;
        }
        try {
            pending.add(factory.get());
            return true;
        } catch (RuntimeException failure) {
            credits.release();
            throw failure;
        }
    }

    void poll(ReplicaView replica, ApplyView state, long now,
            BiConsumer<Endpoint, WriteResponse> responses) {
        for (WriteReceipt receipt : pending) {
            WriteResponse response = receipt.outcome(replica, state, now);
            if (response != null && pending.remove(receipt)) {
                credits.release();
                responses.accept(receipt.replyEndpoint(), response);
            }
        }
    }

    void stop(BiConsumer<Endpoint, WriteResponse> responses) {
        WriteReceipt receipt;
        while ((receipt = pending.poll()) != null) {
            credits.release();
            responses.accept(receipt.replyEndpoint(), receipt.stopped());
        }
    }

    int size() {
        return pending.size();
    }

}
