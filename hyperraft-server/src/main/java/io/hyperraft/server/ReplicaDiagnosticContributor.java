package io.hyperraft.server;

import io.hyperraft.observability.diagnostic.DiagnosticContributor;
import io.hyperraft.observability.diagnostic.GroupDiagnostic;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;

import java.util.Objects;

/**
 * Adapts the Replica's already published immutable view to diagnostics.
 *
 * <p>HTTP callers never enter the Replica dispatcher or read storage files.
 */
final class ReplicaDiagnosticContributor implements DiagnosticContributor {
    private final ReplicaRuntime replica;

    ReplicaDiagnosticContributor(ReplicaRuntime replica) {
        this.replica = Objects.requireNonNull(replica, "replica");
    }

    @Override
    public GroupDiagnostic snapshot() {
        ReplicaView view = replica.view();
        return new GroupDiagnostic(
                view.groupId().value(), view.role().name(),
                view.leaderId() == null ? null : view.leaderId().value(),
                view.currentTerm(), view.lastLogIndex(), view.commitIndex(),
                view.running(), view.failure() != null);
    }
}
