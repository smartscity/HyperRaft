package io.hyperraft.runtime.replica;

import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.replication.follower.FollowerReplication;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.replica.election.ReplicaElection;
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
    private final FollowerReplication replication = new FollowerReplication();

    void onReplication(PeerRequest<Replication> request) {
        var payload = request.payload();
        if (!payload.leaderId().equals(request.source())) {
            return;
        }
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
        var decision = replication.inspect(log, request.payload());
        if (!decision.accepted()) {
            peers.replicationResult(
                    request,
                    new ReplicationResult(
                            election.currentTerm(), false, 0, decision.conflictIndex()));
            return;
        }
        var response =
                new ReplicationResult(election.currentTerm(), true, decision.matchIndex(), 0);
        if (decision.keepIndex() == log.lastIndex()
                && decision.replacement().isEmpty()
                && decision.commitIndex() == log.commitIndex()) {
            peers.replicationResult(request, response);
            return;
        }
        long beforeCommit = log.commitIndex();
        boolean configurationChanged = decision.keepIndex() < membership.current().configurationLogIndex()
                || decision.replacement().stream()
                        .anyMatch(entry -> entry.kind() == LogEntryKind.CONFIGURATION);
        storage.submit(
                () ->
                        log.replaceSuffix(
                                decision.keepIndex(),
                                decision.replacement(),
                                decision.commitIndex()),
                () -> {
                    if (configurationChanged) {
                        membership.refresh();
                    }
                    election.replicationPersisted();
                    if (log.commitIndex() > beforeCommit) {
                        committed.run();
                    }
                    peers.replicationResult(request, response);
                },
                ignored -> {});
    }
}
