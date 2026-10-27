package io.hyperraft.runtime.replica;

import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.observability.metric.ReplicationObservation;
import io.hyperraft.replication.follower.FollowerReplication;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Follower validation, asynchronous storage, then response; never acknowledges an unfinished write.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class FollowerAppendFlow {
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final ReplicaPeerChannel peers;
    private final RoleTransitionFlow transitions;
    private final Runnable committed;
    private final BooleanSupplier installingSnapshot;
    private final MembershipLog membership;
    private final ReplicationObservation observation;
    private final ReplicaWriteTimeline timeline;
    private final io.hyperraft.observability.metric.AppendBytesObservation bytes;
    private final FollowerReplication replication = new FollowerReplication();

    void onReplication(PeerRequest<Replication> request) {
        var payload = request.payload();
        timeline.record(io.hyperraft.observability.WriteTimeline.Stage.FOLLOWER_RECEIVED, payload.entries());
        if (!payload.leaderId().equals(request.source())) {
            return;
        }
        observation.received(payload.entries().size());
        if (payload.term() < election.currentTerm()) {
            peers.replicationResult(
                    request, new ReplicationResult(election.currentTerm(), false, 0, 0));
        } else if (payload.term() > election.currentTerm()) {
            transitions.higherTerm(payload.term(), () -> accept(request));
        } else {
            accept(request);
        }
    }

    private void accept(PeerRequest<Replication> request) {
        transitions.follow(request.source());
        var log = storage.log();
        if (installingSnapshot.getAsBoolean()) {
            peers.replicationResult(request,
                    new ReplicationResult(election.currentTerm(), false, 0,
                            log.firstRetainedIndex()));
            return;
        }
        long beforeCommit = log.commitIndex();
        long configurationIndex = membership.current().configurationLogIndex();
        AtomicReference<FollowerReplication.Decision> inspected = new AtomicReference<>();
        Runnable release = bytes.pending(request.payload().entries().stream()
                .mapToLong(entry -> entry.payloadLength() + 33L).sum());
        try {
            storage.submit(
                () -> {
                    try {
                        timeline.record(io.hyperraft.observability.WriteTimeline.Stage.IO_BEGIN, request.payload().entries());
                        FollowerReplication.Decision decision = replication.inspect(log, request.payload());
                        inspected.set(decision);
                        if (decision.accepted()) {
                            log.replaceSuffix(decision.keepIndex(), decision.replacement(),
                                    decision.commitIndex());
                            timeline.record(io.hyperraft.observability.WriteTimeline.Stage.DURABLE,
                                    decision.replacement());
                            if (decision.keepIndex() < configurationIndex
                                    || decision.replacement().stream().anyMatch(
                                            entry -> entry.kind() == LogEntryKind.CONFIGURATION)) {
                                membership.refresh();
                            }
                        }
                    } finally {
                        release.run();
                    }
                },
                () -> {
                    FollowerReplication.Decision decision = inspected.get();
                    if (!decision.accepted()) {
                        peers.replicationResult(request,
                                new ReplicationResult(election.currentTerm(), false, 0,
                                        decision.conflictIndex()));
                        return;
                    }
                    election.replicationPersisted();
                    if (log.commitIndex() > beforeCommit) {
                        committed.run();
                    }
                    timeline.record(io.hyperraft.observability.WriteTimeline.Stage.ACK_SENT,
                            request.payload().entries());
                    peers.replicationResult(request,
                            new ReplicationResult(election.currentTerm(), true,
                                    decision.matchIndex(), 0));
                },
                ignored -> {});
        } catch (RuntimeException failure) {
            release.run();
            throw failure;
        }
    }
}
