package io.hyperraft.control.leadership;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import io.hyperraft.transport.rpc.AdminTransferPayload;
import java.util.List;
import java.util.UUID;

/**
 * Prepares a fixed target and ticket without issuing an election trigger.
 *
 * <p>Only this worker owns preparation. PREPARED is published after its send
 * permission is revoked, so an execute request cannot race a lingering preparer.
 */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class LeadershipPreparation {
    private final LeadershipAdministration administration;
    private final LeadershipTransferLedger ledger;
    private final LeadershipObserver observer;
    private final LeadershipActivation activation;
    private final LeadershipWork work;

    void run(TransferTask task) {
        UUID id = task.operationId();
        try {
            var record = ledger.get(id);
            var identity = record.identity();
            var leader = observer.leader(identity.groupId(), List.of(identity.target()), task, false);
            activation.require(id, leader, task);
            if (leader.node().equals(identity.target())) {
                work.publishIdle(id, task, () -> ledger.update(id, before ->
                        LeadershipCompletion.resolved(before.toBuilder()
                                .fence(before.fence().withConfirmation(leader.evidence())).build()
                                .finish(TransferStage.Result.ALREADY_LEADER, TransferReason.ALREADY_LEADER))));
                return;
            }
            var target = observer.target(identity.target(), identity.groupId(), task, false);
            if (!leader.state().membership().voters().contains(identity.target().value())
                    || target.membership().configurationLogIndex()
                    != leader.state().membership().configurationLogIndex()
                    || !target.membership().configurationDigest()
                    .equals(leader.state().membership().configurationDigest())) {
                throw new TransferControlFailure(TransferReason.PRECONDITION_CHANGED);
            }
            installPrevious(identity.groupId(), leader, task);
            var intent = new TransferIntent(id, identity.target(), new ReplicaIncarnation(target.incarnation()),
                    identity.inputDigest(), TransferPurpose.TRANSFER, null);
            var response = (AdminTransferPayload.Prepared) task.send(false, () -> administration.request(
                    leader.node(), identity.groupId(), new AdminTransferCommand.Prepare(
                            intent, task.budget().remaining(false)), task.budget().rpcTimeout(false)));
            var ticket = response.ticket();
            TransferRecordCapacity.require(record, ticket);
            task.check(false);
            work.publishIdle(id, task, () -> ledger.update(id, before -> before.prepared(ticket)
                    .toBuilder().elapsedMillis(task.budget().elapsedMillis()).build()));
        } catch (TransferControlFailure failure) {
            boolean cancelled = task.cancelled();
            work.publishIdle(id, task, () -> new LeadershipCompletion(ledger).finish(id, task,
                    cancelled ? TransferStage.Result.CANCELLED_BEFORE_TRIGGER
                            : TransferStage.Result.REJECTED, failure.reason()));
        }
    }

    private void installPrevious(io.hyperraft.core.identity.GroupId group,
                                 LeadershipObserver.ConfirmedLeader leader, TransferTask task) {
        NodeId source = leader.node();
        var previous = ledger.records().stream()
                .filter(record -> record.released() && record.identity().groupId().equals(group)
                        && record.stage().ticket() != null
                        && record.stage().ticket().sourceNodeId().equals(source)
                        && record.stage().ticket().sourceIncarnation().equals(leader.evidence().incarnation())
                        && record.stage().ticket().sourceTerm() == leader.evidence().term()
                        && record.fence().proof(record.stage().ticket()) != null)
                .max(java.util.Comparator.comparingLong(record -> record.stage().ticket().sequence()));
        if (previous.isPresent()) {
            var record = previous.get();
            // This reinstalls a retained retirement proof, never a Start.
            task.send(false, () -> administration.request(source, group,
                    new AdminTransferCommand.InstallProof(record.fence().proof(record.stage().ticket())),
                    task.budget().rpcTimeout(false)));
        }
    }
}
