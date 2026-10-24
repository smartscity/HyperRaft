package io.hyperraft.control.leadership;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.transport.rpc.AdminPayload;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import io.hyperraft.transport.rpc.AdminTransferPayload;

/**
 * Checks reply identity and nonce before remote evidence can enter the journal.
 */
final class TransferResponseVerifier {
    private TransferResponseVerifier() {}

    static void verify(ClusterId cluster, GroupId group, NodeId endpoint,
                       AdminTransferCommand command, AdminPayload payload) {
        boolean valid = switch (command) {
            case AdminTransferCommand.Prepare prepare ->
                    payload instanceof AdminTransferPayload.Prepared prepared
                            && scope(prepared.ticket(), cluster, group)
                            && prepared.ticket().sourceNodeId().equals(endpoint)
                            && prepared.ticket().intent().equals(prepare.intent());
            case AdminTransferCommand.Start start -> observed(payload, start.ticket());
            case AdminTransferCommand.Inspect inspect -> observed(payload, inspect.ticket())
                    && inspectionEndpoint((AdminTransferPayload.Observed) payload, endpoint);
            case AdminTransferCommand.Revalidate revalidate -> observed(payload, revalidate.ticket());
            case AdminTransferCommand.InstallProof install -> observed(payload, install.proof().ticket());
            case AdminTransferCommand.RetireSource retire ->
                    payload instanceof AdminTransferPayload.Retired retired
                            && retired.receipt().ticket().equals(retire.ticket())
                            && retired.receipt().recoveryAttemptId().equals(retire.recoveryAttemptId())
                            && retired.receipt().nonce().equals(retire.nonce())
                            && endpoint.equals(retire.ticket().sourceNodeId())
                            && sourceKind(retired.receipt().kind());
            case AdminTransferCommand.RetireTarget retire ->
                    payload instanceof AdminTransferPayload.Retired retired
                            && retired.receipt().ticket().equals(retire.ticket())
                            && retired.receipt().recoveryAttemptId().equals(retire.recoveryAttemptId())
                            && retired.receipt().nonce().equals(retire.nonce())
                            && endpoint.equals(retire.ticket().targetNodeId())
                            && targetKind(retired.receipt().kind());
            case AdminTransferCommand.Confirm confirm ->
                    payload instanceof AdminTransferPayload.Confirmed confirmed
                            && confirmed.confirmation().clusterId().equals(cluster)
                            && confirmed.confirmation().groupId().equals(group)
                            && confirmed.confirmation().leaderId().equals(endpoint)
                            && confirmed.confirmation().nonce().equals(confirm.nonce())
                            && confirmed.confirmation().term() > confirm.minTermExclusive()
                            && (confirm.configurationLogIndex() == null
                            || confirmed.confirmation().configurationLogIndex() == confirm.configurationLogIndex()
                            && confirmed.confirmation().configurationDigest().equals(confirm.configurationDigest()));
            case AdminTransferCommand.PrepareRevalidation prepare ->
                    payload instanceof AdminTransferPayload.Prepared prepared
                            && scope(prepared.ticket(), cluster, group)
                            && prepared.ticket().operationId().equals(prepare.original().operationId())
                            && prepared.ticket().purpose() == TransferPurpose.REVALIDATE_TERM
                            && prepared.ticket().sourceNodeId().equals(endpoint)
                            && prepared.ticket().sourceNodeId().equals(prepare.original().sourceNodeId())
                            && prepared.ticket().sourceTerm() == prepare.original().sourceTerm()
                            && prepared.ticket().sourceIncarnation().equals(prepare.original().sourceIncarnation())
                            && prepared.ticket().recoveryAttemptId().equals(prepare.recoveryAttemptId());
        };
        if (!valid) {
            throw new TransferControlFailure(TransferReason.UNKNOWN_OUTCOME);
        }
    }

    private static boolean observed(AdminPayload payload, TransferTicket ticket) {
        return payload instanceof AdminTransferPayload.Observed observed
                && observed.observation().ticket().equals(ticket);
    }

    private static boolean scope(TransferTicket ticket, ClusterId cluster, GroupId group) {
        return ticket.clusterId().equals(cluster) && ticket.groupId().equals(group);
    }

    private static boolean inspectionEndpoint(AdminTransferPayload.Observed payload, NodeId endpoint) {
        var observation = payload.observation();
        var ticket = observation.ticket();
        boolean source = endpoint.equals(ticket.sourceNodeId());
        if (!source && !endpoint.equals(ticket.targetNodeId())) {
            return false;
        }
        var receipt = observation.retirement();
        return receipt == null || (source ? sourceKind(receipt.kind()) : targetKind(receipt.kind()));
    }

    static boolean sourceKind(TransferReceipt.Kind kind) {
        return kind == TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER
                || kind == TransferReceipt.Kind.SOURCE_CLOSED_TRIGGER_POSSIBLE
                || kind == TransferReceipt.Kind.SOURCE_INSTANCE_CHANGED
                || kind == TransferReceipt.Kind.RETIRED_UNKNOWN_HISTORY;
    }

    static boolean targetKind(TransferReceipt.Kind kind) {
        return kind == TransferReceipt.Kind.TARGET_CLOSED_NOT_CONSUMED
                || kind == TransferReceipt.Kind.TARGET_CONSUMED
                || kind == TransferReceipt.Kind.TARGET_INSTANCE_CHANGED
                || kind == TransferReceipt.Kind.RETIRED_UNKNOWN_HISTORY;
    }
}
