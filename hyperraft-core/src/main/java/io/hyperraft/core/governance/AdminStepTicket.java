package io.hyperraft.core.governance;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable owner-issued permission to consume exactly one prepared step.
 *
 * <p>Identity and digest equality do not themselves authorize execution. The
 * serial owner must retain the matching slot, check actual versions, and consume
 * it before delegation. A retired or foreign-incarnation ticket cannot be revived.
 */
public record AdminStepTicket(
        UUID authorityId, UUID operationId, UUID stepId, String inputDigest,
        ClusterId clusterId, GroupId groupId, NodeId issuerNodeId, UUID issuerIncarnation,
        long issuerSequence, AdminStepAction action, AdminStepVersions expectedVersions) {
    public AdminStepTicket {
        Objects.requireNonNull(authorityId, "authorityId");
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(stepId, "stepId");
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(issuerNodeId, "issuerNodeId");
        Objects.requireNonNull(issuerIncarnation, "issuerIncarnation");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(expectedVersions, "expectedVersions");
        CanonicalGovernanceEncoding.requireDigest(inputDigest);
        CanonicalGovernanceEncoding.identity(clusterId.value());
        CanonicalGovernanceEncoding.identity(groupId.value());
        CanonicalGovernanceEncoding.identity(issuerNodeId.value());
        if (issuerSequence < 1
                || (action == AdminStepAction.MEMBERSHIP)
                != (expectedVersions instanceof AdminStepVersions.Membership)) {
            throw new IllegalArgumentException("invalid governed ticket sequence or versions");
        }
    }

    /**
     * Creates a ticket only after its owner has reserved the supplied sequence.
     */
    public static AdminStepTicket issued(AdminStepIntent intent, long sequence) {
        return new AdminStepTicket(intent.authorityId(), intent.operationId(), intent.stepId(),
                intent.inputDigest(), intent.clusterId(), intent.groupId(), intent.issuerNodeId(),
                intent.issuerIncarnation(), sequence, intent.action(), intent.expectedVersions());
    }

    /**
     * Checks every immutable field against the original prepared input.
     */
    public boolean matches(AdminStepIntent intent) {
        return equals(issued(intent, issuerSequence));
    }
}
