package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.GovernanceObservation;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCapabilities;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminGovernanceCommand;
import io.hyperraft.transport.rpc.AdminGovernancePayload;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.UUID;

/**
 * Collects nonce-bound actual state without treating a hint, lag or stale cache as proof.
 *
 * <p>Only reads may be repeated by an explicitly bounded caller. This owner never
 * sends Prepare, Start, Retire or leadership recovery requests.
 */
public final class RebalanceObserver {
    private final ClusterId cluster;
    private final UUID authority;
    private final GovernedAdministration administration;

    public RebalanceObserver(ClusterId cluster, UUID authority, GovernedAdministration administration) {
        this.cluster = Objects.requireNonNull(cluster);
        this.authority = Objects.requireNonNull(authority);
        this.administration = Objects.requireNonNull(administration);
    }

    public RebalanceSnapshot group(GroupId group, RebalanceReadBudget budget) {
        budget.observe();
        return sample(group, budget);
    }

    RebalanceSnapshot sample(GroupId group, RebalanceReadBudget budget) {
        var nodes = new LinkedHashMap<NodeId, GovernanceObservation>();
        for (var id : administration.nodes().stream().sorted(Comparator.comparing(NodeId::value)).toList()) {
            nodes.put(id, node(id, group, budget));
        }
        var leaders = nodes.values().stream().filter(node -> node.confirmation() != null).toList();
        if (leaders.size() != 1) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
        }
        var leader = leaders.getFirst();
        var progress = administration.observe(leader.nodeId(), group, budget.rpcTimeout());
        return new RebalanceSnapshot(nodes, leader, progress, System.currentTimeMillis());
    }

    public GovernanceObservation node(NodeId node, GroupId group, RebalanceReadBudget budget) {
        UUID nonce = UUID.randomUUID();
        var timeout = budget.rpcTimeout();
        io.hyperraft.transport.rpc.AdminPayload payload;
        try {
            payload = administration.request(node, group,
                    new AdminGovernanceCommand.Observe(nonce, timeout.toNanos()), timeout);
        } catch (GovernedRpcFailure rejected) {
            // Observe shares the Leader's sole quorum probe. Contention is missing
            // read evidence, not a failed mutation. Only the existing caller budget
            // may repeat this read; never reinterpret other owner rejections here.
            if (rejected.status() == io.hyperraft.transport.rpc.AdminStatus.CONFLICT
                    && rejected.reason() == io.hyperraft.transport.rpc.AdminReason.OPERATION_CONFLICT) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
            }
            throw rejected;
        }
        if (!(payload instanceof AdminGovernancePayload.Observed observed)) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.CAPABILITY_NOT_AVAILABLE);
        }
        var value = observed.observation();
        if (!value.nonce().equals(nonce) || !value.nodeId().equals(node) || !value.groupId().equals(group)
                || !value.clusterId().equals(cluster) || !value.authorityId().equals(authority)) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
        }
        return value;
    }

    /**
     * Finds a current quorum proof even when an old owner is unreachable.
     *
     * <p>This targeted recovery read does not claim a complete inventory scan.
     */
    GovernanceObservation leader(GroupId group, RebalanceReadBudget budget) {
        for (var node : administration.nodes().stream().sorted(Comparator.comparing(NodeId::value)).toList()) {
            try {
                var actual = node(node, group, budget);
                if (actual.confirmation() != null
                        && actual.membership().configuration() instanceof io.hyperraft.core.membership.model.StableMembership) {
                    return actual;
                }
            } catch (GovernedRpcFailure unavailable) {
                // Every failed RPC still consumes the same finite deadline.
            } catch (RebalancePlanFailure failure) {
                if (failure.reason() != RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE) {
                    throw failure;
                }
            }
        }
        throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
    }

    public void capabilities(GroupId group, RebalanceReadBudget budget) {
        for (var node : administration.nodes()) {
            var payload = administration.request(node, group, new AdminCommand.Capabilities(), budget.rpcTimeout());
            if (!(payload instanceof AdminCapabilities capabilities) || !capabilities.nodeId().equals(node.value())
                    || capabilities.features().get("governed-admin-step-v1") != AdminCapabilities.Support.SUPPORTED
                    || capabilities.features().get("hosting-version-v2") != AdminCapabilities.Support.SUPPORTED) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.CAPABILITY_NOT_AVAILABLE);
            }
        }
    }
}
