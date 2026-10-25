package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.Replication;
import java.util.List;

/**
 * Immutable sendable view of a reserved append, captured before starting disk I/O.
 *
 * <p>Only peers whose next position equals the first reserved index qualify.
 * Requests retain immutable entries and a durable prefix term. This value never
 * advances local durability, peer matches or the commit boundary.
 */
record AppendReplicationPlan(long term, List<Offer> offers) {
    record Offer(NodeId peer, Replication request) {}

    AppendReplicationPlan {
        offers = List.copyOf(offers);
    }
}
