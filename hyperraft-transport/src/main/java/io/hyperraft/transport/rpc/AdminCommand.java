package io.hyperraft.transport.rpc;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.CommittedRemoval;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import java.util.Objects;

/**
 * Bounded control-facing requests on the existing Client RPC transport.
 *
 * <p>Commands request an owning Server or Raft operation. They do not carry a
 * desired placement or authorize direct Membership mutation in Transport.
 */
public sealed interface AdminCommand permits AdminCommand.Observe,
        AdminCommand.EnsureReplica, AdminCommand.DestroyReplica,
        AdminCommand.ChangeMembership, AdminCommand.TransferLeadership,
        AdminCommand.ConfirmRemoval, AdminCommand.CaptureSnapshot,
        AdminCommand.ObserveSnapshot, AdminCommand.Capabilities,
        AdminCommand.ObserveReplicaState, AdminTransferCommand, AdminGovernanceCommand {

    /**
     * Reads implemented protocol features without mutating any Group.
     */
    record Capabilities() implements AdminCommand {}

    /**
     * Reads owner-published state and optional Leader progress for a target.
     */
    record ObserveReplicaState(NodeId target) implements AdminCommand {}

    /** Reads one Node's locally observed Group state. */
    record Observe() implements AdminCommand {}

    /** Durably creates a local Learner before its Raft admission. */
    record EnsureReplica(GroupMembershipConfig seed) implements AdminCommand {
        public EnsureReplica {
            Objects.requireNonNull(seed, "seed");
        }
    }

    /** Withdraws a former local Replica with a confirmed removal guard. */
    record DestroyReplica(CommittedRemoval removal) implements AdminCommand {
        public DestroyReplica {
            Objects.requireNonNull(removal, "removal");
        }
    }

    /** Requests exactly one existing Membership subsystem operation. */
    record ChangeMembership(Action action, NodeId target, NodeId source,
                            boolean retainSourceAsLearner) implements AdminCommand {
        public enum Action {
            ADD_LEARNER,
            REMOVE_LEARNER,
            PROMOTE_LEARNER,
            ADD_VOTER,
            REMOVE_VOTER,
            REPLACE_VOTER
        }

        public ChangeMembership {
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(target, "target");
            if ((action == Action.REPLACE_VOTER) != (source != null)) {
                throw new IllegalArgumentException("replacement source mismatch");
            }
            if (action != Action.REPLACE_VOTER && retainSourceAsLearner) {
                throw new IllegalArgumentException("retained source requires replacement");
            }
        }
    }

    /** Requests transfer to an already retained Voter. */
    record TransferLeadership(NodeId target) implements AdminCommand {
        public TransferLeadership {
            Objects.requireNonNull(target, "target");
        }
    }

    /** Obtains a current Leader's quorum-confirmed removal guard. */
    record ConfirmRemoval(NodeId removedNode, long timeoutNanos) implements AdminCommand {
        public ConfirmRemoval {
            Objects.requireNonNull(removedNode, "removedNode");
            if (timeoutNanos < 1) {
                throw new IllegalArgumentException("timeoutNanos");
            }
        }
    }

    /** Requests the existing Server Snapshot service to capture one Group. */
    record CaptureSnapshot() implements AdminCommand {}

    /** Reads the last durably published local Snapshot descriptor. */
    record ObserveSnapshot() implements AdminCommand {}
}
