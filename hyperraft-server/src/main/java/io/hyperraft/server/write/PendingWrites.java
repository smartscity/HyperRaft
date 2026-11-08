package io.hyperraft.server.write;

import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.ClientObservation.Operation;
import io.hyperraft.transport.rpc.WriteResponse;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * Owns bounded admission, deadline ordering and exactly-once terminal removal.
 *
 * <p>The tracker serializes admission and consumption. Producers only access the
 * ready mailbox through coalesced notices. Both queues contain at most one
 * reference per admitted receipt; terminal removal precedes credit release.
 */
final class PendingWrites implements AutoCloseable {
    private final Semaphore credits;
    private final QueueSlot observation;
    private final ClientObservation clientObservation;
    private final PriorityQueue<WriteReceipt> deadlines = new PriorityQueue<>(
            Comparator.comparingLong(WriteReceipt::deadline));
    private final ConcurrentLinkedQueue<WriteReceipt> ready = new ConcurrentLinkedQueue<>();
    private final Runnable wake;

    PendingWrites(int capacity, QueueSlot observation,
                  ClientObservation clientObservation, Runnable wake) {
        credits = new Semaphore(capacity);
        this.observation = observation;
        this.clientObservation = clientObservation;
        this.wake = wake;
    }

    boolean admit(Supplier<WriteReceipt> factory) {
        if (!credits.tryAcquire()) {
            observation.rejected();
            return false;
        }
        WriteReceipt receipt;
        try {
            receipt = factory.get();
        } catch (RuntimeException failure) {
            credits.release();
            throw failure;
        }
        deadlines.add(receipt);
        observation.admitted();
        clientObservation.inflightAccepted(Operation.WRITE);
        receipt.subscribe(ready, wake);
        wake.run();
        return true;
    }

    long drain(Supplier<ReplicaView> replica, Supplier<ApplyView> state,
               long now, List<Runnable> deliveries) {
        WriteReceipt receipt;
        while ((receipt = ready.poll()) != null) {
            receipt.consumed();
            WriteResponse response = receipt.outcome(replica.get(), state.get(), System.nanoTime());
            if (response != null) {
                finish(receipt, response, now, deliveries);
            }
        }
        while ((receipt = deadlines.peek()) != null && receipt.deadline() <= now) {
            finish(receipt, receipt.outcome(replica.get(), state.get(), System.nanoTime()), now, deliveries);
        }
        return deadlines.isEmpty() ? Long.MAX_VALUE : deadlines.peek().deadline();
    }

    private void finish(WriteReceipt receipt, WriteResponse response, long now,
                        List<Runnable> deliveries) {
        try (var span = receipt.observe("WRITE_RETIRE_DEADLINE")) {
            if (!deadlines.remove(receipt)) {
                return;
            }
        }
        try (var span = receipt.observe("WRITE_RETIRE_CLOSE")) {
            receipt.close();
        }
        try (var span = receipt.observe("WRITE_RETIRE_CREDIT")) {
            credits.release();
        }
        try (var span = receipt.observe("WRITE_RETIRE_QUEUE_METRIC")) {
            observation.drained();
        }
        try (var span = receipt.observe("WRITE_RETIRE_CLIENT_METRIC")) {
            clientObservation.inflightReleased(Operation.WRITE);
        }
        Runnable delivery;
        try (var span = receipt.observe("WRITE_RETIRE_DELIVERY_CREATE")) {
            delivery = receipt.delivery(response, now);
        }
        try (var span = receipt.observe("WRITE_RETIRE_DELIVERY_ENQUEUE")) {
            deliveries.add(delivery);
        }
    }

    void stop(List<Runnable> deliveries) {
        WriteReceipt receipt;
        while ((receipt = deadlines.peek()) != null) {
            finish(receipt, receipt.stopped(), System.nanoTime(), deliveries);
        }
    }

    int size() {
        return deadlines.size();
    }

    @Override
    public void close() {
        observation.close();
    }
}
