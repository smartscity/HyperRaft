package io.hyperraft.runtime.replica;

import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferObservation;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferRetirementProof;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;

/**
 * Admits bounded, typed transfer commands to the existing Replica serial owner.
 *
 * <p>Admission never sends an election message. Credits cover queued and pending
 * quorum requests until completion; cancellation does not undo an accepted
 * command. Inspect and confirmation are read-only protocol observations.
 */
public final class ReplicaTransfers {
    private static final long MAX_BUDGET = Duration.ofSeconds(20).toNanos();
    private final ArrayBlockingQueue<Command<?>> queue = new ArrayBlockingQueue<>(32);
    private final Semaphore credits = new Semaphore(32);
    private boolean running;
    private CompletionBatch follower;

    /**
     * Prepares one immutable intent after a fresh local quorum confirmation.
     */
    public CompletableFuture<TransferTicket> prepare(TransferIntent intent, long budgetNanos) {
        return admit(new Prepare(Objects.requireNonNull(intent), deadline(budgetNanos),
                new CompletableFuture<>()));
    }

    /**
     * Starts the exact prepared ticket once; duplicate requests cannot extend it.
     */
    public CompletableFuture<TransferObservation> start(TransferTicket ticket, long budgetNanos) {
        return admit(new Start(Objects.requireNonNull(ticket), deadline(budgetNanos),
                new CompletableFuture<>()));
    }

    /**
     * Reads source or target evidence without triggering or repeating a mutation.
     */
    public CompletableFuture<TransferObservation> inspect(TransferTicket ticket) {
        return admit(new Inspect(Objects.requireNonNull(ticket), new CompletableFuture<>()));
    }

    /**
     * Closes the source attempt, serially with Start and trigger dispatch.
     */
    public CompletableFuture<TransferReceipt> retireSource(
            TransferTicket ticket, UUID recoveryId, UUID nonce) {
        return admit(new Retire(ticket, correlation(recoveryId), correlation(nonce), true,
                new CompletableFuture<>()));
    }

    /**
     * Closes the target gate, serially with consumption before durable self-vote.
     */
    public CompletableFuture<TransferReceipt> retireTarget(
            TransferTicket ticket, UUID recoveryId, UUID nonce) {
        return admit(new Retire(ticket, correlation(recoveryId), correlation(nonce), false,
                new CompletableFuture<>()));
    }

    /**
     * Obtains fresh quorum evidence, optionally bound to an expected configuration.
     */
    public CompletableFuture<LeadershipConfirmation> confirm(
            UUID nonce, long minTermExclusive, Long configurationIndex,
            String configurationDigest, long budgetNanos) {
        if (minTermExclusive < 0 || (configurationIndex == null) != (configurationDigest == null)
                || configurationIndex != null && (configurationIndex < 0
                || !configurationDigest.matches("[0-9a-f]{64}"))) {
            throw new IllegalArgumentException("invalid confirmation expectation");
        }
        return admit(new Confirm(correlation(nonce), minTermExclusive, configurationIndex,
                configurationDigest, deadline(budgetNanos), new CompletableFuture<>()));
    }

    /**
     * Prepares an explicit recovery election for this source's unresolved ticket.
     *
     * <p>The caller must present the original term and source identity in the
     * ticket. A different current Leader requires fresh confirmation instead.
     */
    public CompletableFuture<TransferTicket> prepareRevalidation(
            TransferTicket original, UUID recoveryId, long budgetNanos) {
        return admit(new PrepareRecovery(Objects.requireNonNull(original),
                correlation(recoveryId), deadline(budgetNanos), new CompletableFuture<>()));
    }

    /**
     * Consumes one recovery ticket and starts normal election, potentially pausing writes.
     */
    public CompletableFuture<TransferObservation> revalidate(
            TransferTicket ticket, long budgetNanos) {
        return admit(new Revalidate(Objects.requireNonNull(ticket), deadline(budgetNanos),
                new CompletableFuture<>()));
    }

    /**
     * Installs trusted evidence for the exact old ticket before allowing another intent.
     */
    public CompletableFuture<TransferObservation> install(TransferRetirementProof proof) {
        return admit(new Install(Objects.requireNonNull(proof), new CompletableFuture<>()));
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
        Command<?> command;
        while ((command = queue.poll()) != null) {
            command.result().completeExceptionally(cause);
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

    private synchronized <R> CompletableFuture<R> admit(Command<R> command) {
        if (!running) {
            command.result().completeExceptionally(new RuntimeFailure(Reason.SERVER_STOPPED));
        } else if (!credits.tryAcquire()) {
            command.result().completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
        } else {
            command.result().whenComplete((result, failure) -> credits.release());
            if (!queue.offer(command)) {
                command.result().completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
            } else if (follower != null) {
                follower.signal();
                follower = null;
            }
        }
        return command.result();
    }

    private static UUID correlation(UUID id) {
        return Objects.requireNonNull(id, "correlation");
    }

    private static long deadline(long budget) {
        if (budget <= 0) {
            throw new IllegalArgumentException("positive transfer budget required");
        }
        return System.nanoTime() + Math.min(MAX_BUDGET, budget);
    }

    sealed interface Command<R> {
        CompletableFuture<R> result();
    }

    record Prepare(TransferIntent intent, long deadline,
                   CompletableFuture<TransferTicket> result) implements Command<TransferTicket> {}

    record Start(TransferTicket ticket, long deadline,
                 CompletableFuture<TransferObservation> result) implements Command<TransferObservation> {}

    record Inspect(TransferTicket ticket,
                   CompletableFuture<TransferObservation> result) implements Command<TransferObservation> {}

    record Retire(TransferTicket ticket, UUID recoveryId, UUID nonce, boolean source,
                  CompletableFuture<TransferReceipt> result) implements Command<TransferReceipt> {
        Retire {
            Objects.requireNonNull(ticket, "ticket");
        }
    }

    record Confirm(UUID nonce, long minTerm, Long configurationIndex, String configurationDigest,
                   long deadline, CompletableFuture<LeadershipConfirmation> result)
            implements Command<LeadershipConfirmation> {}

    record PrepareRecovery(TransferTicket original, UUID recoveryId, long deadline,
                           CompletableFuture<TransferTicket> result) implements Command<TransferTicket> {}

    record Revalidate(TransferTicket ticket, long deadline,
                      CompletableFuture<TransferObservation> result) implements Command<TransferObservation> {}

    record Install(TransferRetirementProof proof,
                   CompletableFuture<TransferObservation> result) implements Command<TransferObservation> {}
}
