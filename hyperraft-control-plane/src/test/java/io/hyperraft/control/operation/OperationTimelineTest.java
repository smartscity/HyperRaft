package io.hyperraft.control.operation;

import io.hyperraft.control.rebalance.RebalanceStatus;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OperationTimelineTest {
    private final GroupId group = new GroupId("group");
    private final ControlResource resource = new ControlResource.Group(new ClusterId("cluster"), group);

    @Test
    void lifecycleHistoryRecordsOnlyActualTransitionsAndCannotMutate() {
        ControlOperation operation = operation();
        operation.start();
        operation.progress(2, 1, 0);
        operation.progress(2, 1, 0);
        operation.cancel();
        operation.cancel();
        operation.cancelledAtSafeBoundary();
        operation.cancel();
        var history = operation.history();
        assertEquals(5, history.events().size());
        assertEquals(OperationEvent.Kind.SUBMITTED, history.events().getFirst().kind());
        assertEquals(OperationStatus.CANCELLED, history.events().getLast().status());
        assertFalse(history.recovered());
        assertThrows(UnsupportedOperationException.class, () -> history.events().clear());
    }

    @Test
    void retentionKeepsSubmissionLatestPhaseAndTerminalOutcome() {
        ControlOperation operation = operation();
        operation.start();
        for (int step = 0; step < 300; step++) {
            operation.rebalancePhase(group, step % 2 == 0
                    ? RebalanceStatus.Phase.ACTING : RebalanceStatus.Phase.WAITING);
        }
        operation.fail(ControlFailure.Code.TIMEOUT);
        var history = operation.history();
        assertEquals(128, history.events().size());
        assertEquals(175, history.discardedEvents());
        assertEquals(1, history.events().getFirst().sequence());
        assertEquals(303, history.events().getLast().sequence());
        assertEquals(OperationStatus.INDETERMINATE, history.events().getLast().status());
        assertEquals(ControlFailure.Code.TIMEOUT, history.events().getLast().failureCode());
    }

    @Test
    void recoveryDoesNotInventPreviousHistoryOrSuccess() {
        ControlOperation operation = new ControlOperation(OperationId.create(),
                OperationType.REBALANCE, resource, "admin", Instant.EPOCH,
                OperationStatus.INDETERMINATE);
        assertTrue(operation.history().recovered());
        assertEquals(1, operation.history().events().size());
        assertEquals(OperationEvent.Kind.RECOVERED, operation.history().events().getFirst().kind());
        assertEquals(OperationStatus.INDETERMINATE, operation.view().status());
    }

    private ControlOperation operation() {
        return new ControlOperation(OperationId.create(), OperationType.REBALANCE, resource, "admin");
    }
}
