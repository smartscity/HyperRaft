package io.hyperraft.storage.file;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import io.hyperraft.core.governance.HostingVersion;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.Map;
import java.util.Objects;

/**
 * Whole immutable catalog image; version and mutation records publish together.
 *
 * <p>Version one has no storage epoch or attribution. Version two is bound to
 * Cluster and Node identities and preserves its epoch across ordinary restart.
 */
record HostingCatalogImage(int formatVersion, ClusterId clusterId, NodeId nodeId,
                           HostingVersion version, Map<GroupId, HostingCatalogRecord> records) {
    static final int MAX_GROUPS = 16_384;

    HostingCatalogImage {
        Objects.requireNonNull(nodeId, "nodeId");
        records = Map.copyOf(records);
        if (records.size() > MAX_GROUPS) {
            throw new HostingCatalogFailure(HostingCatalogFailure.Reason.CAPACITY_EXCEEDED);
        }
        if (formatVersion != 1 && formatVersion != 2
                || formatVersion == 1 && (clusterId != null || version != null)
                || formatVersion == 2 && (clusterId == null || version == null)) {
            throw new IllegalArgumentException("invalid hosting image identity or bounds");
        }
        if (formatVersion == 2) {
            CanonicalGovernanceEncoding.identity(clusterId.value());
            CanonicalGovernanceEncoding.identity(nodeId.value());
            if (version.catalogRevision() < 1) {
                throw new IllegalArgumentException("managed catalog revision starts at one");
            }
        }
        for (var entry : records.entrySet()) {
            CanonicalGovernanceEncoding.identity(entry.getKey().value());
            var record = entry.getValue();
            if (!record.seed().participants().contains(nodeId)
                    && record.admissionAfterConfigurationIndex() < 0
                    || record.lastMutation() != null && (formatVersion != 2
                    || record.lastMutation().publishedRevision() > version.catalogRevision())) {
                throw new IllegalArgumentException("invalid hosting record scope or revision");
            }
        }
    }
}
