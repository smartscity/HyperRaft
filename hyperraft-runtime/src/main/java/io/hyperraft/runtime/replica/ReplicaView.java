package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;

public record ReplicaView(NodeId nodeId, GroupId groupId, ReplicaRole role,
                          long currentTerm, NodeId leaderId, NodeId votedFor,
                          long electionRound, long lastLogIndex, long lastLogTerm,
                          long commitIndex, boolean running, String failure) {
}
