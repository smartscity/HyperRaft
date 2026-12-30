package io.hyperraft.transport.peer.internal;

/**
 * Provider opt-in for routing non-voting replication capability frames.
 *
 * <p>Adapters that inspect every payload as an ordinary Raft record must
 * not implement this interface. Remote support still requires a matching
 * challenge response for the destination group, node and term.
 */
public interface ReplicationNegotiation {}
