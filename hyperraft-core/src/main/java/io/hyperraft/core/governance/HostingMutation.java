package io.hyperraft.core.governance;

import java.util.Objects;
import java.util.UUID;

/**
 * Durable attribution published atomically with one Group's local hosting state.
 *
 * <p>This is the latest associated mutation, not an unbounded execution history.
 * Replacing it never permits replay of an old ticket. The catalog header and
 * Group record provide the storage and resource scope.
 */
public record HostingMutation(
        UUID authorityId, UUID operationId, UUID stepId, UUID issuerIncarnation,
        long issuerSequence, String inputDigest, Action action, Effect effect,
        long publishedRevision) {
    public HostingMutation {
        Objects.requireNonNull(authorityId, "authorityId");
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(stepId, "stepId");
        Objects.requireNonNull(issuerIncarnation, "issuerIncarnation");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(effect, "effect");
        CanonicalGovernanceEncoding.requireDigest(inputDigest);
        if (issuerSequence < 1 || publishedRevision < 1
                || (action == Action.ENSURE) != (effect == Effect.HOSTED)) {
            throw new IllegalArgumentException("invalid hosting attribution");
        }
    }

    public enum Action { ENSURE, DESTROY }
    public enum Effect { HOSTED, TOMBSTONED, CLEANED }

    /**
     * Binds the forced image's revision to the exact ticket that caused it.
     */
    public static HostingMutation of(AdminStepTicket ticket, Effect effect, long revision) {
        Action action = switch (ticket.action()) {
            case ENSURE_REPLICA -> Action.ENSURE;
            case DESTROY_REPLICA -> Action.DESTROY;
            case MEMBERSHIP -> throw new IllegalArgumentException("membership is not hosting");
        };
        return new HostingMutation(ticket.authorityId(), ticket.operationId(), ticket.stepId(),
                ticket.issuerIncarnation(), ticket.issuerSequence(), ticket.inputDigest(), action, effect, revision);
    }

    /**
     * Preserves the original Destroy provenance when recovery completes its purge.
     */
    public HostingMutation cleaned(long revision) {
        if (action != Action.DESTROY || revision <= publishedRevision) {
            throw new IllegalArgumentException("cleanup must advance a Destroy mutation");
        }
        return new HostingMutation(authorityId, operationId, stepId, issuerIncarnation,
                issuerSequence, inputDigest, action, Effect.CLEANED, revision);
    }

    public boolean matches(AdminStepTicket ticket) {
        return ticket.action() != AdminStepAction.MEMBERSHIP
                && authorityId.equals(ticket.authorityId()) && operationId.equals(ticket.operationId())
                && stepId.equals(ticket.stepId()) && issuerIncarnation.equals(ticket.issuerIncarnation())
                && issuerSequence == ticket.issuerSequence() && inputDigest.equals(ticket.inputDigest())
                && (action == Action.ENSURE) == (ticket.action() == AdminStepAction.ENSURE_REPLICA);
    }
}
