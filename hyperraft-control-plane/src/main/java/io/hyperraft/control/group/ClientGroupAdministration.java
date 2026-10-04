package io.hyperraft.control.group;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.client.admin.ControlClientFailure;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.rebalance.RebalanceClientAdministration;
import io.hyperraft.control.rebalance.RebalanceFailure;
import io.hyperraft.control.rebalance.RebalanceObservation;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminResponse;
import io.hyperraft.transport.rpc.AdminSnapshotView;
import io.hyperraft.transport.rpc.AdminStatus;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletionException;

/**
 * Adapts the existing bounded {@link ControlClient} to Group management.
 *
 * <p>It never retries a mutation after a timeout; the application layer
 * reobserves actual state and reports an indeterminate outcome if necessary.
 */
public final class ClientGroupAdministration implements GroupAdministration {
    private final ControlClient client;
    private final RebalanceClientAdministration observations;
    private final Duration timeout;

    public ClientGroupAdministration(ControlClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.observations = new RebalanceClientAdministration(client, timeout);
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout");
        }
    }

    @Override
    public RebalanceObservation observe(GroupId groupId) {
        try {
            return observations.observe(groupId);
        } catch (RebalanceFailure failure) {
            throw translate(failure);
        }
    }

    @Override
    public void changeMembership(GroupId groupId,
                                 AdminCommand.ChangeMembership change) {
        sendToLeader(groupId, change);
    }

    @Override
    public void transferLeadership(GroupId groupId, NodeId target) {
        sendToLeader(groupId, new AdminCommand.TransferLeadership(target));
    }

    @Override
    public SnapshotView snapshot(GroupId groupId) {
        return snapshot(sendToLeader(groupId, new AdminCommand.ObserveSnapshot()));
    }

    @Override
    public SnapshotView captureSnapshot(GroupId groupId) {
        return snapshot(sendToLeader(groupId, new AdminCommand.CaptureSnapshot()));
    }

    private AdminResponse sendToLeader(GroupId groupId, AdminCommand command) {
        NodeId leader = observe(groupId).leader();
        if (leader == null) {
            throw new ControlFailure(ControlFailure.Code.TARGET_UNAVAILABLE);
        }
        try {
            AdminResponse response = client.request(leader, groupId, command, timeout).join();
            if (response.status() != AdminStatus.SUCCESS) {
                throw new ControlFailure(switch (response.status()) {
                    case INVALID_REQUEST -> ControlFailure.Code.INVALID_REQUEST;
                    case UNKNOWN_GROUP -> ControlFailure.Code.NOT_FOUND;
                    case BACKPRESSURE -> ControlFailure.Code.BACKPRESSURE;
                    case NOT_LEADER -> ControlFailure.Code.NOT_LEADER;
                    case MEMBERSHIP_BUSY, CONFLICT, REPLICA_BUSY ->
                            ControlFailure.Code.OPERATION_CONFLICT;
                    case TIMEOUT -> ControlFailure.Code.TIMEOUT;
                    case TARGET_UNAVAILABLE, SERVER_STOPPED ->
                            ControlFailure.Code.TARGET_UNAVAILABLE;
                    case INTERNAL -> ControlFailure.Code.INTERNAL_ERROR;
                    case SUCCESS -> throw new AssertionError();
                });
            }
            return response;
        } catch (CompletionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof ControlClientFailure typed) {
                throw new ControlFailure(switch (typed.reason()) {
                    case UNKNOWN_NODE -> ControlFailure.Code.NOT_FOUND;
                    case BACKPRESSURE -> ControlFailure.Code.BACKPRESSURE;
                    case TIMEOUT, TRANSPORT -> ControlFailure.Code.INDETERMINATE;
                    case STOPPED -> ControlFailure.Code.TARGET_UNAVAILABLE;
                });
            }
            throw new ControlFailure(ControlFailure.Code.INDETERMINATE);
        }
    }

    private static SnapshotView snapshot(AdminResponse response) {
        AdminSnapshotView view = response.snapshotView();
        if (view == null) {
            throw new ControlFailure(ControlFailure.Code.INTERNAL_ERROR);
        }
        return new SnapshotView(view.present(), view.lastIncludedIndex(),
                view.lastIncludedTerm(), view.payloadBytes());
    }

    private static ControlFailure translate(RebalanceFailure failure) {
        return new ControlFailure(switch (failure.reason()) {
            case INVALID_TARGET, INVALID_ACTUAL_MEMBERSHIP -> ControlFailure.Code.NOT_FOUND;
            case BACKPRESSURE -> ControlFailure.Code.BACKPRESSURE;
            case NOT_LEADER, LEADERSHIP_CHANGED, TARGET_UNAVAILABLE,
                    REPLICA_BUSY -> ControlFailure.Code.TARGET_UNAVAILABLE;
            case MEMBERSHIP_CHANGE_IN_PROGRESS, MEMBERSHIP_CONFLICT,
                    TARGET_CHANGED -> ControlFailure.Code.OPERATION_CONFLICT;
            case TIMEOUT -> ControlFailure.Code.TIMEOUT;
            case SERVER_STOPPED -> ControlFailure.Code.STOPPED;
            case LEADERSHIP_TRANSFER_FAILED, REPLICA_CREATE_FAILED,
                    REPLICA_REMOVE_FAILED, INTERNAL_FAILURE ->
                    ControlFailure.Code.INTERNAL_ERROR;
        });
    }
}
