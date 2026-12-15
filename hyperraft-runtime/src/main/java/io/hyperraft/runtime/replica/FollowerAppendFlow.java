package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.observability.WriteTimeline.Stage;
import io.hyperraft.observability.metric.AppendBytesObservation;
import io.hyperraft.observability.metric.ReplicationObservation;
import io.hyperraft.replication.follower.FollowerReplication;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.replica.election.ReplicaElection;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Follower validation, asynchronous storage, then response. Each original
 * request is acknowledged only after its entire storage operation succeeds.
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
    private final AppendBytesObservation bytes;
    private final ReplicaInbox inbox;
    private final FollowerReplication replication = new FollowerReplication();
    private final FollowerAppendBatch.Pairing pairing = WriteTuning.followerCoalescing()
            ? FollowerAppendBatch.Pairing.WITH_COMMIT : FollowerAppendBatch.Pairing.DATA_ONLY;

    /**
     * Resolves authority on the dispatcher before any optional adjacent append.
     */
    void onReplication(PeerRequest<Replication> request) {
        var payload = request.payload();
        timeline.record(Stage.FOLLOWER_RECEIVED, payload.entries());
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

    /**
     * A higher term is durable at this point. Snapshot installation and the
     * ordinary inbox priority rules take precedence over physical batching.
     */
    private void accept(PeerRequest<Replication> request) {
        transitions.follow(request.source());
        var log = storage.log();
        if (installingSnapshot.getAsBoolean()) {
            peers.replicationResult(request,
                    new ReplicationResult(election.currentTerm(), false, 0,
                            log.firstRetainedIndex()));
            return;
        }
        var batch = storage.pipeline() ? FollowerAppendBatch.take(request, log, inbox, pairing)
                : FollowerAppendBatch.single(request);
        if (batch.requests().size() == 2) {
            var second = batch.requests().getLast().payload();
            timeline.record(Stage.FOLLOWER_RECEIVED, second.entries());
            observation.received(second.entries().size());
        }
        long beforeCommit = log.commitIndex();
        long configurationIndex = membership.current().configurationLogIndex();
        AtomicReference<FollowerReplication.Decision> inspected = new AtomicReference<>();
        Runnable release = bytes.pending(batch.inspection().entries().stream()
                .mapToLong(entry -> entry.payloadLength() + 33L).sum());
        try {
            storage.submitFollower(
                    () -> {
                        try {
                            inspected.set(persist(batch, configurationIndex));
                        } finally {
                            release.run();
                        }
                    },
                    () -> respond(batch, inspected.get(), beforeCommit),
                    ignored -> {});
        } catch (RuntimeException | Error failure) {
            release.run();
            throw failure;
        }
    }

    /**
     * Keeps prefix inspection and the sole durable mutation on the storage
     * worker. A paired commit and data append share the same durability boundary.
     */
    private FollowerReplication.Decision persist(FollowerAppendBatch batch, long configurationIndex) {
        var log = storage.log();
        for (var request : batch.requests()) {
            timeline.record(Stage.IO_BEGIN, request.payload().entries());
        }
        var decision = replication.inspect(log, batch.inspection());
        if (decision.accepted()) {
            log.replaceSuffix(decision.keepIndex(), decision.replacement(), decision.commitIndex());
            if (batch.requests().size() == 1) {
                timeline.record(Stage.DURABLE, decision.replacement());
            } else {
                for (var request : batch.requests()) {
                    timeline.record(Stage.DURABLE, request.payload().entries());
                }
            }
            if (decision.keepIndex() < configurationIndex
                    || decision.replacement().stream().anyMatch(entry -> entry.kind() == LogEntryKind.CONFIGURATION)) {
                membership.refresh();
            }
        }
        return decision;
    }

    /**
     * Announces a newly committed prefix once and replies in admission order,
     * retaining the original correlation and match boundary for each request.
     */
    private void respond(FollowerAppendBatch batch, FollowerReplication.Decision decision, long beforeCommit) {
        if (!decision.accepted()) {
            for (var request : batch.requests()) {
                peers.replicationResult(request,
                        new ReplicationResult(election.currentTerm(), false, 0, decision.conflictIndex()));
            }
            return;
        }
        election.replicationPersisted();
        if (storage.log().commitIndex() > beforeCommit) {
            committed.run();
        }
        for (var request : batch.requests()) {
            timeline.record(Stage.ACK_SENT, request.payload().entries());
            long matched = Math.min(decision.matchIndex(), FollowerAppendBatch.matched(request.payload()));
            peers.replicationResult(request, new ReplicationResult(election.currentTerm(), true, matched, 0));
        }
    }
}
