package io.hyperraft.control.rebalance;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.concurrent.CompletionStage;

/**
 * Administration boundary for observed Raft state and safe existing operations.
 *
 * <p>Implementations obtain each observation from the actual Membership,
 * Replica Lifecycle, current Leader, and Leader replication progress owners.
 * They must never manufacture placement choices or infer success from an
 * ambiguous command response. Calls run on shared Rebalance workers; each
 * returned stage completes when its owning subsystem accepts and finishes the
 * requested effect, or fails with typed semantics.
 */
public interface RebalanceAdministration {
    RebalanceObservation observe(GroupId groupId);

    CompletionStage<Void> ensureReplica(GroupId groupId, NodeId nodeId);

    CompletionStage<Void> addLearner(GroupId groupId, NodeId nodeId);

    CompletionStage<Void> addVoter(GroupId groupId, NodeId nodeId);

    CompletionStage<Void> replaceVoter(GroupId groupId, NodeId source,
                                       NodeId target, boolean retainSourceAsLearner);

    CompletionStage<Void> removeVoter(GroupId groupId, NodeId nodeId);

    CompletionStage<Void> transferLeadership(GroupId groupId, NodeId nodeId);

    CompletionStage<Void> removeLearner(GroupId groupId, NodeId nodeId);

    CompletionStage<Void> destroyReplica(GroupId groupId, NodeId nodeId);
}
