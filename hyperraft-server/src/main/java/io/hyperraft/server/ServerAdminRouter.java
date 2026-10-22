package io.hyperraft.server;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminNodeView;
import io.hyperraft.transport.rpc.AdminRequest;
import io.hyperraft.transport.rpc.AdminResponse;
import io.hyperraft.transport.rpc.AdminSnapshotView;
import io.hyperraft.transport.rpc.AdminStatus;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CompletionException;

/**
 * Adapts typed control commands to the Server and Replica owners.
 *
 * <p>The bounded Admin worker invokes this router. Raft operations return
 * their own asynchronous completion; no worker waits on a protocol future.
 * Replies describe the observed effect, but callers must reobserve after an
 * ambiguous timeout or transport loss.
 */
public final class ServerAdminRouter {
    private final HyperRaftServer server;

    public ServerAdminRouter(HyperRaftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    public CompletionStage<AdminResponse> handle(AdminRequest request) {
        if (!server.config().clusterId().equals(request.clusterId())) {
            return CompletableFuture.completedFuture(AdminResponse.failure(
                    request.requestId(), AdminStatus.INVALID_REQUEST, null));
        }
        try {
            return dispatch(request).exceptionally(failure ->
                    failed(request, unwrap(failure)));
        } catch (RuntimeException failure) {
            return CompletableFuture.completedFuture(failed(request, failure));
        }
    }

    private CompletionStage<AdminResponse> dispatch(AdminRequest request) {
        AdminCommand command = request.command();
        if (command instanceof io.hyperraft.transport.rpc.AdminGovernanceCommand governance) {
            return ServerGovernanceAdapter.dispatch(server, request.groupId(), governance)
                    .thenApply(payload -> AdminResponse.observed(request.requestId(), payload));
        }
        if (command instanceof AdminCommand.Capabilities) {
            return CompletableFuture.completedFuture(AdminResponse.observed(request.requestId(),
                    new io.hyperraft.transport.rpc.AdminCapabilities(1,
                            server.config().node().nodeId().value(), Map.of(
                                    "replica-state-v1", io.hyperraft.transport.rpc.AdminCapabilities.Support.SUPPORTED,
                                    "transfer-ticket-v1", io.hyperraft.transport.rpc.AdminCapabilities.Support.SUPPORTED,
                                    "transfer-retirement-v1", io.hyperraft.transport.rpc.AdminCapabilities.Support.SUPPORTED,
                                    "leadership-confirmation-v1", io.hyperraft.transport.rpc.AdminCapabilities.Support.SUPPORTED,
                                    "leadership-revalidation-v1", io.hyperraft.transport.rpc.AdminCapabilities.Support.SUPPORTED,
                                    "governed-admin-step-v1", governanceSupport(),
                                    "hosting-version-v2", governanceSupport()))));
        }
        if (command instanceof AdminCommand.Observe) {
            return CompletableFuture.completedFuture(new AdminResponse(request.requestId(),
                    AdminStatus.SUCCESS, null, observe(request), null));
        }
        if (command instanceof AdminCommand.EnsureReplica ensure) {
            server.ensureReplica(request.groupId(), ensure.seed());
            return success(request);
        }
        if (command instanceof AdminCommand.DestroyReplica destroy) {
            server.destroyReplica(request.groupId(), destroy.removal());
            return success(request);
        }
        if (!server.replicas().containsKey(request.groupId())) {
            return CompletableFuture.completedFuture(AdminResponse.failure(
                    request.requestId(), AdminStatus.UNKNOWN_GROUP, null));
        }
        if (command instanceof AdminCommand.ObserveReplicaState) {
            var sample = server.replicas().get(request.groupId()).stateSample();
            return CompletableFuture.completedFuture(sample == null
                    ? AdminResponse.failure(request.requestId(), AdminStatus.TARGET_UNAVAILABLE, null)
                    : AdminResponse.observed(request.requestId(), sample));
        }
        if (command instanceof io.hyperraft.transport.rpc.AdminTransferCommand transfer) {
            return ServerTransferAdapter.dispatch(server.replica(request.groupId()).transfers(), transfer)
                    .thenApply(payload -> AdminResponse.observed(request.requestId(), payload));
        }
        if (command instanceof AdminCommand.ChangeMembership change) {
            return change(request, change).thenApply(ignored ->
                    AdminResponse.success(request.requestId()));
        }
        if (command instanceof AdminCommand.TransferLeadership transfer) {
            return server.transferLeadership(request.groupId(), transfer.target())
                    .thenApply(ignored -> AdminResponse.success(request.requestId()));
        }
        if (command instanceof AdminCommand.CaptureSnapshot) {
            return server.captureSnapshot(request.groupId()).thenApply(descriptor ->
                    new AdminResponse(request.requestId(), AdminStatus.SUCCESS,
                            null, null, null, snapshot(descriptor)));
        }
        if (command instanceof AdminCommand.ObserveSnapshot) {
            AdminSnapshotView latest = server.latestSnapshot(request.groupId())
                    .map(ServerAdminRouter::snapshot).orElseGet(AdminSnapshotView::absent);
            return CompletableFuture.completedFuture(new AdminResponse(
                    request.requestId(), AdminStatus.SUCCESS,
                    null, null, null, latest));
        }
        if (command instanceof AdminCommand.ConfirmRemoval confirm) {
            return server.confirmRemoval(request.groupId(), confirm.removedNode(),
                            Duration.ofNanos(confirm.timeoutNanos()))
                    .thenApply(removal -> new AdminResponse(request.requestId(),
                            AdminStatus.SUCCESS, null, null, removal));
        }
        throw new IllegalArgumentException("unknown Admin command");
    }

    private io.hyperraft.transport.rpc.AdminCapabilities.Support governanceSupport() {
        return server.config().governance() == null
                ? io.hyperraft.transport.rpc.AdminCapabilities.Support.UNSUPPORTED
                : io.hyperraft.transport.rpc.AdminCapabilities.Support.SUPPORTED;
    }

    private CompletionStage<?> change(AdminRequest request,
                                      AdminCommand.ChangeMembership change) {
        return switch (change.action()) {
            case ADD_LEARNER -> server.addLearner(request.groupId(), change.target());
            case REMOVE_LEARNER -> server.removeLearner(request.groupId(), change.target());
            case PROMOTE_LEARNER -> server.promoteLearner(request.groupId(), change.target());
            case ADD_VOTER -> server.addVoter(request.groupId(), change.target());
            case REMOVE_VOTER -> server.removeVoter(request.groupId(), change.target());
            case REPLACE_VOTER -> server.replaceVoter(request.groupId(), change.source(),
                    change.target(), change.retainSourceAsLearner());
        };
    }

    private AdminNodeView observe(AdminRequest request) {
        NodeId local = server.config().node().nodeId();
        ReplicaRuntime replica = server.replicas().get(request.groupId());
        if (replica == null) {
            return AdminNodeView.unhosted(local);
        }
        var view = replica.view();
        var membership = replica.queryMembership();
        Map<NodeId, Long> progress = new HashMap<>();
        if (view.role() == ReplicaRole.LEADER) {
            for (NodeId peer : membership.configuration().participants()) {
                if (!peer.equals(local)) {
                    var state = replica.progress(peer);
                    progress.put(peer, state == null ? -1 : state.matchIndex());
                }
            }
        }
        return new AdminNodeView(local, true, view.running(), membership,
                view.role() == ReplicaRole.LEADER, view.leaderId(),
                view.currentTerm(), view.commitIndex(),
                server.applyView(request.groupId()).appliedIndex(),
                replica.membershipView().operation() != null, progress);
    }

    private static CompletionStage<AdminResponse> success(AdminRequest request) {
        return CompletableFuture.completedFuture(AdminResponse.success(request.requestId()));
    }

    private static AdminSnapshotView snapshot(
            io.hyperraft.storage.snapshot.SnapshotDescriptor descriptor) {
        return new AdminSnapshotView(true,
                descriptor.snapshot().lastIncludedIndex(),
                descriptor.snapshot().lastIncludedTerm(), descriptor.payloadLength());
    }

    private static AdminResponse failed(AdminRequest request, Throwable failure) {
        AdminStatus status;
        if (failure instanceof io.hyperraft.runtime.replica.transfer.TransferFailure transfer) {
            return AdminResponse.rejected(request.requestId(), AdminStatus.CONFLICT,
                    io.hyperraft.transport.rpc.AdminReason.valueOf(transfer.reason().name()));
        } else if (failure instanceof io.hyperraft.core.governance.AdminStepFailure step) {
            return AdminResponse.rejected(request.requestId(), AdminStatus.CONFLICT,
                    io.hyperraft.transport.rpc.AdminReason.valueOf(step.reason().name()));
        } else if (failure instanceof io.hyperraft.storage.file.HostingCatalogFailure catalog) {
            var reason = switch (catalog.reason()) {
                case PRECONDITION_CHANGED -> io.hyperraft.transport.rpc.AdminReason.PRECONDITION_CHANGED;
                case AUTHORITY_MISMATCH -> io.hyperraft.transport.rpc.AdminReason.AUTHORITY_MISMATCH;
                case GOVERNANCE_NOT_ENABLED -> io.hyperraft.transport.rpc.AdminReason.CAPABILITY_NOT_AVAILABLE;
                case STORAGE_UNAVAILABLE -> io.hyperraft.transport.rpc.AdminReason.STORAGE_UNAVAILABLE;
                case CAPACITY_EXCEEDED -> io.hyperraft.transport.rpc.AdminReason.BACKPRESSURE;
            };
            return AdminResponse.rejected(request.requestId(), AdminStatus.CONFLICT, reason);
        } else if (failure instanceof RuntimeFailure typed) {
            status = switch (typed.reason()) {
                case NOT_LEADER, LEADERSHIP_CHANGED -> AdminStatus.NOT_LEADER;
                case BACKPRESSURE -> AdminStatus.BACKPRESSURE;
                case SERVER_STOPPED -> AdminStatus.SERVER_STOPPED;
                case TIMEOUT -> AdminStatus.TIMEOUT;
                case MEMBERSHIP_CHANGE_IN_PROGRESS,
                        LEADERSHIP_TRANSFER_IN_PROGRESS -> AdminStatus.MEMBERSHIP_BUSY;
                case TARGET_NOT_CAUGHT_UP -> AdminStatus.TARGET_UNAVAILABLE;
                case NOT_MEMBER, NOT_LEARNER, NOT_VOTER, INVALID_MEMBERSHIP,
                        INSUFFICIENT_VOTERS, LEADERSHIP_TRANSFER_REQUIRED,
                        INVALID_TRANSFER_TARGET -> AdminStatus.CONFLICT;
                case APPLY_FAILED -> AdminStatus.INTERNAL;
            };
        } else if (failure instanceof ReplicaLifecycleFailure) {
            status = AdminStatus.REPLICA_BUSY;
        } else if (failure instanceof IllegalArgumentException) {
            status = AdminStatus.INVALID_REQUEST;
        } else if (failure instanceof IllegalStateException) {
            status = AdminStatus.CONFLICT;
        } else {
            status = AdminStatus.INTERNAL;
        }
        return AdminResponse.failure(request.requestId(), status, null);
    }

    private static Throwable unwrap(Throwable failure) {
        Throwable current = failure;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
