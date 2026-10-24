package io.hyperraft.control.leadership;

import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferTicket;
import java.util.Objects;
import lombok.Builder;

/**
 * Owns durable single-send intent, immutable outcome, and evidence-based release.
 *
 * <p>Journal publication precedes any effect authorized by a returned replacement.
 * Historical completion and permission for a new operation are independent.
 */
@Builder(toBuilder = true)
public record LeadershipTransferIntent(TransferIdentity identity, TransferStage stage,
                                       TransferFence fence, Resolution resolution,
                                       TransferRecovery recovery, long revision,
                                       long elapsedMillis, String updatedAt) {
    public enum Resolution { UNRESOLVED, GOAL_OBSERVED, RETIRED, TERM_FENCED }

    public LeadershipTransferIntent {
        Objects.requireNonNull(identity);
        Objects.requireNonNull(stage);
        Objects.requireNonNull(fence);
        Objects.requireNonNull(resolution);
        Objects.requireNonNull(recovery);
        java.time.Instant.parse(updatedAt);
        if (revision < 1 || elapsedMillis < 0) {
            throw new IllegalArgumentException("invalid transfer revision");
        }
        TransferTicket ticket = stage.ticket();
        if (ticket != null && (!ticket.operationId().equals(identity.operationId())
                || !ticket.clusterId().equals(identity.clusterId())
                || !ticket.groupId().equals(identity.groupId())
                || !ticket.targetNodeId().equals(identity.target())
                || !ticket.inputDigest().equals(identity.inputDigest())
                || ticket.purpose() != TransferPurpose.TRANSFER)) {
            throw new IllegalArgumentException("prepared ticket differs from durable intent");
        }
        if (recovery.election() != null) {
            TransferTicket recovered = recovery.election().ticket();
            if (ticket == null || !recovered.operationId().equals(ticket.operationId())
                    || !recovered.clusterId().equals(ticket.clusterId())
                    || !recovered.groupId().equals(ticket.groupId())
                    || recovered.sourceTerm() != ticket.sourceTerm()) {
                throw new IllegalArgumentException("recovery ticket differs from parent");
            }
        }
        if (resolution != Resolution.UNRESOLVED
                && (!stage.status().terminal() || recovery.active()
                || !recovery.fenced(fence.confirmation())
                || stage.sendState() != TransferStage.SendState.NOT_SENT && fence.proof(ticket) == null)) {
            throw new IllegalArgumentException("unproved transfer cannot release governance");
        }
        if (stage instanceof TransferStage.Finished finished) {
            if (finished.result() == TransferStage.Result.TARGET_CONFIRMED
                    && (fence.confirmation() == null || ticket == null
                    || !fence.confirmation().fences(ticket)
                    || !fence.confirmation().leaderId().equals(identity.target()))) {
                throw new IllegalArgumentException("target success requires fresh quorum evidence");
            }
            if (finished.result() == TransferStage.Result.ALREADY_LEADER
                    && (ticket != null || fence.confirmation() == null
                    || !fence.confirmation().clusterId().equals(identity.clusterId())
                    || !fence.confirmation().groupId().equals(identity.groupId())
                    || !fence.confirmation().leaderId().equals(identity.target()))) {
                throw new IllegalArgumentException("already Leader requires quorum evidence");
            }
            if (finished.result() == TransferStage.Result.CANCELLED_BEFORE_TRIGGER
                    && stage.sendState() != TransferStage.SendState.NOT_SENT
                    && (fence.source() == null || fence.source().kind()
                    != io.hyperraft.core.leadership.TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER)) {
                throw new IllegalArgumentException("cancellation lacks no-trigger evidence");
            }
        }
    }

    public boolean released() {
        return resolution != Resolution.UNRESOLVED;
    }

    public LeadershipTransferIntent prepared(TransferTicket ticket) {
        if (!(stage instanceof TransferStage.Preparing)) {
            throw new IllegalStateException("preparation no longer active");
        }
        return toBuilder().stage(new TransferStage.Prepared(ticket)).build();
    }

    public LeadershipTransferIntent execute(String keyHash) {
        return toBuilder().stage(stage.execute(keyHash)).build();
    }

    public LeadershipTransferIntent finish(TransferStage.Result result, TransferReason reason) {
        return toBuilder().stage(stage.finish(result, reason)).build();
    }
}
