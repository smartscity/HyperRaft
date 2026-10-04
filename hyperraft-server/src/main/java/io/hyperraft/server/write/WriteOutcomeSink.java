package io.hyperraft.server.write;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.rpc.WriteResponse;

/**
 * Delivers one terminal write response with its owner-measured elapsed time.
 */
@FunctionalInterface
interface WriteOutcomeSink {
    void accept(Endpoint endpoint, WriteResponse response, long elapsedNanos);
}
