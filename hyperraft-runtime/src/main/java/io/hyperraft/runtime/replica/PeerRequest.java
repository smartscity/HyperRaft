package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;

/**
 * Decoded runtime request/reply correlation; this is not a wire protocol type.
 */
record PeerRequest<T>(NodeId source, long id, T payload) {
}
