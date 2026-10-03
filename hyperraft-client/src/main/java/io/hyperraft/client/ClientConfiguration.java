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

/** Immutable Builder snapshot consumed once by the Client composition root. */
record ClientConfiguration(ClusterId clusterId, HyperRaftDiscovery discovery,
                           AeronTransportConfig transport, CommandCodec codec,
                           QueryCodec queryCodec, Duration timeout, int maxWrites,
                           int maxReads, List<NodeId> bootstrapNodes, Endpoint replyEndpoint) {
    ClientConfiguration {
        bootstrapNodes = bootstrapNodes == null ? null : List.copyOf(bootstrapNodes);
    }
}
