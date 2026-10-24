package io.hyperraft.control.rebalance.plan;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminPayload;
import io.hyperraft.transport.rpc.AdminStatus;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;

/**
 * Performs one correlated Admin call with a three-second maximum wait.
 *
 * <p>Only shared Control workers wait here. Timeout or interruption never
 * certifies that a Start was not received; cancellation releases the client
 * wait while the durable intent remains available for explicit inspection.
 */
@RequiredArgsConstructor
public final class ClientGovernedAdministration implements GovernedAdministration {
    private final ControlClient client;

    @Override
    public Set<NodeId> nodes() {
        return client.nodes();
    }

    @Override
    public AdminPayload request(NodeId node, GroupId group, AdminCommand command, Duration timeout) {
        return call(node, group, command, timeout).payload();
    }

    @Override
    public io.hyperraft.transport.rpc.AdminNodeView observe(NodeId node, GroupId group, Duration timeout) {
        var view = call(node, group, new AdminCommand.Observe(), timeout).nodeView();
        if (view == null || !view.nodeId().equals(node)) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
        }
        return view;
    }

    private io.hyperraft.transport.rpc.AdminResponse call(
            NodeId node, GroupId group, AdminCommand command, Duration timeout) {
        if (timeout.isNegative() || timeout.isZero()) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.BUDGET_EXHAUSTED);
        }
        Duration limit = timeout.compareTo(Duration.ofSeconds(3)) > 0 ? Duration.ofSeconds(3) : timeout;
        var future = client.request(node, group, command, limit);
        try {
            var response = future.get(limit.toNanos(), TimeUnit.NANOSECONDS);
            if (response.status() != AdminStatus.SUCCESS) {
                throw new GovernedRpcFailure(response.status(), response.reason());
            }
            return response;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.CONTROL_STOPPED);
        } catch (ExecutionException | TimeoutException unknown) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
        } finally {
            if (!future.isDone()) {
                future.cancel(false);
            }
        }
    }
}
