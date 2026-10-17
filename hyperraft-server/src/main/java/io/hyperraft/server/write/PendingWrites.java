package io.hyperraft.server.write;

import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.ClientObservation.Operation;
import io.hyperraft.transport.rpc.WriteResponse;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * Owns bounded write admission and exactly-once credit release across poll and
 * shutdown.
 */
final class PendingWrites implements AutoCloseable {
    private final Semaphore credits;
    private final QueueSlot observation;
    private final ClientObservation clientObservation;
    private final ConcurrentLinkedQueue<WriteReceipt> pending = new ConcurrentLinkedQueue<>();

    PendingWrites(int capacity) {
        this(capacity, QueueSlot.DISABLED);
    }

    PendingWrites(int capacity, QueueSlot observation) {
        this(capacity, observation, ClientObservation.disabled());
    }

    PendingWrites(int capacity, QueueSlot observation,
                  ClientObservation clientObservation) {
        credits = new Semaphore(capacity);
        this.observation = observation;
        this.clientObservation = clientObservation;
    }

    boolean admit(Supplier<WriteReceipt> factory) {
        if (!credits.tryAcquire()) {
            observation.rejected();
            return false;
        }
        try {
            pending.add(factory.get());
            observation.admitted();
            clientObservation.inflightAccepted(Operation.WRITE);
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
                receipt.close();
                credits.release();
                observation.drained();
                clientObservation.inflightReleased(Operation.WRITE);
                responses.accept(receipt.replyEndpoint(), response, receipt.elapsed(now));
            }
        }
    }

    void stop(WriteOutcomeSink responses) {
        WriteReceipt receipt;
        while ((receipt = pending.poll()) != null) {
            receipt.close();
            credits.release();
            observation.drained();
            clientObservation.inflightReleased(Operation.WRITE);
            responses.accept(receipt.replyEndpoint(), receipt.stopped(),
                    receipt.elapsed(System.nanoTime()));
        }
    }

    int size() {
        return pending.size();
    }

    @Override
    public void close() {
        observation.close();
    }
}
