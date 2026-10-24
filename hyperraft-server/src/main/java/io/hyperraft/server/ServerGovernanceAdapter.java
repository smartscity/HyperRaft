package io.hyperraft.server;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.governance.*;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.transport.rpc.*;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * Routes v7 commands to the Node or Replica serial owner without retry or new workers.
 *
 * <p>Hosting I/O runs on the existing Admin worker. Quorum continuations only
 * compose immutable values, so no catalog access or blocking lifecycle work
 * moves onto the Replica dispatcher.
 */
final class ServerGovernanceAdapter {
    private ServerGovernanceAdapter() {}

    static CompletionStage<? extends AdminPayload> dispatch(
            HyperRaftServer server, GroupId group, AdminGovernanceCommand command) {
        if (command instanceof AdminGovernanceCommand.Observe observe) {
            var captured = server.governance().observe(group, observe.nonce(), null);
            var replica = server.replicas().get(group);
            if (replica == null || replica.role() != ReplicaRole.LEADER) {
                return done(new AdminGovernancePayload.Observed(captured));
            }
            return replica.transfers().confirm(observe.nonce(), 0, null, null, observe.remainingBudget())
                    .thenApply(proof -> new AdminGovernancePayload.Observed(new GovernanceObservation(
                            captured.authorityId(), captured.nonce(), captured.clusterId(), captured.groupId(),
                            captured.nodeId(), captured.nodeIncarnation(), captured.hosting(), captured.lastMutation(),
                            captured.cleanupPending(), captured.hostingBlocked(), captured.replicaIncarnation(),
                            captured.membership(), proof, captured.genesis())));
        }
        AdminStepAction action = switch (command) {
            case AdminGovernanceCommand.Prepare prepare -> prepare.intent().action();
            case AdminGovernanceCommand.Start start -> start.ticket().action();
            case AdminGovernanceCommand.Inspect inspect -> inspect.ticket().action();
            case AdminGovernanceCommand.Retire retire -> retire.ticket().action();
            case AdminGovernanceCommand.Observe ignored -> throw new IllegalStateException("already observed");
        };
        if (action != AdminStepAction.MEMBERSHIP) {
            return hosting(server.governance(), command);
        }
        var owner = server.replica(group).governance();
        return switch (command) {
            case AdminGovernanceCommand.Prepare prepare -> owner.prepare(prepare.intent(), prepare.remainingBudget())
                    .thenApply(AdminGovernancePayload.Prepared::new);
            case AdminGovernanceCommand.Start start -> owner.start(
                    start.ticket(), UUID.randomUUID(), start.remainingBudget())
                    .thenApply(AdminGovernancePayload.Inspected::new);
            case AdminGovernanceCommand.Inspect inspect -> owner.inspect(
                    inspect.ticket(), inspect.nonce(), inspect.remainingBudget())
                    .thenApply(AdminGovernancePayload.Inspected::new);
            case AdminGovernanceCommand.Retire retire -> owner.retire(
                    retire.ticket(), retire.recoveryAttemptId(), retire.nonce(), retire.remainingBudget())
                    .thenApply(AdminGovernancePayload.Retired::new);
            case AdminGovernanceCommand.Observe ignored -> throw new IllegalStateException("already observed");
        };
    }

    private static CompletionStage<? extends AdminPayload> hosting(
            GovernedHostingStep owner, AdminGovernanceCommand command) {
        return done(switch (command) {
            case AdminGovernanceCommand.Prepare prepare -> new AdminGovernancePayload.Prepared(
                    owner.prepare(prepare.intent(), prepare.remainingBudget()));
            case AdminGovernanceCommand.Start start -> new AdminGovernancePayload.Inspected(
                    owner.start(start.ticket(), UUID.randomUUID(), start.remainingBudget()));
            case AdminGovernanceCommand.Inspect inspect -> new AdminGovernancePayload.Inspected(
                    owner.inspect(inspect.ticket(), inspect.nonce()));
            case AdminGovernanceCommand.Retire retire -> new AdminGovernancePayload.Retired(
                    owner.retire(retire.ticket(), retire.recoveryAttemptId(), retire.nonce()));
            case AdminGovernanceCommand.Observe ignored -> throw new IllegalArgumentException("already observed");
        });
    }

    private static CompletionStage<AdminPayload> done(AdminPayload payload) {
        return CompletableFuture.completedFuture(payload);
    }
}
