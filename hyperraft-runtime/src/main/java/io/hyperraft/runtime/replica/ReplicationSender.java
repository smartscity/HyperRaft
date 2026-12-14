package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.Replication;
import java.util.concurrent.CompletionStage;

/**
 * Offers a single tracked request to the transport on the Replica dispatcher.
 * Completion describes only that peer's local offer.
 */
@FunctionalInterface
interface ReplicationSender {
    CompletionStage<Void> replicate(NodeId peer, long id, Replication request);
}
