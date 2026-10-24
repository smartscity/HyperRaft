package io.hyperraft.storage.file;

import io.hyperraft.core.governance.HostingMutation;
import io.hyperraft.core.governance.HostingState;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import java.util.Objects;

/**
 * One immutable local hosting authorization and its latest durable provenance.
 *
 * <p>The seed is for recovery only. An active record does not certify that its
 * Replica has completed recovery or belongs to the effective Raft configuration.
 */
record HostingCatalogRecord(boolean active, boolean typed, GroupMembershipConfig seed,
                            long configurationLogIndex, HostingMutation lastMutation,
                            boolean genesisVerified, long admissionAfterConfigurationIndex) {
    HostingCatalogRecord(boolean active, boolean typed, GroupMembershipConfig seed,
                         long configurationLogIndex, HostingMutation lastMutation) {
        this(active, typed, seed, configurationLogIndex, lastMutation, false, -1);
    }

    HostingCatalogRecord {
        Objects.requireNonNull(seed, "seed");
        if (admissionAfterConfigurationIndex < -1
                || genesisVerified && configurationLogIndex != 0
                || admissionAfterConfigurationIndex >= 0 && !genesisVerified
                || configurationLogIndex < 0
                || lastMutation != null && active != (lastMutation.effect() == HostingMutation.Effect.HOSTED)) {
            throw new IllegalArgumentException("hosting record and provenance disagree");
        }
    }

    HostingState state() {
        return active ? HostingState.HOSTED
                : lastMutation != null && lastMutation.effect() == HostingMutation.Effect.CLEANED
                ? HostingState.CLEANED : HostingState.TOMBSTONED;
    }
}
