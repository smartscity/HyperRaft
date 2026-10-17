package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.runtime.replica.election.ReplicaElection;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.function.BooleanSupplier;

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

    void append(ReplicaInbox.Append request) {
        if (applyFailed.getAsBoolean()) {
            request.result().completeExceptionally(new RuntimeFailure(Reason.APPLY_FAILED));
        } else if (election.role() != ReplicaRole.LEADER) {
            request.result().completeExceptionally(new RuntimeFailure(Reason.NOT_LEADER));
        } else {
            var log = storage.log();
            LogEntry entry =
                    new LogEntry(log.lastIndex() + 1, election.currentTerm(), request.payload());
            if (request.application() != null) {
                request.application().bind(entry);
            }
            storage.submit(
                    () -> log.append(entry),
                    () -> {
                        request.result().complete(entry);
                        replication.sendAll();
                        replication.advanceCommit();
                    },
                    request.result()::completeExceptionally);
        }
    }
}
