package io.hyperraft.control.leadership;

import io.hyperraft.core.identity.NodeId;
import java.util.HashSet;
import java.util.UUID;

/**
 * Requires positive capability evidence for every current Voter before initial activation.
 *
 * <p>Persisted checks can cover a subsequently unavailable Voter only while the
 * deployment maintains the declared protocol floor and prohibits old binaries.
 * Recovery itself uses current endpoint evidence and fresh quorum; it does not
 * require contacting a previously verified but failed target.
 */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class LeadershipActivation {
    private final LeadershipTransferLedger ledger;
    private final LeadershipObserver observer;
    private final int maintainedAdminVersionFloor;

    void require(UUID operationId, LeadershipObserver.ConfirmedLeader leader, TransferTask task) {
        if (maintainedAdminVersionFloor < 6) {
            throw new TransferControlFailure(TransferReason.CAPABILITY_NOT_AVAILABLE);
        }
        var known = ledger.verifiedNodes();
        var verified = new HashSet<NodeId>();
        var group = ledger.get(operationId).identity().groupId();
        for (String voter : leader.state().membership().voters()) {
            NodeId node = new NodeId(voter);
            if (!known.contains(node)) {
                observer.requireCapabilities(node, group, task, false);
                verified.add(node);
            }
        }
        // Source and selected target are also freshly checked by their observation
        // paths; this cache only avoids waiting for every other Voter on every action.
        if (!verified.isEmpty()) {
            ledger.verifyNodes(operationId, verified);
        }
    }

    void requireKnownVoters(LeadershipObserver.ConfirmedLeader leader) {
        var known = ledger.verifiedNodes();
        if (maintainedAdminVersionFloor < 6 || leader.state().membership().voters().stream()
                .map(NodeId::new).anyMatch(node -> !known.contains(node))) {
            throw new TransferControlFailure(TransferReason.CAPABILITY_NOT_AVAILABLE);
        }
    }
}
