package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.protocol.InstallSnapshotChunk;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.core.protocol.InstallSnapshotResult.Status;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.observability.metric.SnapshotObservation;
import io.hyperraft.observability.metric.SnapshotObservation.Failure;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.snapshot.IncomingSnapshot;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotReader;
import io.hyperraft.storage.snapshot.SnapshotStorage;

import java.io.InputStream;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Receives ordered chunks, publishes a verified Snapshot, then activates state.
 *
 * <p>Protocol phases advance on the Replica owner. File work and resource
 * handoff to the session run on the serialized storage executor; installation
 * uses the Group's State stripe. Success follows activation and cleanup.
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
    private final Runnable ready;

    FollowerSnapshotFlow(GroupId groupId, ReplicaElection election,
                         ReplicaStorage storage, ReplicaPeerChannel peers,
                         RoleTransitionFlow transitions, ApplyCoordinator apply,
                         SnapshotStorage snapshots, SnapshotStateMachine machine,
                         MembershipLog membership, SnapshotObservation observation) {
        this(groupId, election, storage, peers, transitions, apply, snapshots, machine,
                membership, observation, () -> {});
    }

    FollowerSnapshotFlow(GroupId groupId, ReplicaElection election,
                         ReplicaStorage storage, ReplicaPeerChannel peers,
                         RoleTransitionFlow transitions, ApplyCoordinator apply,
                         SnapshotStorage snapshots, SnapshotStateMachine machine,
                         MembershipLog membership, SnapshotObservation observation, Runnable ready) {
        this.ready = ready;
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
            release(session, () -> accept(request));
            return;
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
                        active.operation().whenComplete((ignored, failure) -> ready.run());
                    }
                },
                ignored -> {
                    if (active == session) {
                        active.measurement().failed(Failure.STORAGE_IO);
                        release(active, () -> reply(request, Status.RETRY, 0, 0));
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
            release(active, () -> {});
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
                release(active, () -> replyAlreadyApplied(active.lastRequest()));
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
            release(active, () -> reply(request, Status.INSTALLED,
                    active.descriptor().payloadLength(), installed));
            return true;
        }
        return false;
    }

    private void prepare(SnapshotInstallSession active) {
        SnapshotDescriptor descriptor = active.descriptor();
        var baseline = descriptor.membership() == null
                ? membership.current() : descriptor.membership();
        storage.submit(() -> {
                    storage.log().installSnapshot(
                            descriptor.snapshot().lastIncludedIndex(),
                            descriptor.snapshot().lastIncludedTerm());
                    membership.installedBaseline(baseline,
                            descriptor.snapshot().lastIncludedIndex());
                    try (SnapshotReader reader = snapshots.open(descriptor);
                            InputStream input = reader.stream()) {
                        active.prepared(machine.readSnapshot(input));
                    } catch (java.io.IOException failure) {
                        throw new IllegalStateException("Snapshot state preparation failed", failure);
                    }
                },
                () -> {
                    if (active == session) {
                        active.restoring(
                                apply.completeInstall(groupId, machine, active.image(),
                                        descriptor.snapshot().lastIncludedIndex()));
                        active.operation().whenComplete((ignored, failure) -> ready.run());
                    }
                },
                ignored -> {
                    if (active == session) {
                        active.measurement().failed(Failure.INTERNAL);
                    }
                });
    }

    /**
     * Releases resources off the dispatcher before admitting another transfer.
     *
     * <p>Cleanup is authoritative lifecycle work: rejection or failure stops
     * the Replica, whose shutdown drain retains responsibility for the session.
     */
    private void release(SnapshotInstallSession active, Runnable after) {
        storage.submit(active::close, () -> {
            if (session == active) {
                session = null;
                after.run();
            }
        }, ignored -> {});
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
