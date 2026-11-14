package io.hyperraft.runtime.replica;

import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.runtime.replica.transfer.TransferFailure;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Owns the sole pending transfer ReadIndex probe and its bounded continuation.
 *
 * <p>Completion is polled on the Replica owner. No transport or disk callback
 * mutates transfer state, and a stopped probe cannot later prepare a ticket.
 */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class TransferQuorumProbe {
    private final ReplicaReads reads;
    private final TransferPreconditions preconditions;
    private Pending pending;

    void begin(UUID nonce, long deadline, CompletableFuture<?> result,
               Consumer<LeadershipConfirmation> completion) {
        if (pending != null) {
            throw new TransferFailure(TransferFailure.Reason.OPERATION_CONFLICT);
        }
        GroupMembership configuration = preconditions.leader();
        if (System.nanoTime() - deadline >= 0) {
            throw new TransferFailure(TransferFailure.Reason.TICKET_EXPIRED);
        }
        pending = new Pending(preconditions.term(), configuration, nonce, deadline,
                reads.admit(deadline), result, completion);
    }

    long nextDeadlineNanos() {
        return pending == null ? Long.MAX_VALUE : pending.deadline();
    }

    boolean active() {
        return pending != null;
    }

    boolean tick(long now) {
        Pending current = pending;
        if (current == null) {
            return false;
        }
        if (now - current.deadline() >= 0) {
            pending = null;
            current.read().cancel(false);
            current.result().completeExceptionally(
                    new TransferFailure(TransferFailure.Reason.NO_QUORUM_EVIDENCE));
            return true;
        }
        if (!current.read().isDone()) {
            return false;
        }
        pending = null;
        try {
            long index = current.read().join();
            current.completion().accept(preconditions.confirmation(
                    current.term(), current.configuration(), index, current.nonce()));
        } catch (RuntimeException failure) {
            current.result().completeExceptionally(failure);
        }
        return true;
    }

    void stop(Throwable cause) {
        Pending current = pending;
        pending = null;
        if (current != null) {
            current.read().cancel(false);
            current.result().completeExceptionally(cause);
        }
    }

    private record Pending(long term, GroupMembership configuration, UUID nonce, long deadline,
                           CompletableFuture<Long> read, CompletableFuture<?> result,
                           Consumer<LeadershipConfirmation> completion) {}
}
