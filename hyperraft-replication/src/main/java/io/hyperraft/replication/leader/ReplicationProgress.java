package io.hyperraft.replication.leader;

import io.hyperraft.core.identity.NodeId;

public record ReplicationProgress(NodeId nodeId, long nextIndex, long matchIndex) {
}
