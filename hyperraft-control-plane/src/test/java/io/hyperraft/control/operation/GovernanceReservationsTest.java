package io.hyperraft.control.operation;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.control.node.ControlMetadataFailure;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GovernanceReservationsTest {
    private static final ControlResource GROUP = new ControlResource.Group(
            new ClusterId("cluster"), new GroupId("group"));

    @Test
    void childAndParentRestoreTheUnionAndNeitherCanReleaseTheOther() {
        var gate = new GovernanceReservations();
        var parent = OperationId.create();
        gate.restore(Set.of(GROUP), parent, GovernanceReservations.Layer.REBALANCE);
        gate.restore(Set.of(GROUP), parent, GovernanceReservations.Layer.LEADERSHIP);
        gate.releaseDurable(Set.of(GROUP), parent, GovernanceReservations.Layer.LEADERSHIP, () -> {});
        assertEquals(parent, gate.holder(GROUP));
        var conflict = assertThrows(ControlFailure.class, () -> gate.holdTransient(Set.of(GROUP), OperationId.create()));
        assertEquals(parent, conflict.blockingOperation());
        gate.releaseDurable(Set.of(GROUP), parent, GovernanceReservations.Layer.REBALANCE, () -> {});
        assertNull(gate.holder(GROUP));
    }

    @Test
    void failedProofPublicationNeverUnlocksAndClosesAdmissionForOtherGroups() {
        var gate = new GovernanceReservations();
        var owner = OperationId.create();
        gate.restore(Set.of(GROUP), owner, GovernanceReservations.Layer.LEADERSHIP);
        assertThrows(ControlMetadataFailure.class, () -> gate.releaseDurable(
                Set.of(GROUP), owner, GovernanceReservations.Layer.LEADERSHIP,
                () -> { throw new ControlMetadataFailure("injected ambiguous force"); }));
        var other = new ControlResource.Group(new ClusterId("cluster"), new GroupId("other"));
        assertThrows(ControlMetadataFailure.class,
                () -> gate.holdTransient(Set.of(other), OperationId.create()));
        assertThrows(ControlMetadataFailure.class, () -> gate.holder(GROUP));
    }

    @Test
    void transientCleanupCannotReleaseAnUnresolvedDurableClaim() {
        var gate = new GovernanceReservations();
        var owner = OperationId.create();
        gate.holdTransient(Set.of(GROUP), owner);
        gate.admitDurable(Set.of(GROUP), owner, GovernanceReservations.Layer.LEADERSHIP, () -> {});
        assertTrue(gate.releaseTransient(GROUP, owner));
        assertEquals(owner, gate.holder(GROUP));
        assertFalse(gate.releaseTransient(GROUP, owner));
    }
}
