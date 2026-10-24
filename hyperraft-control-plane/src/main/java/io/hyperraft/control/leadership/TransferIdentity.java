package io.hyperraft.control.leadership;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferPurpose;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.Builder;

/**
 * Fixes one caller's prepared target independently of changing leadership observations.
 */
@Builder
public record TransferIdentity(UUID operationId, ClusterId clusterId, GroupId groupId,
                               NodeId target, String principalId, String prepareKeyHash,
                               String inputDigest, String submittedAt, UUID processIncarnation,
                               UUID parentOperationId) {
    public TransferIdentity {
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(clusterId);
        Objects.requireNonNull(groupId);
        Objects.requireNonNull(target);
        Objects.requireNonNull(processIncarnation);
        Instant.parse(submittedAt);
        if (principalId == null || principalId.isBlank() || principalId.length() > 256
                || prepareKeyHash == null || !prepareKeyHash.matches("[0-9a-f]{64}")
                || !TransferIntent.digest(clusterId, groupId, target, TransferPurpose.TRANSFER)
                .equals(inputDigest)) {
            throw new IllegalArgumentException("invalid transfer identity");
        }
    }
}
