package io.hyperraft.runtime.replica;

import java.util.List;
import java.util.function.Consumer;

/**
 * Arbitrates a full successor on the dispatcher without bypassing control work.
 *
 * <p>The protocol checks use the existing owners. The inbox checks queued peer
 * and administrative requests under its producer lock and transfers at most
 * one batch. No handler runs under that lock.
 */
record LeaderAppendOpportunity(ReplicaInbox inbox, LeadershipProtocol leadership,
                               GovernedMembershipStep governed, MembershipChangeFlow changes,
                               FollowerSnapshotFlow snapshots) {
    /**
     * Leaves partial batches in the inbox with their original deadline.
     */
    boolean tryTake(long requiredTerm, Consumer<List<ReplicaInbox.Append>> handler) {
        return available() && inbox.stageAppend(requiredTerm, handler);
    }

    List<ReplicaInbox.Append> adjacent(long term, int firstSize) {
        return available() ? inbox.adjacentAppends(term, firstSize) : List.of();
    }

    boolean available() {
        return !leadership.requests().hasPending() && !governed.requests().hasPending()
                && !leadership.governanceBlocked() && !governed.blocked()
                && changes.canTransferLeadership() && !snapshots.installing();
    }
}
