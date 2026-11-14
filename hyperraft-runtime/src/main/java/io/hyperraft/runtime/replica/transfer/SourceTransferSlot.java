package io.hyperraft.runtime.replica.transfer;

import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.ReplicaIdentity;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferRetirementProof;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.core.leadership.TransferObservation;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

/**
 * Owns source sequences and at most one parent attempt plus its recovery attempt.
 *
 * <p>All methods run on the Replica serial owner. Preparation requires a fresh
 * local ReadIndex confirmation supplied by that owner. Retired sequence history
 * is constant-space: an absent older ticket is never executable and its detailed
 * historical outcome is unknown.
 */
public final class SourceTransferSlot {
    private static final long MAX_PREPARATION_NANOS = Duration.ofSeconds(20).toNanos();
    private final ReplicaIdentity identity;
    private long issuedSequence;
    private SourceTransferAttempt parent;
    private SourceTransferAttempt recovery;

    public SourceTransferSlot(ReplicaIdentity identity) {
        this.identity = Objects.requireNonNull(identity);
    }

    /**
     * Reserves a ticket without sending any election message or changing term.
     */
    public TransferTicket prepare(TransferIntent intent, LeadershipConfirmation confirmation,
                                  long now, long remainingNanos) {
        validateConfirmation(confirmation);
        expire(now);
        fenceConfirmed(confirmation);
        if (intent.purpose() != TransferPurpose.TRANSFER) {
            throw new TransferFailure(TransferFailure.Reason.INVALID_TICKET);
        }
        if (parent != null && parent.ticket().intent().equals(intent)) {
            return reusable(parent, confirmation);
        }
        if (blocked()) {
            throw new TransferFailure(TransferFailure.Reason.OPERATION_CONFLICT);
        }
        long deadline = deadline(now, remainingNanos);
        TransferTicket ticket = issue(intent, confirmation);
        parent = new SourceTransferAttempt(ticket, deadline);
        recovery = null;
        return ticket;
    }

    /**
     * Reserves the sole explicit recovery election for an unresolved parent.
     */
    public TransferTicket prepareRecovery(TransferTicket original, TransferIntent intent,
                                          LeadershipConfirmation confirmation,
                                          long now, long remainingNanos) {
        validateConfirmation(confirmation);
        expire(now);
        validateScope(original);
        if (parent == null || !parent.ticket().equals(original) || !parent.blocked()
                || !parent.triggerPossible()
                || original.purpose() != TransferPurpose.TRANSFER
                || intent.purpose() != TransferPurpose.REVALIDATE_TERM
                || !intent.operationId().equals(original.operationId())
                || confirmation.term() != original.sourceTerm()
                || !intent.targetNodeId().equals(identity.nodeId())
                || !intent.targetIncarnation().equals(identity.incarnation())) {
            throw new TransferFailure(TransferFailure.Reason.PRECONDITION_CHANGED);
        }
        if (recovery != null) {
            if (recovery.ticket().intent().equals(intent)) {
                return reusable(recovery, confirmation);
            }
            if (!recovery.closedWithoutTrigger()) {
                throw new TransferFailure(TransferFailure.Reason.OPERATION_CONFLICT);
            }
        }
        long deadline = deadline(now, remainingNanos);
        TransferTicket ticket = issue(intent, confirmation);
        parent.retire();
        recovery = new SourceTransferAttempt(ticket, deadline);
        return ticket;
    }

    /**
     * Fixes the barrier once; a duplicate cannot extend its budget or target.
     */
    public void start(TransferTicket ticket, long now, long barrier) {
        start(ticket, now, barrier, MAX_PREPARATION_NANOS);
    }

    /**
     * Uses the smaller remaining budget; Start never renews the preparation deadline.
     */
    public void start(TransferTicket ticket, long now, long barrier, long remainingNanos) {
        require(ticket).start(now, barrier, Math.min(remainingNanos, MAX_PREPARATION_NANOS));
    }

    /**
     * Marks the trigger as possibly sent before the caller touches a channel.
     */
    public boolean claimTrigger(TransferTicket ticket, long now) {
        return require(ticket).claimTrigger(now);
    }

    /**
     * Returns the fixed target only while that exact attempt is retained.
     */
    public Long barrier(TransferTicket ticket) {
        return require(ticket).barrier();
    }

    /**
     * Returns the ordinary ticket that can still claim its one trigger.
     */
    public TransferTicket catchingUp() {
        return parent != null && parent.observation().phase() == TransferObservation.Phase.CATCHING_UP
                ? parent.ticket() : null;
    }

    /**
     * Stops advancement on a changed precondition without inventing an RPC receipt.
     */
    public void stopAdvancing(TransferTicket ticket) {
        require(ticket).retire();
    }

    /**
     * Reports whether a future ordinary governance operation must remain excluded.
     */
    public boolean blocked() {
        return parent != null && parent.blocked() || recovery != null && recovery.blocked();
    }

    /**
     * Excludes a competing trigger only when it is not already separated by term.
     *
     * <p>The target still validates the new ticket against its actual current
     * Leader and committed configuration. Old historical outcomes remain unknown.
     */
    public boolean blocksTrigger(long term) {
        return parent != null && parent.blocked() && parent.ticket().sourceTerm() >= term
                || recovery != null && recovery.blocked() && recovery.ticket().sourceTerm() >= term;
    }

    /**
     * Returns only a live attempt's expiry, excluding retained historical states.
     */
    public long nextDeadlineNanos() {
        return Math.min(parent == null ? Long.MAX_VALUE : parent.nextDeadlineNanos(),
                recovery == null ? Long.MAX_VALUE : recovery.nextDeadlineNanos());
    }

    /**
     * Releases expired work without erasing a possibly dispatched trigger.
     */
    public void expire(long now) {
        if (parent != null) {
            parent.expire(now);
        }
        if (recovery != null) {
            recovery.expire(now);
        }
    }

    /**
     * Closes the exact source attempt and returns only history still known locally.
     */
    public TransferReceipt retire(TransferTicket ticket, UUID recoveryId, UUID nonce) {
        validateScope(ticket);
        if (!identity.incarnation().equals(ticket.sourceIncarnation())) {
            return new TransferReceipt(ticket, recoveryId, nonce,
                    TransferReceipt.Kind.SOURCE_INSTANCE_CHANGED);
        }
        if (ticket.sequence() > issuedSequence) {
            throw new TransferFailure(TransferFailure.Reason.INVALID_TICKET);
        }
        SourceTransferAttempt attempt = find(ticket);
        var receipt = new TransferReceipt(ticket, recoveryId, nonce, attempt == null
                ? TransferReceipt.Kind.RETIRED_UNKNOWN_HISTORY : attempt.retire());
        if (attempt != null) {
            attempt.recordRetirement(receipt);
        }
        return receipt;
    }

    /**
     * Reads retained evidence after applying local work expiry, without triggering election.
     */
    public TransferObservation inspect(TransferTicket ticket, long now) {
        validateScope(ticket);
        if (!identity.incarnation().equals(ticket.sourceIncarnation())) {
            return new TransferObservation(ticket, TransferObservation.Phase.UNKNOWN,
                    TransferObservation.Reason.INSTANCE_CHANGED, null, null);
        }
        if (ticket.sequence() > issuedSequence) {
            throw new TransferFailure(TransferFailure.Reason.INVALID_TICKET);
        }
        expire(now);
        SourceTransferAttempt attempt = find(ticket);
        return attempt == null ? new TransferObservation(ticket, TransferObservation.Phase.UNKNOWN,
                TransferObservation.Reason.HISTORY_UNAVAILABLE, null, null) : attempt.observation();
    }

    /**
     * Installs trusted, fully associated evidence before releasing governance.
     */
    public void install(TransferRetirementProof proof) {
        validateScope(proof.ticket());
        SourceTransferAttempt attempt = find(proof.ticket());
        if (attempt != null) {
            if (attempt.triggerPossible() && proof.confirmation() == null
                    && proof.source() != null
                    && proof.source().kind() == TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER) {
                throw new TransferFailure(TransferFailure.Reason.PRECONDITION_CHANGED);
            }
            attempt.proveRetired();
        }
    }

    private void fenceConfirmed(LeadershipConfirmation confirmation) {
        if (parent != null && confirmation.fences(parent.ticket())) {
            parent.proveRetired();
        }
        if (recovery != null && confirmation.fences(recovery.ticket())) {
            recovery.proveRetired();
        }
    }

    private TransferTicket reusable(SourceTransferAttempt attempt,
                                     LeadershipConfirmation confirmation) {
        TransferTicket ticket = attempt.ticket();
        if (!attempt.blocked()) {
            throw new TransferFailure(TransferFailure.Reason.TICKET_RETIRED);
        }
        if (ticket.sourceTerm() != confirmation.term()
                || ticket.configurationLogIndex() != confirmation.configurationLogIndex()
                || !ticket.configurationDigest().equals(confirmation.configurationDigest())) {
            throw new TransferFailure(TransferFailure.Reason.PRECONDITION_CHANGED);
        }
        return ticket;
    }

    private TransferTicket issue(TransferIntent intent, LeadershipConfirmation confirmation) {
        if (confirmation.term() == Long.MAX_VALUE) {
            throw new TransferFailure(TransferFailure.Reason.PRECONDITION_CHANGED);
        }
        if (issuedSequence == Long.MAX_VALUE) {
            throw new TransferFailure(TransferFailure.Reason.OPERATION_CONFLICT);
        }
        long next = issuedSequence + 1;
        var ticket = new TransferTicket(intent.operationId(), identity.clusterId(), identity.groupId(),
                identity.nodeId(), identity.incarnation(), confirmation.term(), next,
                intent.targetNodeId(), intent.targetIncarnation(), confirmation.configurationLogIndex(),
                confirmation.configurationDigest(), intent.inputDigest(), intent.purpose(),
                intent.recoveryAttemptId());
        issuedSequence = next;
        return ticket;
    }

    private SourceTransferAttempt require(TransferTicket ticket) {
        validateScope(ticket);
        if (!identity.incarnation().equals(ticket.sourceIncarnation())) {
            throw new TransferFailure(TransferFailure.Reason.INSTANCE_CHANGED);
        }
        SourceTransferAttempt attempt = find(ticket);
        if (attempt == null) {
            throw new TransferFailure(ticket.sequence() <= issuedSequence
                    ? TransferFailure.Reason.TICKET_RETIRED : TransferFailure.Reason.INVALID_TICKET);
        }
        return attempt;
    }

    private SourceTransferAttempt find(TransferTicket ticket) {
        for (SourceTransferAttempt attempt : new SourceTransferAttempt[] {parent, recovery}) {
            if (attempt != null && attempt.ticket().sequence() == ticket.sequence()) {
                if (!attempt.ticket().equals(ticket)) {
                    throw new TransferFailure(TransferFailure.Reason.INVALID_TICKET);
                }
                return attempt;
            }
        }
        return null;
    }

    private void validateScope(TransferTicket ticket) {
        if (!identity.contains(ticket) || !identity.nodeId().equals(ticket.sourceNodeId())) {
            throw new TransferFailure(TransferFailure.Reason.INVALID_TICKET);
        }
    }

    private void validateConfirmation(LeadershipConfirmation confirmation) {
        if (!identity.confirms(confirmation)) {
            throw new TransferFailure(TransferFailure.Reason.NO_QUORUM_EVIDENCE);
        }
        if (parent != null && confirmation.term() < parent.ticket().sourceTerm()) {
            throw new TransferFailure(TransferFailure.Reason.PRECONDITION_CHANGED);
        }
    }

    private static long deadline(long now, long remainingNanos) {
        if (remainingNanos <= 0) {
            throw new TransferFailure(TransferFailure.Reason.TICKET_EXPIRED);
        }
        return now + Math.min(remainingNanos, MAX_PREPARATION_NANOS);
    }
}
