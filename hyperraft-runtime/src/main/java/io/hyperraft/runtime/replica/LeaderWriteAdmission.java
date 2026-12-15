package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Resolves term and lifetime eligibility on the dispatcher before allocating indices.
 */
record LeaderWriteAdmission(ReplicaElection election, ReplicaLifecycle lifecycle,
                            BooleanSupplier applyFailed) {
    /**
     * Rejecting a stale request can synchronously run a caller's stop callback.
     * Recheck the lifetime after those callbacks, before binding any sibling.
     */
    List<ReplicaInbox.Append> eligible(List<ReplicaInbox.Append> admitted) {
        long term = election.currentTerm();
        var requests = admitted.stream().filter(request -> {
            if (!request.acceptsTerm(term)) {
                request.result().completeExceptionally(new RuntimeFailure(Reason.LEADERSHIP_CHANGED));
                return false;
            }
            return true;
        }).toList();
        Reason rejection = rejection();
        if (rejection != null || term != election.currentTerm()) {
            var failure = new RuntimeFailure(rejection == null ? Reason.LEADERSHIP_CHANGED : rejection);
            requests.forEach(request -> request.result().completeExceptionally(failure));
            return List.of();
        }
        return requests;
    }

    /**
     * A replica may still report its previous role after its lifetime has ended.
     */
    Reason rejection() {
        if (!lifecycle.running()) {
            return Reason.SERVER_STOPPED;
        }
        if (applyFailed.getAsBoolean()) {
            return Reason.APPLY_FAILED;
        }
        return election.role() == ReplicaRole.LEADER ? null : Reason.NOT_LEADER;
    }
}
