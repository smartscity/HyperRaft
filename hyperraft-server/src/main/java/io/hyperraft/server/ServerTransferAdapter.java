package io.hyperraft.server;

import io.hyperraft.runtime.replica.ReplicaTransfers;
import io.hyperraft.transport.rpc.AdminPayload;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import io.hyperraft.transport.rpc.AdminTransferPayload;
import java.util.concurrent.CompletionStage;

/**
 * Maps Admin ticket commands to the Replica's bounded owner mailbox.
 *
 * <p>No adapter retries, waits on a future, persists Raft state, or declares an
 * election successful from the acceptance of a Start request.
 */
final class ServerTransferAdapter {
    private ServerTransferAdapter() {}

    static CompletionStage<? extends AdminPayload> dispatch(
            ReplicaTransfers owner, AdminTransferCommand command) {
        return switch (command) {
            case AdminTransferCommand.Prepare prepare -> owner.prepare(
                    prepare.intent(), prepare.remainingBudget()).thenApply(AdminTransferPayload.Prepared::new);
            case AdminTransferCommand.Start start -> owner.start(
                    start.ticket(), start.remainingBudget()).thenApply(AdminTransferPayload.Observed::new);
            case AdminTransferCommand.Inspect inspect -> owner.inspect(
                    inspect.ticket()).thenApply(AdminTransferPayload.Observed::new);
            case AdminTransferCommand.RetireSource retire -> owner.retireSource(
                    retire.ticket(), retire.recoveryAttemptId(), retire.nonce())
                    .thenApply(AdminTransferPayload.Retired::new);
            case AdminTransferCommand.RetireTarget retire -> owner.retireTarget(
                    retire.ticket(), retire.recoveryAttemptId(), retire.nonce())
                    .thenApply(AdminTransferPayload.Retired::new);
            case AdminTransferCommand.Confirm confirm -> owner.confirm(
                    confirm.nonce(), confirm.minTermExclusive(), confirm.configurationLogIndex(),
                    confirm.configurationDigest(), confirm.remainingBudget())
                    .thenApply(AdminTransferPayload.Confirmed::new);
            case AdminTransferCommand.PrepareRevalidation prepare -> owner.prepareRevalidation(
                    prepare.original(), prepare.recoveryAttemptId(), prepare.remainingBudget())
                    .thenApply(AdminTransferPayload.Prepared::new);
            case AdminTransferCommand.Revalidate revalidate -> owner.revalidate(
                    revalidate.ticket(), revalidate.remainingBudget()).thenApply(AdminTransferPayload.Observed::new);
            case AdminTransferCommand.InstallProof install -> owner.install(
                    install.proof()).thenApply(AdminTransferPayload.Observed::new);
        };
    }
}
