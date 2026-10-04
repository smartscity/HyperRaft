package io.hyperraft.observability.diagnostic;

/**
 * Supplies an immutable Group view without entering its protocol owner.
 *
 * <p>Contributors read only already published state; HTTP callers must never
 * schedule, lock, or wait on a Replica to produce this snapshot.
 */
@FunctionalInterface
public interface DiagnosticContributor {
    GroupDiagnostic snapshot();
}
