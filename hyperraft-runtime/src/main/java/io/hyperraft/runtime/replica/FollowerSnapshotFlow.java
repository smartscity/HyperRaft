package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.protocol.InstallSnapshotChunk;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.core.protocol.InstallSnapshotResult.Status;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.observability.metric.SnapshotObservation;
import io.hyperraft.observability.metric.SnapshotObservation.Failure;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.snapshot.IncomingSnapshot;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotFailure;
import io.hyperraft.storage.snapshot.SnapshotReader;
import io.hyperraft.storage.snapshot.SnapshotStorage;

import java.io.InputStream;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Receives ordered chunks, publishes a verified Snapshot, then activates state.
 *
 * <p>All protocol/session mutations occur on the Replica owner. File work is
 * submitted to the shared storage executor; StateMachine installation uses
 * the Group's State stripe. Success is sent only after both complete.
 */
final class FollowerSnapshotFlow {
    private final GroupId groupId;
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final ReplicaPeerChannel peers;
    private final RoleTransitionFlow transitions;
    private final ApplyCoordinator apply;
    private final SnapshotStorage snapshots;
    private final SnapshotStateMachine machine;
    private final MembershipLog membership;
    private final SnapshotObservation observation;
    private SnapshotInstallSession session;

    FollowerSnapshotFlow(GroupId groupId, ReplicaElection election,
                         ReplicaStorage storage, ReplicaPeerChannel peers,
                         RoleTransitionFlow transitions, ApplyCoordinator apply,
                         SnapshotStorage snapshots, SnapshotStateMachine machine,
                         MembershipLog membership, SnapshotObservation observation) {
        this.groupId = groupId;
        this.election = election;
        this.storage = storage;
        this.peers = peers;
        this.transitions = transitions;
        this.apply = apply;
        this.snapshots = snapshots;
        this.machine = machine;
        this.membership = membership;
        this.observation = observation;
    }

    void onChunk(PeerRequest<InstallSnapshotChunk> request) {
        InstallSnapshotChunk chunk = request.payload();
        if (!request.source().equals(chunk.leaderId())
                || !groupId.equals(chunk.snapshot().groupId())) {
            return;
        }
        if (chunk.term() < election.currentTerm() || machine == null || snapshots == null
                || (chunk.membership() == null
                        && membership.current().configurationLogIndex() > 0)) {
            reply(request, Status.REJECTED, 0, 0);
        } else if (chunk.term() > election.currentTerm()) {
            transitions.higherTerm(chunk.term(), () -> accept(request));
        } else {
            accept(request);
        }
    }

    private void accept(PeerRequest<InstallSnapshotChunk> request) {
        InstallSnapshotChunk chunk = request.payload();
        transitions.follow(request.source());
        long index = chunk.snapshot().lastIncludedIndex();
        if (apply.view(groupId).appliedIndex() >= index) {
            replyAlreadyApplied(request);
            return;
        }
        SnapshotDescriptor descriptor = new SnapshotDescriptor(
                chunk.snapshot(), chunk.payloadLength(), chunk.membership());
        if (session != null && (!session.descriptor().equals(descriptor)
                || session.leaderTerm() != chunk.term())) {
            if (session.phase() != SnapshotInstallSession.Phase.RECEIVING) {
                reply(request, Status.RETRY, 0, 0);
                return;
            }
            session.close();
            session = null;
        }
        if (session == null) {
            if (chunk.offset() != 0) {
                reply(request, Status.RETRY, 0, 0);
                return;
            }
            session = new SnapshotInstallSession(descriptor, chunk.term(),
                    observation.beginInstall());
        }
        if (session.phase() != SnapshotInstallSession.Phase.RECEIVING) {
            reply(request, Status.RETRY,
                    session.incoming() == null ? 0 : session.incoming().expectedOffset(), 0);
            return;
        }
        SnapshotInstallSession active = session;
        AtomicReference<Long> offset = new AtomicReference<>();
        storage.submitRecoverable(() -> {
                    IncomingSnapshot incoming = active.incoming();
                    if (incoming == null) {
                        incoming = snapshots.beginInstall(descriptor);
                        active.receiving(incoming);
                    }
                    offset.set(incoming.append(chunk.offset(), chunk.data()));
                    active.measurement().receivedBytes(chunk.data().length);
                    if (chunk.done()) {
                        membership.validateSnapshot(descriptor);
                        incoming.finish();
                    }
                },
                () -> {
                    if (active != session) {
                        return;
                    }
                    if (!chunk.done()) {
                        reply(request, Status.CONTINUE, offset.get(), 0);
                    } else {
                        active.freezing(request, apply.beginInstall(groupId, index));
                    }
                },
                ignored -> {
                    if (active == session) {
                        active.measurement().failed(Failure.STORAGE_IO);
                        active.close();
                        session = null;
                        reply(request, Status.RETRY, 0, 0);
                    }
                });
    }

    /**
     * Advances activation or releases an obsolete, unpublished transfer.
     *
     * <p>The Replica owner calls this after preceding storage work completes.
     * Higher terms cancel RECEIVING on the shared storage worker; published
     * activation must finish so a frozen State stripe is never abandoned.
     */
    boolean tick() {
        SnapshotInstallSession active = session;
        if (active != null && active.phase() == SnapshotInstallSession.Phase.RECEIVING
                && active.leaderTerm() < election.currentTerm()) {
            storage.submit(active::close, () -> {
                if (session == active) {
                    session = null;
                }
            }, ignored -> {});
            return true;
        }
        if (active == null || active.operation() == null || !active.operation().isDone()) {
            return false;
        }
        Object completed;
        try {
            completed = active.operation().join();
        } catch (CompletionException failure) {
            active.measurement().failed(Failure.INTERNAL);
            throw new IllegalStateException("Snapshot State activation failed", failure.getCause());
        }
        if (active.phase() == SnapshotInstallSession.Phase.FREEZING) {
            if (Boolean.FALSE.equals(completed)) {
                active.measurement().alreadyApplied();
                replyAlreadyApplied(active.lastRequest());
                active.close();
                session = null;
                return true;
            }
            active.preparing();
            prepare(active);
            return true;
        }
        if (active.phase() == SnapshotInstallSession.Phase.RESTORING) {
            PeerRequest<InstallSnapshotChunk> request = active.lastRequest();
            long installed = active.descriptor().snapshot().lastIncludedIndex();
            active.measurement().completed();
            reply(request, Status.INSTALLED, active.descriptor().payloadLength(), installed);
            active.close();
            session = null;
            return true;
        }
        return false;
    }

    private void prepare(SnapshotInstallSession active) {
        SnapshotDescriptor descriptor = active.descriptor();
        var baseline = descriptor.membership() == null
                ? membership.current() : descriptor.membership();
        AtomicReference<SnapshotImage> image = new AtomicReference<>();
        storage.submit(() -> {
                    storage.log().installSnapshot(
                            descriptor.snapshot().lastIncludedIndex(),
                            descriptor.snapshot().lastIncludedTerm());
                    membership.installedBaseline(baseline,
                            descriptor.snapshot().lastIncludedIndex());
                    try (SnapshotReader reader = snapshots.open(descriptor);
                            InputStream input = reader.stream()) {
                        image.set(machine.readSnapshot(input));
                    } catch (java.io.IOException failure) {
                        throw new IllegalStateException("Snapshot state preparation failed", failure);
                    }
                },
                () -> {
                    if (active == session) {
                        active.restoring(image.get(),
                                apply.completeInstall(groupId, machine, image.get(),
                                        descriptor.snapshot().lastIncludedIndex()));
                    }
                },
                ignored -> {
                    if (active == session) {
                        active.measurement().failed(Failure.INTERNAL);
                        active.close();
                        session = null;
                    } else if (image.get() != null) {
                        try {
                            image.get().close();
                        } catch (java.io.IOException closeFailure) {
                            // The abandoned install cannot expose the prepared image.
                        }
                    }
                });
    }

    boolean installing() {
        return session != null;
    }

    CompletionStage<Void> stop(CompletionStage<Void> pendingIo) {
        SnapshotInstallSession abandoned = session;
        session = null;
        if (abandoned != null) {
            abandoned.measurement().failed(Failure.SHUTDOWN);
            return pendingIo.handle((ignored, failure) -> null).thenCompose(ignored -> {
                CompletionStage<?> activation = abandoned.operation();
                if (activation == null) {
                    abandoned.close();
                    return java.util.concurrent.CompletableFuture.completedFuture(null);
                } else {
                    return activation.handle((result, activationFailure) -> {
                        abandoned.close();
                        return null;
                    });
                }
            });
        }
        return pendingIo.handle((ignored, failure) -> null);
    }

    private void reply(PeerRequest<InstallSnapshotChunk> request, Status status,
                       long expectedOffset, long installedIndex) {
        peers.installSnapshotResult(request,
                new InstallSnapshotResult(election.currentTerm(),
                        request.payload().snapshot().snapshotId(), expectedOffset,
                        installedIndex, status));
    }

    private void replyAlreadyApplied(PeerRequest<InstallSnapshotChunk> request) {
        InstallSnapshotChunk chunk = request.payload();
        long index = chunk.snapshot().lastIncludedIndex();
        long applied = apply.view(groupId).appliedIndex();
        if (storage.log().boundaryIndex() > index) {
            reply(request, Status.ALREADY_AHEAD, chunk.payloadLength(), applied);
        } else if (storage.log().term(index) == chunk.snapshot().lastIncludedTerm()) {
            reply(request, Status.INSTALLED, chunk.payloadLength(), index);
        } else {
            reply(request, Status.STALE, 0, applied);
        }
    }
}
