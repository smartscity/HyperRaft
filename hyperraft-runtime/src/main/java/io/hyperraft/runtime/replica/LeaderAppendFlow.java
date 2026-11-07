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

    private PendingLeaderAppends pending =
            new PendingLeaderAppends(io.hyperraft.runtime.config.AppendSettings.defaults());

    void configure(io.hyperraft.runtime.config.AppendSettings settings) {
        pending = new PendingLeaderAppends(settings);
    }

    boolean canReserve() {
        return election.role() == ReplicaRole.LEADER && !applyFailed.getAsBoolean()
                && pending.hasCapacity();
    }

    void stop(Throwable failure) {
        pending.fail(failure);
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
            var entries = pending.reserve(requests, election.currentTerm(), storage.log().lastIndex());
            timeline.record(io.hyperraft.observability.WriteTimeline.Stage.RESERVED, entries);
            flush();
        }
    }

    /**
     * Starts one bounded durable batch, keeping protocol continuation on its owner.
     */
    boolean flush() {
        if (storage.busy()) {
            return false;
        }
        if (election.role() != ReplicaRole.LEADER || applyFailed.getAsBoolean()) {
            pending.fail(new RuntimeFailure(election.role() != ReplicaRole.LEADER
                    ? Reason.LEADERSHIP_CHANGED : Reason.APPLY_FAILED));
            return false;
        }
        var selected = pending.take(election.currentTerm(), storage.log().lastIndex());
        if (selected == null) {
            return false;
        }
        try {
            persist(selected);
            return true;
        } catch (RuntimeException | Error failure) {
            selected.fail(failure);
            throw failure;
        }
    }

    private void persist(PendingLeaderAppends.Batch selected) {
        List<LogEntry> batch = selected.entries();
        AppendReplicationPlan sends = replication.prepareAppend(batch);
        timeline.record(io.hyperraft.observability.WriteTimeline.Stage.SUBMITTED, batch);
        Runnable release = bytes.pending(batch.stream().mapToLong(entry -> entry.payloadLength() + 33L).sum());
        try {
            storage.submitAppend(
                    () -> {
                        try {
                            timeline.record(io.hyperraft.observability.WriteTimeline.Stage.IO_BEGIN, batch);
                            storage.log().append(batch);
                            timeline.record(io.hyperraft.observability.WriteTimeline.Stage.DURABLE, batch);
                        } finally {
                            release.run();
                        }
                    },
                    () -> {
                        try {
                            replication.advanceCommit();
                        } catch (Throwable failure) {
                            selected.fail(failure);
                            throw failure;
                        }
                        selected.complete();
                        replication.sendAll();
                    },
                    selected::fail);
        } catch (RuntimeException failure) {
            release.run();
            throw failure;
        }
        replication.sendAppend(sends);
    }

    private static void fail(List<ReplicaInbox.Append> requests, Throwable failure) {
        requests.forEach(request -> request.result().completeExceptionally(failure));
    }
}
