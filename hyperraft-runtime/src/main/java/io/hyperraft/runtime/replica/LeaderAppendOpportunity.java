package io.hyperraft.runtime.replica;

import java.util.List;
import java.util.function.Consumer;

/**
 * Arbitrates a ready successor on the dispatcher without bypassing control work.
 *
 * <p>The protocol checks use the existing owners. The inbox checks queued peer
 * and administrative requests under its producer lock and transfers at most
 * one batch. No handler runs under that lock.
 */
record LeaderAppendOpportunity(ReplicaInbox inbox, LeadershipProtocol leadership,
                               GovernedMembershipStep governed, MembershipChangeFlow changes,
                               FollowerSnapshotFlow snapshots, AppendMailbox.Seal carrier) {
    /**
     * Leaves partial batches in the inbox with their original deadline.
     */
    boolean tryTake(long requiredTerm, Consumer<List<ReplicaInbox.Append>> handler) {
        return available() && inbox.stageAppend(requiredTerm, AppendMailbox.Seal.FULL, handler);
    }

    /**
     * Takes a successor for an already qualified prefix without extending
     * admission deadlines or waiting for a new arrival.
     */
    boolean tryCarry(long requiredTerm, Consumer<List<ReplicaInbox.Append>> handler) {
        return available() && inbox.stageAppend(requiredTerm, carrier, handler);
    }

    List<ReplicaInbox.Append> adjacent(long term, int firstSize) {
        return available() ? inbox.adjacentAppends(term, firstSize) : List.of();
    }

    /**
     * Only the full-carrier strategy can defer a partial successor.
     * A control barrier always ends the scheduling opportunity.
     */
    PriorApplyTurn.Sample demand(long term) {
        return available() ? inbox.armSuccessor(term, carrier == AppendMailbox.Seal.FULL)
                : PriorApplyTurn.Demand.DISPATCH;
    }

    boolean available() {
        return !leadership.requests().hasPending() && !governed.requests().hasPending()
                && !leadership.governanceBlocked() && !governed.blocked()
                && changes.canTransferLeadership() && !snapshots.installing();
    }
}
