package io.hyperraft.client;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.QueryCodec;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Immutable Builder snapshot consumed once by the Client composition root.
 */
record ClientConfiguration(
        ClusterId clusterId,
        HyperRaftDiscovery discovery,
        AeronTransportConfig transport,
        CommandCodec codec,
        QueryCodec queryCodec,
        Duration timeout,
        int maxWrites,
        int maxReads,
        List<NodeId> bootstrapNodes,
        Endpoint replyEndpoint, WriteRetryPolicy writeRetryPolicy) {
    ClientConfiguration {
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(discovery, "discovery");
        Objects.requireNonNull(transport, "transport");
        Objects.requireNonNull(codec, "commandCodec");
        Objects.requireNonNull(queryCodec, "queryCodec");
        Objects.requireNonNull(writeRetryPolicy, "writeRetryPolicy");
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative() || maxWrites < 1 || maxReads < 1) {
            throw new IllegalArgumentException("invalid Client limits");
        }
        bootstrapNodes = bootstrapNodes == null ? null : List.copyOf(bootstrapNodes);
    }
}
