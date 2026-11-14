package io.hyperraft.server.write;

import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.ClientObservation.Operation;
import io.hyperraft.transport.rpc.WriteResponse;
import java.util.List;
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
    private final WriteDeadlines<WriteReceipt> deadlines;
    private final ConcurrentLinkedQueue<WriteReceipt> ready = new ConcurrentLinkedQueue<>();
    private final Runnable wake;

    PendingWrites(int capacity, QueueSlot observation,
                  ClientObservation clientObservation, Runnable wake) {
        credits = new Semaphore(capacity);
        deadlines = new WriteDeadlines<>(capacity);
        this.observation = observation;
        this.clientObservation = clientObservation;
        this.wake = wake;
    }

    boolean admit(Supplier<WriteReceipt> factory, Supplier<ReplicaView> replica,
                  Supplier<ApplyView> state) {
        if (!credits.tryAcquire()) {
            observation.rejected();
            return false;
        }
        WriteReceipt receipt;
        try {
            receipt = factory.get();
        } catch (RuntimeException | Error failure) {
            credits.release();
            throw failure;
        }
        boolean queueObserved = false;
        boolean clientObserved = false;
        try {
            deadlines.schedule(receipt, receipt.deadline());
            queueObserved = true;
            observation.admitted();
            clientObserved = true;
            clientObservation.inflightAccepted(Operation.WRITE);
            receipt.subscribe(ready, wake, replica, state);
            wake.run();
            return true;
        } catch (RuntimeException failure) {
            rollbackRegistration(receipt, failure, queueObserved, clientObserved);
            throw new WriteRegistrationFailure(failure);
        } catch (Error failure) {
            rollbackRegistration(receipt, failure, queueObserved, clientObserved);
            throw failure;
        }
    }

    /**
     * Withdraws local waiting after append was attempted, without cancelling it.
     *
     * <p>Admission and retirement share the caller's monitor. This failed admission
     * still owns its credit; cleanup attempts continue without hiding the cause.
     * Observer calls that themselves failed have only best-effort compensation;
     * their exceptions remain attached and do not prevent owned-resource cleanup.
     */
    private void rollbackRegistration(WriteReceipt receipt, Throwable failure,
                                      boolean queueObserved, boolean clientObserved) {
        cleanupRegistration(failure, () -> deadlines.remove(receipt));
        cleanupRegistration(failure, receipt::close);
        cleanupRegistration(failure, credits::release);
        if (queueObserved) {
            cleanupRegistration(failure, observation::drained);
        }
        if (clientObserved) {
            cleanupRegistration(failure, () -> clientObservation.inflightReleased(Operation.WRITE));
        }
    }

    private void cleanupRegistration(Throwable failure, Runnable cleanup) {
        try {
            cleanup.run();
        } catch (RuntimeException | Error secondary) {
            if (secondary != failure) {
                failure.addSuppressed(secondary);
            }
        }
    }

    /**
     * Examines bounded work and collects at most one terminal delivery.
     *
     * <p>Nonterminal notices consume the same budget. Every normal exit preserves
     * the remaining-ready signal, including after the first terminal removal.
     */
    int drain(Supplier<ReplicaView> replica, Supplier<ApplyView> state,
               long now, List<Runnable> deliveries, int budget) {
        WriteReceipt receipt;
        int handled = 0;
        boolean terminal = false;
        while (handled < budget && (receipt = ready.poll()) != null) {
            handled++;
            receipt.consumed();
            WriteResponse response = receipt.outcome(replica.get(), state.get(), System.nanoTime());
            if (response != null && finish(receipt, response, now, deliveries)) {
                terminal = true;
                break;
            }
        }
        while (!terminal && handled < budget && (receipt = deadlines.first()) != null
                && receipt.deadline() <= now) {
            handled++;
            terminal = finish(receipt,
                    receipt.outcome(replica.get(), state.get(), System.nanoTime()), now, deliveries);
        }
        if (!ready.isEmpty()) {
            wake.run();
        }
        return handled;
    }

    private boolean finish(WriteReceipt receipt, WriteResponse response, long now,
                           List<Runnable> deliveries) {
        try (var span = receipt.observe("WRITE_RETIRE_DEADLINE")) {
            if (!deadlines.remove(receipt)) {
                return false;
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
        return true;
    }

    void stop(List<Runnable> deliveries) {
        WriteReceipt receipt;
        while ((receipt = deadlines.first()) != null) {
            finish(receipt, receipt.stopped(), System.nanoTime(), deliveries);
        }
    }

    int size() {
        return deadlines.size();
    }

    long nextDeadline() {
        return deadlines.nextDeadline();
    }

    @Override
    public void close() {
        observation.close();
    }
}
