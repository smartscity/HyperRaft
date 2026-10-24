package io.hyperraft.control.leadership;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.transport.rpc.AdminCapabilities;
import io.hyperraft.transport.rpc.AdminReplicaState;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import io.hyperraft.transport.rpc.AdminTransferPayload;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Resolves routing hints into fresh quorum evidence within an attempt's read budget.
 *
 * <p>Each observation is read-only. A changed Leader causes another bounded
 * observation, never replay of Prepare, Start, or a recovery election.
 */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class LeadershipObserver {
    private static final Set<String> REQUIRED = Set.of("transfer-ticket-v1", "transfer-retirement-v1",
            "leadership-confirmation-v1", "leadership-revalidation-v1");
    private final LeadershipAdministration administration;
    private final LeadershipTransferLedger ledger;

    ConfirmedLeader leader(GroupId group, Collection<NodeId> hints, TransferTask task, boolean cleanup) {
        var candidates = new ArrayDeque<NodeId>();
        var queued = new HashSet<NodeId>();
        hints.forEach(node -> add(candidates, queued, node, false));
        administration.nodes().stream().sorted(java.util.Comparator.comparing(NodeId::value))
                .limit(256).forEach(node -> add(candidates, queued, node, false));
        TransferReason last = TransferReason.NO_QUORUM_EVIDENCE;
        while (!candidates.isEmpty()) {
            task.check(cleanup);
            task.budget().observe();
            NodeId node = candidates.removeFirst();
            try {
                var state = task.send(cleanup, () -> administration.state(
                        node, group, task.budget().rpcTimeout(cleanup)));
                if (state.leaderId() != null
                        && administration.nodes().contains(new NodeId(state.leaderId()))) {
                    add(candidates, queued, new NodeId(state.leaderId()), true);
                }
                if (state.role() != AdminReplicaState.Role.LEADER || !eligible(state)) {
                    continue;
                }
                requireCapabilities(node, group, task, cleanup);
                var confirmation = (AdminTransferPayload.Confirmed) task.send(cleanup,
                        () -> administration.request(node, group, new AdminTransferCommand.Confirm(
                                UUID.randomUUID(), 0, state.membership().configurationLogIndex(),
                                state.membership().configurationDigest(), task.budget().remaining(cleanup)),
                                task.budget().rpcTimeout(cleanup)));
                if (!confirmation.confirmation().incarnation().value().equals(state.incarnation())
                        || confirmation.confirmation().term() < state.term()) {
                    last = TransferReason.PRECONDITION_CHANGED;
                    continue;
                }
                return new ConfirmedLeader(state, confirmation.confirmation());
            } catch (TransferControlFailure unavailable) {
                if (unavailable.reason() == TransferReason.CONTROL_STOPPED
                        || unavailable.reason() == TransferReason.CANCELLED
                        || unavailable.reason() == TransferReason.DEADLINE_EXCEEDED
                        || unavailable.reason() == TransferReason.OBSERVATION_LIMIT) {
                    throw unavailable;
                }
                last = unavailable.reason();
            }
        }
        throw new TransferControlFailure(last);
    }

    AdminReplicaState target(NodeId node, GroupId group, TransferTask task, boolean cleanup) {
        task.budget().observe();
        var state = task.send(cleanup, () -> administration.state(
                node, group, task.budget().rpcTimeout(cleanup)));
        if (!eligible(state)) {
            throw new TransferControlFailure(TransferReason.PRECONDITION_CHANGED);
        }
        requireCapabilities(node, group, task, cleanup);
        return state;
    }

    void requireCapabilities(NodeId node, GroupId group, TransferTask task, boolean cleanup) {
        var capabilities = task.send(cleanup, () -> administration.capabilities(
                node, group, task.budget().rpcTimeout(cleanup)));
        if (REQUIRED.stream().anyMatch(feature ->
                capabilities.features().get(feature) != AdminCapabilities.Support.SUPPORTED)) {
            ledger.invalidateNode(task.operationId(), node);
            throw new TransferControlFailure(TransferReason.CAPABILITY_NOT_AVAILABLE);
        }
    }

    private static boolean eligible(AdminReplicaState state) {
        return state.lifecycle() == AdminReplicaState.Lifecycle.RUNNING
                && state.membership().kind().equals("STABLE") && state.membership().committed()
                && state.membership().voters().contains(state.nodeId())
                && state.replication().durability() == AdminReplicaState.Durability.SYNC_CONFIRMED;
    }

    private static void add(ArrayDeque<NodeId> candidates, Set<NodeId> queued, NodeId node, boolean first) {
        if (node == null) {
            return;
        }
        if (queued.contains(node)) {
            if (first && candidates.remove(node)) {
                candidates.addFirst(node);
            }
            return;
        }
        if (queued.size() >= 256) {
            if (!first || candidates.isEmpty()) {
                return;
            }
            queued.remove(candidates.removeLast());
        }
        queued.add(node);
        if (first) {
            candidates.addFirst(node);
        } else {
            candidates.addLast(node);
        }
    }

    record ConfirmedLeader(AdminReplicaState state, LeadershipConfirmation evidence) {
        NodeId node() {
            return evidence.leaderId();
        }
    }
}
