package io.hyperraft.control.leadership;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCapabilities;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminPayload;
import io.hyperraft.transport.rpc.AdminReplicaState;
import io.hyperraft.transport.rpc.AdminResponse;
import io.hyperraft.transport.rpc.AdminStatus;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Sends each semantic request once over the existing correlated Control client.
 *
 * <p>Only a bounded Control worker may wait here. A timeout, interruption or
 * malformed reply cannot certify that a mutation was never received.
 */
public final class ClientLeadershipAdministration implements LeadershipAdministration {
    private final ClusterId cluster;
    private final ControlClient client;

    public ClientLeadershipAdministration(ClusterId cluster, ControlClient client) {
        this.cluster = Objects.requireNonNull(cluster);
        this.client = Objects.requireNonNull(client);
    }

    @Override
    public Set<NodeId> nodes() {
        return client.nodes();
    }

    @Override
    public AdminReplicaState state(NodeId node, GroupId group, Duration timeout) {
        AdminPayload payload = call(node, group, new AdminCommand.ObserveReplicaState(null), timeout);
        if (!(payload instanceof AdminReplicaState state)
                || !state.clusterId().equals(cluster.value()) || !state.groupId().equals(group.value())
                || !state.nodeId().equals(node.value()) || state.sourceAgeMillis() >= 30_000) {
            throw new TransferControlFailure(TransferReason.TARGET_UNAVAILABLE);
        }
        return state;
    }

    @Override
    public AdminCapabilities capabilities(NodeId node, GroupId group, Duration timeout) {
        AdminPayload payload = call(node, group, new AdminCommand.Capabilities(), timeout);
        if (!(payload instanceof AdminCapabilities capabilities) || !capabilities.nodeId().equals(node.value())) {
            throw new TransferControlFailure(TransferReason.CAPABILITY_NOT_AVAILABLE);
        }
        return capabilities;
    }

    @Override
    public AdminPayload request(NodeId node, GroupId group, AdminTransferCommand command, Duration timeout) {
        AdminPayload payload = call(node, group, command, timeout);
        TransferResponseVerifier.verify(cluster, group, node, command, payload);
        return payload;
    }

    private AdminPayload call(NodeId node, GroupId group, AdminCommand command, Duration timeout) {
        if (timeout.isNegative() || timeout.isZero()) {
            throw new TransferControlFailure(TransferReason.DEADLINE_EXCEEDED);
        }
        Duration bounded = timeout.compareTo(Duration.ofSeconds(3)) > 0 ? Duration.ofSeconds(3) : timeout;
        try {
            AdminResponse response = client.request(node, group, command, bounded)
                    .get(bounded.toNanos(), TimeUnit.NANOSECONDS);
            if (response.status() != AdminStatus.SUCCESS) {
                if (response.reason() != null) {
                    throw new TransferControlFailure(TransferReason.valueOf(response.reason().name()));
                }
                throw new TransferControlFailure(switch (response.status()) {
                    case BACKPRESSURE -> TransferReason.BACKPRESSURE;
                    case INVALID_REQUEST, UNKNOWN_GROUP -> TransferReason.CAPABILITY_NOT_AVAILABLE;
                    case NOT_LEADER, MEMBERSHIP_BUSY, REPLICA_BUSY, CONFLICT -> TransferReason.PRECONDITION_CHANGED;
                    case TARGET_UNAVAILABLE, SERVER_STOPPED -> TransferReason.TARGET_UNAVAILABLE;
                    default -> TransferReason.UNKNOWN_OUTCOME;
                });
            }
            return response.payload();
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new TransferControlFailure(TransferReason.CONTROL_STOPPED);
        } catch (ExecutionException | TimeoutException unknown) {
            throw new TransferControlFailure(TransferReason.UNKNOWN_OUTCOME);
        }
    }
}
