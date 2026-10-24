package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.rebalance.RebalanceObservation;
import io.hyperraft.control.rebalance.ReplicaObservation;
import io.hyperraft.core.governance.GovernanceObservation;
import io.hyperraft.core.governance.HostingState;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.MembershipDigest;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.transport.rpc.AdminNodeView;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Validates one sampled Group's Node facts against its current quorum-confirmed Leader.
 *
 * <p>Samples are not simultaneous. Baseline checks and the final owner admission
 * remain necessary. Match comes from this same Leader's replication observation.
 */
public record RebalanceSnapshot(Map<NodeId, GovernanceObservation> nodes,
                                 GovernanceObservation leader, AdminNodeView progress, long observedAt) {
    public RebalanceSnapshot {
        nodes = Map.copyOf(nodes);
        Objects.requireNonNull(leader);
        Objects.requireNonNull(progress);
        if (observedAt < 0 || leader.confirmation() == null
                || !(leader.membership().configuration() instanceof StableMembership)
                || !leader.equals(nodes.get(leader.nodeId()))
                || !progress.leader() || !progress.running()
                || progress.membershipChangeInProgress()
                || !progress.nodeId().equals(leader.nodeId())
                || progress.term() != leader.confirmation().term()
                || !MembershipDigest.of(progress.membership()).equals(MembershipDigest.of(leader.membership()))
                || progress.commitIndex() < leader.membership().configurationLogIndex()
                || !nodes.keySet().containsAll(leader.membership().configuration().participants())) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
        }
        for (var entry : nodes.entrySet()) {
            var node = entry.getValue();
            if (!node.nodeId().equals(entry.getKey()) || !node.groupId().equals(leader.groupId())
                    || !node.clusterId().equals(leader.clusterId()) || !node.authorityId().equals(leader.authorityId())) {
                throw new IllegalArgumentException("Group observation scope mismatch");
            }
        }
    }

    public RebalanceObservation actual() {
        var replicas = new HashMap<NodeId, ReplicaObservation>();
        nodes.forEach((id, value) -> {
            boolean hosted = value.hosting().state() == HostingState.HOSTED;
            long match = id.equals(leader.nodeId()) ? progress.commitIndex()
                    : progress.matchIndices().getOrDefault(id, -1L);
            boolean cleanup = hosted && !leader.membership().configuration().participants().contains(id)
                    && !value.cleanupPending() && !value.hostingBlocked();
            replicas.put(id, new ReplicaObservation(id,
                    !value.hostingBlocked() && !value.cleanupPending()
                            && (!hosted || value.replicaIncarnation() != null), hosted, match, cleanup));
        });
        return new RebalanceObservation(leader.groupId(), leader.membership(), leader.nodeId(),
                progress.commitIndex(), progress.term(), progress.appliedIndex(), false, replicas);
    }

    public PreparedRebalancePlan.GroupDependency dependency() {
        var configuration = leader.membership().configuration();
        return new PreparedRebalancePlan.GroupDependency(leader.groupId().value(),
                leader.membership().configurationLogIndex(), MembershipDigest.of(leader.membership()),
                configuration.voters().stream().map(NodeId::value).toList(),
                configuration.learners().stream().map(NodeId::value).toList(),
                nodes.values().stream().filter(node -> node.hosting().state() == HostingState.HOSTED)
                        .map(node -> node.nodeId().value()).toList(), leader.nodeId().value(), observedAt);
    }
}
