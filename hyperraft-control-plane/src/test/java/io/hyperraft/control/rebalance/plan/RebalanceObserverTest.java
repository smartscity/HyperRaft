package io.hyperraft.control.rebalance.plan;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminGovernanceCommand;
import io.hyperraft.transport.rpc.AdminNodeView;
import io.hyperraft.transport.rpc.AdminPayload;
import io.hyperraft.transport.rpc.AdminReason;
import io.hyperraft.transport.rpc.AdminStatus;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Keeps read-only quorum contention distinct from permanent owner rejections.
 */
class RebalanceObserverTest {
    @Test
    void concurrentQuorumObservationIsUnavailableEvidenceWithoutAnInternalRetry() {
        var calls = new AtomicInteger();
        var observer = observer(new GovernedRpcFailure(AdminStatus.CONFLICT,
                AdminReason.OPERATION_CONFLICT), calls);
        var failure = assertThrows(RebalancePlanFailure.class, () -> observer.node(
                new NodeId("node"), new GroupId("group"), RebalanceReadBudget.preview()));
        assertEquals(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE, failure.reason());
        assertEquals(1, calls.get(), "only the caller's existing finite read budget may repeat");
    }

    @Test
    void permanentRejectionsAndOtherStatusesAreNeverTurnedIntoReadRetries() {
        for (var rejection : new GovernedRpcFailure[] {
                new GovernedRpcFailure(AdminStatus.CONFLICT, AdminReason.AUTHORITY_MISMATCH),
                new GovernedRpcFailure(AdminStatus.CONFLICT, AdminReason.PRECONDITION_CHANGED),
                new GovernedRpcFailure(AdminStatus.INTERNAL, AdminReason.OPERATION_CONFLICT)}) {
            var calls = new AtomicInteger();
            var observer = observer(rejection, calls);
            assertSame(rejection, assertThrows(GovernedRpcFailure.class, () -> observer.node(
                    new NodeId("node"), new GroupId("group"), RebalanceReadBudget.preview())));
            assertEquals(1, calls.get());
        }
    }

    private static RebalanceObserver observer(GovernedRpcFailure rejection, AtomicInteger calls) {
        return new RebalanceObserver(new ClusterId("cluster"), UUID.randomUUID(), new GovernedAdministration() {
            @Override
            public Set<NodeId> nodes() {
                return Set.of(new NodeId("node"));
            }

            @Override
            public AdminNodeView observe(NodeId node, GroupId group, Duration timeout) {
                throw new AssertionError("unexpected progress read");
            }

            @Override
            public AdminPayload request(NodeId node, GroupId group, AdminCommand command, Duration timeout) {
                assertInstanceOf(AdminGovernanceCommand.Observe.class, command);
                assertTrue(timeout.isPositive());
                calls.incrementAndGet();
                throw rejection;
            }
        });
    }
}
