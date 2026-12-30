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
        long beforeCommit = log.commitIndex();
        var write = new FollowerWrite(request, membership.current().configurationLogIndex());
        try {
            storage.submitFollower(write, () -> write.respondAfterForce(beforeCommit), ignored -> {});
        } catch (RuntimeException | Error failure) {
            write.release.run();
            throw failure;
        }
    }

    /**
     * Owns a single transfer of the follower barrier. An existing second RPC
     * is bound on the dispatcher. Only an empty inbox can grant the worker
     * one head check after inspecting the first RPC. The command never waits
     * for additional input.
     *
     * <p>Submission publishes the initial selection and byte credit to the
     * worker. Successful storage completion publishes the actual selection
     * and decision back to the dispatcher. Stop may suppress the response
     * but cannot detach credits from an accepted operation.
     */
    private final class FollowerWrite implements Runnable {
        private final long configurationIndex;
        private final FollowerAppendBatch.Selection late;
        private final Runnable release;
        private FollowerAppendBatch batch;
        private FollowerReplication.Decision decision;

        private FollowerWrite(PeerRequest<Replication> first, long configurationIndex) {
            this.configurationIndex = configurationIndex;
            late = storage.coordinated() && inbox.permitsFollowerHandoff()
                    ? FollowerAppendBatch.authorize(first, storage.log(), inbox, pairing) : null;
            batch = late == null && storage.pipeline()
                    ? FollowerAppendBatch.take(first, storage.log(), inbox, pairing)
                    : FollowerAppendBatch.single(first);
            extend();
            observeSuffix();
            release = bytes.pending(retainedBytes(batch, 0));
        }

        private void extend() {
            if (batch.requests().size() == 2 && storage.coordinated() && WriteTuning.windowPublication()) {
                batch = batch.extend(inbox);
            }
        }

        private long retainedBytes(FollowerAppendBatch selection, int start) {
            long retained = 0;
            for (int i = start; i < selection.requests().size(); i++) {
                retained += payloadBytes(selection.requests().get(i).payload());
            }
            return retained;
        }

        private long payloadBytes(Replication request) {
            long retained = 0;
            for (var entry : request.entries()) {
                retained += entry.payloadLength() + 33L;
            }
            return retained;
        }

        private void observeSuffix() {
            for (int i = 1; i < batch.requests().size(); i++) {
                var request = batch.requests().get(i).payload();
                timeline.record(Stage.FOLLOWER_RECEIVED, request.entries());
                observation.received(request.entries().size());
            }
        }

        @Override
        public void run() {
            Runnable extra = null;
            try {
                var first = batch.requests().getFirst().payload();
                timeline.record(Stage.IO_BEGIN, first.entries());
                var head = replication.inspect(storage.log(), first);
                if (late != null && head.accepted()) {
                    batch = late.claim();
                    extend();
                    if (batch.requests().size() > 1) {
                        observeSuffix();
                        extra = bytes.pending(retainedBytes(batch, 1));
                    }
                }
                for (int i = 1; i < batch.requests().size(); i++) {
                    timeline.record(Stage.IO_BEGIN, batch.requests().get(i).payload().entries());
                }
                decision = batch.publication(head, storage.log().lastIndex());
                persist(batch, decision, configurationIndex);
            } finally {
                if (extra != null) {
                    extra.run();
                }
                release.run();
            }
        }

        private void respondAfterForce(long beforeCommit) {
            respond(batch, decision, beforeCommit);
        }
    }

    /**
     * Keeps the sole durable mutation of the validated batch on the storage
     * worker. A paired commit and data append share the same durability boundary.
     */
    private void persist(FollowerAppendBatch batch, FollowerReplication.Decision decision,
                         long configurationIndex) {
        var log = storage.log();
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
                    || containsConfiguration(decision)) {
                membership.refresh();
            }
        }
    }

    private static boolean containsConfiguration(FollowerReplication.Decision decision) {
        for (var entry : decision.replacement()) {
            if (entry.kind() == LogEntryKind.CONFIGURATION) {
                return true;
            }
        }
        return false;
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
