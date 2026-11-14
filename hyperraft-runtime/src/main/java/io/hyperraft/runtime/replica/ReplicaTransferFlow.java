package io.hyperraft.runtime.replica;

import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.core.membership.model.MembershipDigest;
import io.hyperraft.core.protocol.TicketedTimeoutNow;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.runtime.replica.transfer.SourceTransferSlot;
import io.hyperraft.runtime.replica.transfer.TargetTransferGate;
import io.hyperraft.runtime.replica.transfer.TransferFailure;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

/**
 * Routes typed transfer commands between their bounded owners.
 *
 * <p>Slots own source intent state, the target gate owns consumption, ReadIndex
 * owns quorum, and ElectionFlow owns durable elections. This adapter runs only
 * on the existing Replica serial dispatcher and retains no second state machine.
 */
@RequiredArgsConstructor
final class ReplicaTransferFlow {
    private final ReplicaTransfers requests;
    private final SourceTransferSlot source;
    private final TargetTransferGate target;
    private final TransferPreconditions preconditions;
    private final TransferQuorumProbe quorum;
    private final LeaderReplicationFlow leader;
    private final ReplicaPeerChannel peers;
    private final ElectionFlow elections;
    private final ReplicaElection election;
    private final java.util.function.BooleanSupplier membershipBlocked;

    void start() {
        requests.open();
    }

    ReplicaTransfers requests() {
        return requests;
    }

    boolean blocked() {
        return source.blocked() || quorum.active();
    }

    long nextDeadlineNanos() {
        return Math.min(source.nextDeadlineNanos(), quorum.nextDeadlineNanos());
    }

    boolean tick(long now) {
        source.expire(now);
        boolean worked = quorum.tick(now);
        var command = requests.poll();
        if (command != null) {
            try {
                execute(command, now);
            } catch (RuntimeException failure) {
                command.result().completeExceptionally(failure);
                if (!(failure instanceof TransferFailure)
                        && !(failure instanceof IllegalArgumentException)) {
                    // In particular, failed election persistence must fail the
                    // Replica; it is not an ordinary rejected management request.
                    throw failure;
                }
            }
            worked = true;
        }
        TransferTicket ticket = source.catchingUp();
        if (ticket == null) {
            return worked;
        }
        try {
            preconditions.source(ticket);
        } catch (TransferFailure changed) {
            source.stopAdvancing(ticket);
            return true;
        }
        long barrier = source.barrier(ticket);
        if (leader.caughtUp(ticket.targetNodeId(), barrier) && source.claimTrigger(ticket, now)) {
            // Claim precedes even an immediately failed send; never retry a semantic trigger.
            try {
                peers.timeoutNow(new TicketedTimeoutNow(ticket, barrier));
            } catch (RuntimeException sendFailure) {
                // The claim remains possibly sent. A send failure does not
                // justify replay, nor does it invalidate local durable Raft state.
            }
            return true;
        }
        return worked;
    }

    private void execute(ReplicaTransfers.Command<?> command, long now) {
        switch (command) {
            case ReplicaTransfers.Prepare prepare -> prepare(prepare);
            case ReplicaTransfers.Confirm confirm -> confirm(confirm);
            case ReplicaTransfers.PrepareRecovery recovery -> prepareRecovery(recovery);
            case ReplicaTransfers.Start start -> {
                requireMembershipIdle();
                requirePurpose(start.ticket(), TransferPurpose.TRANSFER);
                preconditions.source(start.ticket());
                source.start(start.ticket(), now, leader.lastIndex(), remaining(start.deadline(), now));
                leader.sendAll();
                start.result().complete(source.inspect(start.ticket(), now));
            }
            case ReplicaTransfers.Revalidate revalidate -> {
                requireMembershipIdle();
                requirePurpose(revalidate.ticket(), TransferPurpose.REVALIDATE_TERM);
                preconditions.source(revalidate.ticket());
                source.start(revalidate.ticket(), now, leader.lastIndex(),
                        remaining(revalidate.deadline(), now));
                if (source.claimTrigger(revalidate.ticket(), now)) {
                    elections.revalidateLeadership();
                }
                revalidate.result().complete(source.inspect(revalidate.ticket(), now));
            }
            case ReplicaTransfers.Inspect inspect -> inspect.result().complete(
                    preconditions.identity().nodeId().equals(inspect.ticket().sourceNodeId())
                            ? source.inspect(inspect.ticket(), now) : target.inspect(inspect.ticket()));
            case ReplicaTransfers.Retire retire -> retire(retire);
            case ReplicaTransfers.Install install -> {
                source.install(install.proof());
                install.result().complete(source.inspect(install.proof().ticket(), now));
            }
        }
    }

    private void prepare(ReplicaTransfers.Prepare command) {
        requireMembershipIdle();
        var actual = preconditions.leader();
        if (!actual.isVoter(command.intent().targetNodeId())
                || command.intent().targetNodeId().equals(preconditions.identity().nodeId())) {
            throw TransferPreconditions.changed();
        }
        quorum.begin(UUID.randomUUID(), command.deadline(), command.result(), confirmation -> {
            long now = System.nanoTime();
            command.result().complete(source.prepare(command.intent(), confirmation,
                    now, remaining(command.deadline(), now)));
        });
    }

    private void confirm(ReplicaTransfers.Confirm command) {
        var actual = preconditions.leader();
        if (preconditions.term() <= command.minTerm()
                || command.configurationIndex() != null
                && (actual.configurationLogIndex() != command.configurationIndex()
                || !MembershipDigest.of(actual).equals(command.configurationDigest()))) {
            throw TransferPreconditions.changed();
        }
        quorum.begin(command.nonce(), command.deadline(), command.result(), command.result()::complete);
    }

    private void prepareRecovery(ReplicaTransfers.PrepareRecovery command) {
        requireMembershipIdle();
        var identity = preconditions.identity();
        if (!identity.contains(command.original())
                || !identity.nodeId().equals(command.original().sourceNodeId())
                || !identity.incarnation().equals(command.original().sourceIncarnation())
                || command.original().sourceTerm() != preconditions.term()) {
            throw TransferPreconditions.changed();
        }
        var intent = new TransferIntent(command.original().operationId(), identity.nodeId(),
                identity.incarnation(), TransferIntent.digest(identity.clusterId(), identity.groupId(),
                identity.nodeId(), TransferPurpose.REVALIDATE_TERM),
                TransferPurpose.REVALIDATE_TERM, command.recoveryId());
        quorum.begin(UUID.randomUUID(), command.deadline(), command.result(), confirmation -> {
            long now = System.nanoTime();
            command.result().complete(source.prepareRecovery(command.original(), intent,
                    confirmation, now, remaining(command.deadline(), now)));
        });
    }

    private void retire(ReplicaTransfers.Retire command) {
        if (command.source()) {
            command.result().complete(source.retire(
                    command.ticket(), command.recoveryId(), command.nonce()));
        } else {
            // The gate may return retained consumption after the term/config changed.
            // Only creation of new NOT_CONSUMED evidence needs current eligibility.
            var retained = target.inspect(command.ticket());
            if (retained.reason() != io.hyperraft.core.leadership.TransferObservation.Reason.INSTANCE_CHANGED
                    && retained.phase() == io.hyperraft.core.leadership.TransferObservation.Phase.UNKNOWN) {
                preconditions.target(command.ticket());
            }
            command.result().complete(target.retire(command.ticket(), command.recoveryId(),
                    command.nonce(), election.currentTerm(), election.leaderId()));
        }
    }

    void onTimeoutNow(PeerRequest<TicketedTimeoutNow> request) {
        TransferTicket ticket = request.payload().ticket();
        try {
            requirePurpose(ticket, TransferPurpose.TRANSFER);
            if (!request.source().equals(ticket.sourceNodeId())
                    || source.blocksTrigger(ticket.sourceTerm())
                    || membershipBlocked.getAsBoolean()
                    || quorum.active() || !elections.canAcceptTransfer(ticket.sourceNodeId(),
                    ticket.sourceTerm(), request.payload().barrierIndex())) {
                return;
            }
            preconditions.target(ticket);
            target.consume(ticket, election.currentTerm(), election.leaderId());
            elections.transferElection();
        } catch (TransferFailure rejected) {
            // A stale or retired control packet never terminates the Raft replica.
        }
    }

    Map<String, Long> barriers() {
        TransferTicket ticket = source.catchingUp();
        return ticket == null ? Map.of()
                : Map.of(ticket.targetNodeId().value(), source.barrier(ticket));
    }

    void stop(Throwable cause) {
        quorum.stop(cause);
        requests.close(cause);
    }

    private static long remaining(long deadline, long now) {
        long remaining = deadline - now;
        if (remaining <= 0) {
            throw new TransferFailure(TransferFailure.Reason.TICKET_EXPIRED);
        }
        return remaining;
    }

    private static void requirePurpose(TransferTicket ticket, TransferPurpose purpose) {
        if (ticket.purpose() != purpose) {
            throw new TransferFailure(TransferFailure.Reason.INVALID_TICKET);
        }
    }

    private void requireMembershipIdle() {
        if (membershipBlocked.getAsBoolean()) {
            throw new TransferFailure(TransferFailure.Reason.OPERATION_CONFLICT);
        }
    }
}
