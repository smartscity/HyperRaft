package io.hyperraft.core.governance;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;
import java.util.UUID;

/**
 * Binds preparation to one authority, operation, step, owner and immutable input.
 *
 * <p>Preparing this value does not execute an action. The actual owner returns a
 * sequence-bearing ticket, which must be durably recorded before a single Start.
 * Authority identifies the configured Control store and is not a credential.
 */
public record AdminStepIntent(
        UUID authorityId, UUID operationId, UUID stepId, ClusterId clusterId,
        GroupId groupId, NodeId issuerNodeId, UUID issuerIncarnation,
        AdminStepVersions expectedVersions, AdminStepInput actionInput) {
    public AdminStepIntent {
        Objects.requireNonNull(authorityId, "authorityId");
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(stepId, "stepId");
        Objects.requireNonNull(issuerIncarnation, "issuerIncarnation");
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(issuerNodeId, "issuerNodeId");
        Objects.requireNonNull(expectedVersions, "expectedVersions");
        Objects.requireNonNull(actionInput, "actionInput");
        CanonicalGovernanceEncoding.identity(clusterId.value());
        CanonicalGovernanceEncoding.identity(groupId.value());
        CanonicalGovernanceEncoding.identity(issuerNodeId.value());
        if (actionInput instanceof AdminStepInput.Membership change) {
            if (!(expectedVersions instanceof AdminStepVersions.Membership version)
                    || change.needsReceiver() != (version.targetIncarnation() != null)) {
                throw new IllegalArgumentException("membership receiver evidence mismatch");
            }
        } else {
            if (!(expectedVersions instanceof AdminStepVersions.Hosting)) {
                throw new IllegalArgumentException("hosting action requires catalog versions");
            }
            if (actionInput instanceof AdminStepInput.Destroy destroy
                    && (!destroy.removal().groupId().equals(groupId)
                    || !destroy.removal().removedNode().equals(issuerNodeId)
                    || !destroy.confirmation().clusterId().equals(clusterId))) {
                throw new IllegalArgumentException("removal scope mismatch");
            }
        }
    }

    /**
     * Computes the exact digest that the receiving owner independently verifies.
     */
    public String inputDigest() {
        return CanonicalGovernanceEncoding.digest("hyperraft-admin-step-v1", AdminStepCanonical.value(this));
    }

    public AdminStepAction action() {
        return actionInput.action();
    }
}
