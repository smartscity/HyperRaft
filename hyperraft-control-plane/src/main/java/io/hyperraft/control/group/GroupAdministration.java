package io.hyperraft.control.group;

import io.hyperraft.control.rebalance.RebalanceObservation;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCommand;

/**
 * Public Client-backed observations and existing Group administration actions.
 *
 * <p>The adapter may report ambiguous transport outcomes. Callers reobserve
 * actual Raft state before declaring any mutation successful.
 */
public interface GroupAdministration {
    RebalanceObservation observe(GroupId groupId);

    void changeMembership(GroupId groupId, AdminCommand.ChangeMembership change);

    void transferLeadership(GroupId groupId, NodeId target);

    SnapshotView snapshot(GroupId groupId);

    SnapshotView captureSnapshot(GroupId groupId);
}
