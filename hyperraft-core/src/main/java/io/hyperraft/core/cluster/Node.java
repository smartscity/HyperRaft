package io.hyperraft.core.cluster;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

public record Node(NodeId nodeId, Endpoint endpoint) {
    public Node {
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(endpoint, "endpoint");
    }
}
