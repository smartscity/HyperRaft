package io.hyperraft.transport.rpc;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.util.Objects;

/**
 * Correlated control request addressed to one Node and one Group.
 */
public record AdminRequest(long requestId, ClusterId clusterId, GroupId groupId,
                           Endpoint replyEndpoint, AdminCommand command) {
    public AdminRequest {
        if (requestId < 1) {
            throw new IllegalArgumentException("requestId");
        }
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(replyEndpoint, "replyEndpoint");
        Objects.requireNonNull(command, "command");
        if (command instanceof AdminGovernanceCommand governance) {
            var ticket = switch (governance) {
                case AdminGovernanceCommand.Observe ignored -> null;
                case AdminGovernanceCommand.Prepare prepare ->
                        io.hyperraft.core.governance.AdminStepTicket.issued(prepare.intent(), 1);
                case AdminGovernanceCommand.Start start -> start.ticket();
                case AdminGovernanceCommand.Inspect inspect -> inspect.ticket();
                case AdminGovernanceCommand.Retire retire -> retire.ticket();
            };
            if (ticket != null && (!ticket.clusterId().equals(clusterId) || !ticket.groupId().equals(groupId))) {
                throw new IllegalArgumentException("governed ticket and envelope disagree");
            }
        }
        if (command instanceof AdminTransferCommand transfer) {
            io.hyperraft.core.leadership.TransferTicket ticket = switch (transfer) {
                case AdminTransferCommand.Prepare prepare -> {
                    if (!prepare.intent().inputDigest().equals(
                            io.hyperraft.core.leadership.TransferIntent.digest(clusterId, groupId,
                                    prepare.intent().targetNodeId(), prepare.intent().purpose()))) {
                        throw new IllegalArgumentException("transfer input and envelope disagree");
                    }
                    yield null;
                }
                case AdminTransferCommand.Confirm ignored -> null;
                case AdminTransferCommand.Start start -> start.ticket();
                case AdminTransferCommand.Inspect inspect -> inspect.ticket();
                case AdminTransferCommand.RetireSource retire -> retire.ticket();
                case AdminTransferCommand.RetireTarget retire -> retire.ticket();
                case AdminTransferCommand.PrepareRevalidation prepare -> prepare.original();
                case AdminTransferCommand.Revalidate revalidate -> revalidate.ticket();
                case AdminTransferCommand.InstallProof install -> install.proof().ticket();
            };
            if (ticket != null && (!ticket.clusterId().equals(clusterId) || !ticket.groupId().equals(groupId))) {
                throw new IllegalArgumentException("transfer ticket and envelope disagree");
            }
        }
    }
}
