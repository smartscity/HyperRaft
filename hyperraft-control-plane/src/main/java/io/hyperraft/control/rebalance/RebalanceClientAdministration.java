package io.hyperraft.control.rebalance;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.client.admin.ControlClientFailure;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminNodeView;
import io.hyperraft.transport.rpc.AdminResponse;
import io.hyperraft.transport.rpc.AdminStatus;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;

/**
 * Routes Rebalance actions to owning Servers through a shared Control Client.
 *
 * <p>Every observation queries the full configured Node inventory. Unknown
 * availability fails closed, especially before declaring placement convergence
 * or deleting a former Replica. Mutations are sent only to the observed Leader;
 * a stale Leader, timeout, or ambiguous reply returns to reconciliation.
 */
public final class RebalanceClientAdministration implements RebalanceAdministration {
    private final ControlClient client;
    private final Duration timeout;

    public RebalanceClientAdministration(ControlClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout");
        }
    }

    @Override
    public RebalanceObservation observe(GroupId groupId) {
        Map<NodeId, CompletableFuture<AdminResponse>> calls = new HashMap<>();
        client.nodes().forEach(node -> calls.put(node,
                client.request(node, groupId, new AdminCommand.Observe(), timeout)));
        try {
            CompletableFuture.allOf(calls.values().toArray(CompletableFuture[]::new)).join();
            Map<NodeId, AdminNodeView> views = new HashMap<>();
            calls.forEach((node, call) -> {
                AdminResponse response = checked(call.join());
                if (response.nodeView() == null
                        || !response.nodeView().nodeId().equals(node)) {
                    throw new RebalanceFailure(RebalanceFailure.Reason.INVALID_ACTUAL_MEMBERSHIP);
                }
                views.put(node, response.nodeView());
            });
            AdminNodeView leader = views.values().stream().filter(AdminNodeView::leader)
                    .findFirst().orElse(null);
            if (views.values().stream().filter(AdminNodeView::leader).count() > 1) {
                throw new RebalanceFailure(RebalanceFailure.Reason.LEADERSHIP_CHANGED);
            }
            AdminNodeView reference = leader == null
                    ? views.values().stream().filter(AdminNodeView::hosted)
                            .findFirst().orElse(null) : leader;
            if (reference == null) {
                throw new RebalanceFailure(RebalanceFailure.Reason.INVALID_ACTUAL_MEMBERSHIP);
            }
            long commit = leader == null ? reference.commitIndex() : leader.commitIndex();
            Map<NodeId, ReplicaObservation> replicas = new HashMap<>();
            views.forEach((node, view) -> {
                long match = leader == null ? -1 : node.equals(leader.nodeId())
                        ? commit : leader.matchIndices().getOrDefault(node, -1L);
                boolean cleanup = leader != null && view.hosted()
                        && leader.membership().configuration() instanceof StableMembership
                        && !leader.membership().configuration().participants().contains(node)
                        && !leader.membershipChangeInProgress()
                        && leader.membership().configurationLogIndex() <= commit;
                replicas.put(node, new ReplicaObservation(node,
                        !view.hosted() || view.running(),
                        view.hosted(), match, cleanup));
            });
            return new RebalanceObservation(groupId, reference.membership(),
                    leader == null ? null : leader.nodeId(), commit,
                    reference.term(), reference.appliedIndex(),
                    reference.membershipChangeInProgress(), replicas);
        } catch (CompletionException failure) {
            throw translate(failure.getCause());
        }
    }

    @Override
    public CompletionStage<Void> ensureReplica(GroupId groupId, NodeId nodeId) {
        RebalanceObservation actual = observe(groupId);
        if (!(actual.membership().configuration() instanceof StableMembership stable)) {
            return CompletableFuture.failedFuture(new RebalanceFailure(
                    RebalanceFailure.Reason.MEMBERSHIP_CHANGE_IN_PROGRESS));
        }
        GroupMembershipConfig current = stable.members();
        var learners = new HashSet<>(current.learners());
        learners.add(nodeId);
        return send(nodeId, groupId, new AdminCommand.EnsureReplica(
                new GroupMembershipConfig(current.voters(), learners)),
                RebalanceFailure.Reason.REPLICA_CREATE_FAILED);
    }

    @Override
    public CompletionStage<Void> addLearner(GroupId groupId, NodeId nodeId) {
        return change(groupId, AdminCommand.ChangeMembership.Action.ADD_LEARNER,
                nodeId, null, false);
    }

    @Override
    public CompletionStage<Void> addVoter(GroupId groupId, NodeId nodeId) {
        return change(groupId, AdminCommand.ChangeMembership.Action.ADD_VOTER,
                nodeId, null, false);
    }

    @Override
    public CompletionStage<Void> replaceVoter(GroupId groupId, NodeId source,
                                              NodeId target, boolean retainSourceAsLearner) {
        return change(groupId, AdminCommand.ChangeMembership.Action.REPLACE_VOTER,
                target, source, retainSourceAsLearner);
    }

    @Override
    public CompletionStage<Void> removeVoter(GroupId groupId, NodeId nodeId) {
        return change(groupId, AdminCommand.ChangeMembership.Action.REMOVE_VOTER,
                nodeId, null, false);
    }

    @Override
    public CompletionStage<Void> transferLeadership(GroupId groupId, NodeId nodeId) {
        return leaderCommand(groupId, new AdminCommand.TransferLeadership(nodeId));
    }

    @Override
    public CompletionStage<Void> removeLearner(GroupId groupId, NodeId nodeId) {
        return change(groupId, AdminCommand.ChangeMembership.Action.REMOVE_LEARNER,
                nodeId, null, false);
    }

    @Override
    public CompletionStage<Void> destroyReplica(GroupId groupId, NodeId nodeId) {
        RebalanceObservation actual = observe(groupId);
        if (!actual.require(nodeId).cleanupSafe() || actual.leader() == null) {
            return CompletableFuture.failedFuture(new RebalanceFailure(
                    RebalanceFailure.Reason.REPLICA_REMOVE_FAILED));
        }
        return request(actual.leader(), groupId,
                new AdminCommand.ConfirmRemoval(nodeId, timeout.toNanos()),
                RebalanceFailure.Reason.REPLICA_REMOVE_FAILED)
                .thenCompose(confirmed -> {
                    if (confirmed.removal() == null) {
                        return CompletableFuture.failedFuture(new RebalanceFailure(
                                RebalanceFailure.Reason.REPLICA_REMOVE_FAILED));
                    }
                    return send(nodeId, groupId,
                            new AdminCommand.DestroyReplica(confirmed.removal()),
                            RebalanceFailure.Reason.REPLICA_REMOVE_FAILED);
                });
    }

    private CompletionStage<Void> change(GroupId groupId,
                                         AdminCommand.ChangeMembership.Action action,
                                         NodeId target, NodeId source, boolean retain) {
        return leaderCommand(groupId,
                new AdminCommand.ChangeMembership(action, target, source, retain));
    }

    private CompletionStage<Void> leaderCommand(GroupId groupId, AdminCommand command) {
        NodeId leader = observe(groupId).leader();
        if (leader == null) {
            return CompletableFuture.failedFuture(new RebalanceFailure(
                    RebalanceFailure.Reason.NOT_LEADER));
        }
        return send(leader, groupId, command,
                RebalanceFailure.Reason.MEMBERSHIP_CONFLICT);
    }

    private CompletionStage<Void> send(NodeId node, GroupId group,
                                       AdminCommand command, RebalanceFailure.Reason failure) {
        return request(node, group, command, failure).thenApply(ignored -> null);
    }

    private CompletionStage<AdminResponse> request(NodeId node, GroupId group,
            AdminCommand command, RebalanceFailure.Reason defaultFailure) {
        return client.request(node, group, command, timeout)
                .handle((response, failure) -> {
                    if (failure != null) {
                        throw translate(failure);
                    }
                    return checked(response, defaultFailure);
                });
    }

    private static AdminResponse checked(AdminResponse response) {
        return checked(response, RebalanceFailure.Reason.TARGET_UNAVAILABLE);
    }

    private static AdminResponse checked(AdminResponse response,
                                         RebalanceFailure.Reason fallback) {
        if (response.status() == AdminStatus.SUCCESS) {
            return response;
        }
        RebalanceFailure.Reason reason = switch (response.status()) {
            case NOT_LEADER -> RebalanceFailure.Reason.NOT_LEADER;
            case BACKPRESSURE -> RebalanceFailure.Reason.BACKPRESSURE;
            case MEMBERSHIP_BUSY -> RebalanceFailure.Reason.MEMBERSHIP_CHANGE_IN_PROGRESS;
            case TARGET_UNAVAILABLE -> RebalanceFailure.Reason.TARGET_UNAVAILABLE;
            case TIMEOUT -> RebalanceFailure.Reason.TIMEOUT;
            case SERVER_STOPPED -> RebalanceFailure.Reason.SERVER_STOPPED;
            case REPLICA_BUSY -> RebalanceFailure.Reason.REPLICA_BUSY;
            case SUCCESS -> throw new AssertionError();
            default -> fallback;
        };
        throw new RebalanceFailure(reason);
    }

    private static RebalanceFailure translate(Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof RebalanceFailure typed) {
            return typed;
        }
        if (cause instanceof ControlClientFailure typed) {
            return new RebalanceFailure(switch (typed.reason()) {
                case UNKNOWN_NODE -> RebalanceFailure.Reason.INVALID_TARGET;
                case BACKPRESSURE -> RebalanceFailure.Reason.BACKPRESSURE;
                case TIMEOUT, TRANSPORT -> RebalanceFailure.Reason.TIMEOUT;
                case STOPPED -> RebalanceFailure.Reason.SERVER_STOPPED;
            });
        }
        return new RebalanceFailure(RebalanceFailure.Reason.INTERNAL_FAILURE);
    }
}
