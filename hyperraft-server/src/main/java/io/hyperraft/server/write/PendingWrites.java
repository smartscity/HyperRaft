package io.hyperraft.server.write;

import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.transport.rpc.WriteResponse;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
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
            WriteOutcomeSink responses) {
        for (WriteReceipt receipt : pending) {
            WriteResponse response = receipt.outcome(replica, state, now);
            if (response != null && pending.remove(receipt)) {
                credits.release();
                responses.accept(receipt.replyEndpoint(), response, receipt.elapsed(now));
            }
        }
    }

    void stop(WriteOutcomeSink responses) {
        WriteReceipt receipt;
        while ((receipt = pending.poll()) != null) {
            credits.release();
            responses.accept(receipt.replyEndpoint(), receipt.stopped(),
                    receipt.elapsed(System.nanoTime()));
        }
    }

    int size() {
        return pending.size();
    }

}
