package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.AdminStepAction;
import io.hyperraft.core.governance.AdminStepObservation;
import io.hyperraft.core.governance.AdminStepTicket;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminGovernanceCommand;
import io.hyperraft.transport.rpc.AdminGovernancePayload;
import java.util.Objects;
import java.util.UUID;

/**
 * Reconciles one original ticket against its owner and current actual quorum facts.
 *
 * <p>It never sends another Start. A remote Leader can fence a membership step,
 * but cannot replace the Node evidence needed to settle a local disk mutation.
 */
final class RebalanceStepObserver {
    private final GovernedAdministration administration;
    private final RebalanceObserver observer;

    RebalanceStepObserver(GovernedAdministration administration, RebalanceObserver observer) {
        this.administration = Objects.requireNonNull(administration);
        this.observer = Objects.requireNonNull(observer);
    }

    Sample inspect(AdminStepTicket ticket, RebalanceReadBudget budget) {
        var snapshot = observer.group(ticket.groupId(), budget);
        NodeId endpoint = ticket.issuerNodeId();
        AdminStepObservation evidence;
        try {
            evidence = inspectAt(endpoint, ticket, budget);
        } catch (RebalancePlanFailure | GovernedRpcFailure unavailable) {
            if (ticket.action() != AdminStepAction.MEMBERSHIP || endpoint.equals(snapshot.leader().nodeId())) {
                throw unavailable;
            }
            endpoint = snapshot.leader().nodeId();
            evidence = inspectAt(endpoint, ticket, budget);
        }
        var settlement = new RebalanceStepEvidence(evidence, snapshot.nodes().get(endpoint),
                snapshot.leader(), System.currentTimeMillis());
        return new Sample(settlement, snapshot);
    }

    /**
     * Obtains release evidence without requiring unrelated or old-source Nodes online.
     */
    RebalanceStepEvidence reconcile(AdminStepTicket ticket, RebalanceReadBudget budget) {
        budget.observe();
        var leader = observer.leader(ticket.groupId(), budget);
        NodeId endpoint = ticket.issuerNodeId();
        AdminStepObservation evidence;
        try {
            evidence = inspectAt(endpoint, ticket, budget);
        } catch (RebalancePlanFailure | GovernedRpcFailure unavailable) {
            if (ticket.action() != AdminStepAction.MEMBERSHIP || endpoint.equals(leader.nodeId())) {
                throw unavailable;
            }
            endpoint = leader.nodeId();
            evidence = inspectAt(endpoint, ticket, budget);
        }
        if (ticket.action() == AdminStepAction.MEMBERSHIP && !evidence.safeToClose()
                && !endpoint.equals(leader.nodeId())) {
            endpoint = leader.nodeId();
            evidence = inspectAt(endpoint, ticket, budget);
        }
        var actualOwner = ticket.action() == AdminStepAction.MEMBERSHIP ? leader
                : observer.node(endpoint, ticket.groupId(), budget);
        return new RebalanceStepEvidence(evidence, actualOwner, leader, System.currentTimeMillis());
    }

    private AdminStepObservation inspectAt(NodeId endpoint, AdminStepTicket ticket, RebalanceReadBudget budget) {
        UUID nonce = UUID.randomUUID();
        var timeout = budget.rpcTimeout();
        var result = administration.request(endpoint, ticket.groupId(),
                new AdminGovernanceCommand.Inspect(ticket, nonce, timeout.toNanos()), timeout);
        if (!(result instanceof AdminGovernancePayload.Inspected value)
                || !value.observation().ticket().equals(ticket)
                || !value.observation().nonce().equals(nonce)) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
        }
        return value.observation();
    }

    record Sample(RebalanceStepEvidence evidence, RebalanceSnapshot snapshot) {}
}
