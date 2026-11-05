package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.runtime.replica.election.ReplicaElection;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.function.BooleanSupplier;
import java.util.ArrayList;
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
            var log = storage.log();
            // The owner cannot admit another batch while ReplicaStorage is busy.
            // Reserved indices live in this immutable batch, not durable lastIndex.
            long next = log.lastIndex() + 1;
            List<LogEntry> entries = new ArrayList<>(requests.size());
            for (ReplicaInbox.Append request : requests) {
                LogEntry entry = new LogEntry(next++, election.currentTerm(), request.payload());
                entries.add(entry);
                if (request.application() != null) {
                    request.application().bind(entry);
                }
            }
            List<LogEntry> batch = List.copyOf(entries);
            timeline.record(io.hyperraft.observability.WriteTimeline.Stage.RESERVED, batch);
            AppendReplicationPlan sends = replication.prepareAppend(batch);
            timeline.record(io.hyperraft.observability.WriteTimeline.Stage.SUBMITTED, batch);
            Runnable release = bytes.pending(batch.stream().mapToLong(entry -> entry.payloadLength() + 33L).sum());
            try {
                storage.submitAppend(
                        () -> {
                            try {
                                timeline.record(io.hyperraft.observability.WriteTimeline.Stage.IO_BEGIN, batch);
                                log.append(batch);
                                timeline.record(io.hyperraft.observability.WriteTimeline.Stage.DURABLE, batch);
                            } finally {
                                release.run();
                            }
                        },
                        () -> {
                            // Durable quorum progress precedes caller-owned receipt callbacks.
                            try {
                                replication.advanceCommit();
                            } catch (Throwable failure) {
                                fail(requests, failure);
                                throw failure;
                            }
                            for (int i = 0; i < requests.size(); i++) {
                                requests.get(i).result().complete(batch.get(i));
                            }
                            replication.sendAll();
                        },
                        failure -> fail(requests, failure));
            } catch (RuntimeException failure) {
                release.run();
                throw failure;
            }
            replication.sendAppend(sends);
        }
    }

    private static void fail(List<ReplicaInbox.Append> requests, Throwable failure) {
        requests.forEach(request -> request.result().completeExceptionally(failure));
    }
}
