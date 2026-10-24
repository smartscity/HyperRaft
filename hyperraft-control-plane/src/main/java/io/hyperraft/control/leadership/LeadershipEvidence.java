package io.hyperraft.control.leadership;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import io.hyperraft.transport.rpc.AdminTransferPayload;
import java.util.List;
import java.util.UUID;

/**
 * Collects and forces exact-ticket retirement evidence without replaying elections.
 *
 * <p>Calls run on the operation's exclusive bounded worker. A missing response
 * leaves the previous durable facts intact. Only the lifecycle owner publishes
 * completion and releases governance after this collector has stopped sending.
 */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class LeadershipEvidence {
    private final LeadershipAdministration administration;
    private final LeadershipTransferLedger ledger;

    void confirmation(UUID id, LeadershipConfirmation confirmation) {
        ledger.update(id, before -> {
            TransferFence original = newer(before.fence(), confirmation);
            // One correlated higher-term proof can fence both tickets. Store it
            // once; duplicating the Leader identity would consume recovery reserve.
            return before.toBuilder().fence(original).build();
        });
    }

    void inspect(TransferTicket ticket, TransferTask task) {
        inspectEndpoint(ticket, ticket.sourceNodeId(), true, task);
        if (ticket.purpose() == TransferPurpose.TRANSFER) {
            inspectEndpoint(ticket, ticket.targetNodeId(), false, task);
        }
    }

    private void inspectEndpoint(TransferTicket ticket, NodeId endpoint, boolean source, TransferTask task) {
        try {
            task.budget().observe();
            var response = (AdminTransferPayload.Observed) task.send(true,
                    () -> administration.request(endpoint, ticket.groupId(),
                            new AdminTransferCommand.Inspect(ticket), task.budget().rpcTimeout(true)));
            var receipt = response.observation().retirement();
            if (receipt != null) {
                receipt(ticket, receipt, source);
            }
        } catch (TransferControlFailure unavailable) {
            requireStillRunning(unavailable);
        }
    }

    /**
     * Closes each endpoint at most once in this worker invocation.
     */
    void retire(TransferTicket ticket, UUID recoveryId, TransferTask task) {
        if (fence(ticket).proof(ticket) != null) {
            return;
        }
        try {
            var response = (AdminTransferPayload.Retired) task.send(true,
                    () -> administration.request(ticket.sourceNodeId(), ticket.groupId(),
                            new AdminTransferCommand.RetireSource(ticket, recoveryId, UUID.randomUUID()),
                            task.budget().rpcTimeout(true)));
            receipt(ticket, response.receipt(), true);
        } catch (TransferControlFailure unavailable) {
            requireStillRunning(unavailable);
        }
        if (ticket.purpose() == TransferPurpose.TRANSFER && fence(ticket).proof(ticket) == null) {
            try {
                var response = (AdminTransferPayload.Retired) task.send(true,
                        () -> administration.request(ticket.targetNodeId(), ticket.groupId(),
                                new AdminTransferCommand.RetireTarget(ticket, recoveryId, UUID.randomUUID()),
                                task.budget().rpcTimeout(true)));
                receipt(ticket, response.receipt(), false);
            } catch (TransferControlFailure unavailable) {
                requireStillRunning(unavailable);
            }
        }
    }

    void install(TransferTicket ticket, TransferTask task) {
        var proof = fence(ticket).proof(ticket);
        if (proof != null) {
            try {
                task.send(true, () -> administration.request(ticket.sourceNodeId(), ticket.groupId(),
                        new AdminTransferCommand.InstallProof(proof), task.budget().rpcTimeout(true)));
            } catch (TransferControlFailure unavailable) {
                requireStillRunning(unavailable);
            }
        }
    }

    List<TransferTicket> tickets(UUID id) {
        var record = ledger.get(id);
        if (record.stage().ticket() == null) {
            return List.of();
        }
        return record.recovery().election() == null ? List.of(record.stage().ticket())
                : List.of(record.stage().ticket(), record.recovery().election().ticket());
    }

    TransferFence fence(TransferTicket ticket) {
        var record = ledger.get(ticket.operationId());
        return ticket.purpose() == TransferPurpose.TRANSFER ? record.fence()
                : record.fence().confirmation() == null ? record.recovery().election().fence()
                : newer(record.recovery().election().fence(), record.fence().confirmation());
    }

    private void receipt(TransferTicket ticket, TransferReceipt receipt, boolean source) {
        ledger.update(ticket.operationId(), before -> {
            TransferFence previous = ticket.purpose() == TransferPurpose.TRANSFER ? before.fence()
                    : before.recovery().election().fence();
            // A retained sufficient fact must not be replaced with less specific
            // history after an endpoint restarts or forgets a bounded receipt.
            if (previous.proof(ticket) != null) {
                return before;
            }
            TransferFence next = source ? previous.withSource(receipt, ticket)
                    : previous.withTarget(receipt, ticket);
            if (ticket.purpose() == TransferPurpose.TRANSFER) {
                return before.toBuilder().fence(next).build();
            }
            var recovery = before.recovery();
            var election = recovery.election();
            return before.toBuilder().recovery(new TransferRecovery(
                    new TransferRecovery.Election(election.ticket(), election.sendState(), next),
                    recovery.latest(), recovery.attemptCount())).build();
        });
    }

    private static TransferFence newer(TransferFence previous, LeadershipConfirmation confirmation) {
        return previous.confirmation() == null || previous.confirmation().term() <= confirmation.term()
                ? previous.withConfirmation(confirmation) : previous;
    }

    private static void requireStillRunning(TransferControlFailure failure) {
        if (failure.reason() == TransferReason.CONTROL_STOPPED) {
            throw failure;
        }
    }
}
