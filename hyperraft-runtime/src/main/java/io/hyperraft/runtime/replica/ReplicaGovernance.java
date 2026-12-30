package io.hyperraft.runtime.replica;

import io.hyperraft.core.governance.AdminStepFailure;
import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepObservation;
import io.hyperraft.core.governance.AdminStepRetirement;
import io.hyperraft.core.governance.AdminStepTicket;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;

/**
 * Bounded ingress for governed membership commands on the existing Replica owner.
 *
 * <p>Cancellation only releases a response waiter; it never cancels an accepted
 * Raft configuration. Each request has one semantic invocation and no retry.
 */
public final class ReplicaGovernance {
    private static final long MAX_BUDGET = Duration.ofSeconds(30).toNanos();
    private final UUID authority;
    private final ArrayBlockingQueue<Command<?>> queue = new ArrayBlockingQueue<>(32);
    private final Semaphore credits = new Semaphore(32);
    private boolean running;
    private CompletionBatch follower;

    ReplicaGovernance(UUID authority) {
        this.authority = authority;
    }

    public CompletableFuture<AdminStepTicket> prepare(AdminStepIntent intent, long budgetNanos) {
        return admit(new Prepare(Objects.requireNonNull(intent), deadline(budgetNanos),
                new CompletableFuture<>()));
    }

    public CompletableFuture<AdminStepObservation> start(
            AdminStepTicket ticket, UUID nonce, long budgetNanos) {
        return admit(new Start(Objects.requireNonNull(ticket), Objects.requireNonNull(nonce),
                deadline(budgetNanos), new CompletableFuture<>()));
    }

    public CompletableFuture<AdminStepObservation> inspect(
            AdminStepTicket ticket, UUID nonce, long budgetNanos) {
        return admit(new Inspect(Objects.requireNonNull(ticket), Objects.requireNonNull(nonce),
                deadline(budgetNanos), new CompletableFuture<>()));
    }

    public CompletableFuture<AdminStepRetirement> retire(
            AdminStepTicket ticket, UUID recoveryId, UUID nonce, long budgetNanos) {
        return admit(new Retire(Objects.requireNonNull(ticket), Objects.requireNonNull(recoveryId),
                Objects.requireNonNull(nonce), deadline(budgetNanos), new CompletableFuture<>()));
    }

    boolean enabled() {
        return authority != null;
    }

    synchronized void open() {
        running = true;
    }

    /**
     * Registers the next accepted control command under its admission lock.
     * An already queued command vetoes the longer pause.
     */
    synchronized boolean armFollower(CompletionBatch events) {
        if (!queue.isEmpty()) {
            return false;
        }
        follower = events;
        return true;
    }

    /**
     * Seals the queue before the dispatcher unwinds a reentrant stop.
     */
    synchronized void closeAdmission() {
        follower = null;
        running = false;
    }

    synchronized void close(Throwable cause) {
        closeAdmission();
        Command<?> request;
        while ((request = queue.poll()) != null) {
            request.result().completeExceptionally(cause);
        }
    }

    /**
     * Gives an admitted control command priority over speculative writes.
     */
    boolean hasPending() {
        return !queue.isEmpty();
    }

    Command<?> poll() {
        return queue.poll();
    }

    private synchronized <R> CompletableFuture<R> admit(Command<R> request) {
        if (!enabled()) {
            request.result().completeExceptionally(
                    new AdminStepFailure(AdminStepFailure.Reason.CAPABILITY_NOT_AVAILABLE));
        } else if (!running) {
            request.result().completeExceptionally(
                    new AdminStepFailure(AdminStepFailure.Reason.CONTROL_STOPPED));
        } else if (!credits.tryAcquire()) {
            request.result().completeExceptionally(
                    new AdminStepFailure(AdminStepFailure.Reason.BACKPRESSURE));
        } else {
            request.result().whenComplete((value, failure) -> credits.release());
            if (!queue.offer(request)) {
                request.result().completeExceptionally(
                        new AdminStepFailure(AdminStepFailure.Reason.BACKPRESSURE));
            } else if (follower != null) {
                follower.signal();
                follower = null;
            }
        }
        return request.result();
    }

    private static long deadline(long budget) {
        if (budget <= 0) {
            throw new IllegalArgumentException("positive step budget required");
        }
        return System.nanoTime() + Math.min(budget, MAX_BUDGET);
    }

    sealed interface Command<R> {
        long deadline();
        CompletableFuture<R> result();
    }

    record Prepare(AdminStepIntent intent, long deadline,
                   CompletableFuture<AdminStepTicket> result) implements Command<AdminStepTicket> {}

    record Start(AdminStepTicket ticket, UUID nonce, long deadline,
                 CompletableFuture<AdminStepObservation> result) implements Command<AdminStepObservation> {}

    record Inspect(AdminStepTicket ticket, UUID nonce, long deadline,
                   CompletableFuture<AdminStepObservation> result) implements Command<AdminStepObservation> {}

    record Retire(AdminStepTicket ticket, UUID recoveryId, UUID nonce, long deadline,
                  CompletableFuture<AdminStepRetirement> result) implements Command<AdminStepRetirement> {}
}
