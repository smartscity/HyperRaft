package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminPayload;
import java.time.Duration;
import java.util.Set;

/**
 * Bounded one-request port to the existing Admin transport; no semantic retry is permitted.
 */
public interface GovernedAdministration {
    Set<NodeId> nodes();

    io.hyperraft.transport.rpc.AdminNodeView observe(NodeId node, GroupId group, Duration timeout);

    AdminPayload request(NodeId node, GroupId group, AdminCommand command, Duration timeout);
}
