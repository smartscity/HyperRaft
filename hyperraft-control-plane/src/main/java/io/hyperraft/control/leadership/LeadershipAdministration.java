package io.hyperraft.control.leadership;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCapabilities;
import io.hyperraft.transport.rpc.AdminPayload;
import io.hyperraft.transport.rpc.AdminReplicaState;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import java.time.Duration;
import java.util.Set;

/**
 * Separates one-shot remote administration from durable Control workflow ownership.
 */
public interface LeadershipAdministration {
    Set<NodeId> nodes();

    AdminReplicaState state(NodeId node, GroupId group, Duration timeout);

    AdminCapabilities capabilities(NodeId node, GroupId group, Duration timeout);

    AdminPayload request(NodeId node, GroupId group, AdminTransferCommand command, Duration timeout);
}
