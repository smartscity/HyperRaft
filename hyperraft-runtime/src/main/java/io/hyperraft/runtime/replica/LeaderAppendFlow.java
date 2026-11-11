package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.runtime.replica.election.ReplicaElection;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.function.BooleanSupplier;
import java.util.List;

/**
 * Local durable append receipt; quorum commit and business apply are separate
 * completions.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class LeaderAppendFlow {
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final LeaderReplicationFlow replication;
    private final BooleanSupplier applyFailed;
    private final ReplicaWriteTimeline timeline;
    private final io.hyperraft.observability.metric.AppendBytesObservation bytes;

    private final LeaderLogReservations reservations = new LeaderLogReservations();

    void configure(io.hyperraft.runtime.config.AppendSettings settings) {
        storage.configureAppends(settings);
        replication.configureAppends(settings);
    }

    AppendCapacity capacity() {
        return election.role() == ReplicaRole.LEADER && !applyFailed.getAsBoolean()
                ? storage.appendCapacity() : AppendCapacity.NONE;
    }

    void append(List<ReplicaInbox.Append> admitted) {
        List<ReplicaInbox.Append> requests = admitted.stream().filter(request -> {
            if (request.expectedTerm() >= 0 && request.expectedTerm() != election.currentTerm()) {
                request.result().completeExceptionally(new RuntimeFailure(Reason.LEADERSHIP_CHANGED));
                return false;
            }
            return true;
        }).toList();
        if (requests.isEmpty()) {
            return;
        }
        if (applyFailed.getAsBoolean()) {
            fail(requests, new RuntimeFailure(Reason.APPLY_FAILED));
        } else if (election.role() != ReplicaRole.LEADER) {
            fail(requests, new RuntimeFailure(Reason.NOT_LEADER));
        } else {
            try {
                var selected = reservations.reserve(requests, election.currentTerm(), storage.log().lastIndex());
                timeline.record(io.hyperraft.observability.WriteTimeline.Stage.RESERVED, selected.entries());
                persist(selected);
            } catch (RuntimeException | Error failure) {
                fail(requests, failure);
                throw failure;
            }
        }
    }

    private void persist(LeaderLogReservations.Batch selected) {
        List<LogEntry> batch = selected.entries();
        AppendReplicationPlan sends = replication.prepareAppend(batch);
        timeline.record(io.hyperraft.observability.WriteTimeline.Stage.SUBMITTED, batch);
        Runnable release = bytes.pending(batch.stream().mapToLong(entry -> entry.payloadLength() + 33L).sum());
        storage.submitAppend(batch, timeline,
                () -> {
                    replication.appendDurable(batch);
                    selected.complete();
                },
                selected::fail, release);
        replication.sendAppend(sends);
    }

    private static void fail(List<ReplicaInbox.Append> requests, Throwable failure) {
        requests.forEach(request -> request.result().completeExceptionally(failure));
    }
}
