package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.log.LogEntry;
import java.util.function.BooleanSupplier;

/** Local durable append receipt; quorum commit and business apply are separate completions. */
final class LeaderAppendFlow {
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final LeaderReplicationFlow replication;
    private final BooleanSupplier applyFailed;

    LeaderAppendFlow(ReplicaElection election, ReplicaStorage storage,
            LeaderReplicationFlow replication, BooleanSupplier applyFailed) {
        this.election = election;
        this.storage = storage;
        this.replication = replication;
        this.applyFailed = applyFailed;
    }

    void append(ReplicaInbox.Append request) {
        if (applyFailed.getAsBoolean()) {
            request.result().completeExceptionally(new RuntimeFailure(Reason.APPLY_FAILED));
        } else if (election.role() != ReplicaRole.LEADER) {
            request.result().completeExceptionally(new RuntimeFailure(Reason.NOT_LEADER));
        } else {
            var log = storage.log();
            LogEntry entry = new LogEntry(log.lastIndex() + 1, election.currentTerm(), request.payload());
            storage.submit(() -> log.append(entry), () -> {
                request.result().complete(entry);
                replication.sendAll();
                replication.advanceCommit();
            }, request.result()::completeExceptionally);
        }
    }
}
