package io.hyperraft.core.leadership;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;
import java.util.UUID;

/**
 * Binds one control election attempt to exact source and target Replica lifetimes.
 *
 * <p>A ticket carries no independent right to lead or write. The serial owners
 * must recheck term, stable membership, lifetime and retirement before use.
 */
public record TransferTicket(
        UUID operationId, ClusterId clusterId, GroupId groupId,
        NodeId sourceNodeId, ReplicaIncarnation sourceIncarnation,
        long sourceTerm, long sequence, NodeId targetNodeId,
        ReplicaIncarnation targetIncarnation, long configurationLogIndex,
        String configurationDigest, String inputDigest, TransferPurpose purpose,
        UUID recoveryAttemptId) {
    public TransferTicket {
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(sourceNodeId, "sourceNodeId");
        Objects.requireNonNull(sourceIncarnation, "sourceIncarnation");
        new TransferIntent(operationId, targetNodeId, targetIncarnation, inputDigest,
                purpose, recoveryAttemptId);
        if (!TransferIntent.digest(clusterId, groupId, targetNodeId, purpose).equals(inputDigest)) {
            throw new IllegalArgumentException("transfer input digest mismatch");
        }
        if (sourceTerm < 1 || sequence < 1 || configurationLogIndex < 0
                || configurationDigest == null || !configurationDigest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("invalid transfer ticket version");
        }
        boolean sameReplica = sourceNodeId.equals(targetNodeId)
                && sourceIncarnation.equals(targetIncarnation);
        if ((purpose == TransferPurpose.REVALIDATE_TERM) != sameReplica
                || sourceNodeId.equals(targetNodeId) && !sameReplica) {
            throw new IllegalArgumentException("transfer purpose and target disagree");
        }
    }

    /**
     * Returns the immutable caller intent used for preparation deduplication.
     */
    public TransferIntent intent() {
        return new TransferIntent(operationId, targetNodeId, targetIncarnation,
                inputDigest, purpose, recoveryAttemptId);
    }
}
