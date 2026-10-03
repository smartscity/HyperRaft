package io.hyperraft.runtime.recovery;

import io.hyperraft.storage.election.ElectionMetadata;

import java.util.Objects;

/**
 * Validated, immutable handoff from startup replay to Replica and apply owners.
 *
 * <p>The applied position records successful replay, including Raft NO_OP entries.
 */
public record RecoveryResult(
        ElectionMetadata election,
        long lastIndex,
        long lastTerm,
        long commitIndex,
        long appliedIndex) {
    public RecoveryResult {
        Objects.requireNonNull(election, "election");
        if (lastIndex < 0
                || lastTerm < 0
                || commitIndex < 0
                || commitIndex > lastIndex
                || appliedIndex < 0
                || appliedIndex != commitIndex
                || election.currentTerm() < lastTerm) {
            throw new IllegalArgumentException("invalid recovered Replica state");
        }
    }
}
