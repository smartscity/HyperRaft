package io.hyperraft.storage.file;

import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepTicket;
import io.hyperraft.core.governance.HostingVersion;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;
import java.util.UUID;

/**
 * Owns managed catalog enrollment, storage identity and the local ownership lease.
 *
 * <p>Only explicit initialization may migrate v1 or finish an interrupted empty
 * v2 enrollment. A used catalog cannot silently change authority or storage epoch.
 * The file catalog still owns every hosting-state publication.
 */
final class HostingCatalogEnrollment implements AutoCloseable {
    private final ClusterId cluster;
    private final NodeId node;
    private final UUID authority;
    private final boolean initialize;
    private final AtomicStorageFile marker;
    private final NodeStorageLease lease;
    private final HostingCatalogIdentity recovered;

    HostingCatalogEnrollment(NodeStorageDirectory directory, ClusterId cluster,
                             NodeId node, UUID authority, boolean initialize) {
        this.cluster = Objects.requireNonNull(cluster);
        this.node = Objects.requireNonNull(node);
        this.authority = Objects.requireNonNull(authority);
        io.hyperraft.core.governance.CanonicalGovernanceEncoding.identity(cluster.value());
        io.hyperraft.core.governance.CanonicalGovernanceEncoding.identity(node.value());
        this.initialize = initialize;
        marker = directory.file("replica-hosting.identity");
        lease = NodeStorageLease.acquire(directory.path());
        try {
            recovered = marker.exists() ? HostingCatalogIdentity.decode(marker.read(
                    HostingCatalogIdentity.MAX_BYTES)) : null;
            if (recovered != null && (!recovered.cluster().equals(cluster)
                    || !recovered.node().equals(node) || !recovered.authority().equals(authority))) {
                throw new IllegalStateException("hosting enrollment identity mismatch");
            }
            if (recovered == null && !initialize) {
                throw new IllegalStateException("hosting enrollment is missing");
            }
        } catch (RuntimeException failure) {
            lease.close();
            throw failure;
        }
    }

    HostingCatalogImage open(HostingCatalogImage image) {
        if (image != null && image.records().values().stream().anyMatch(record ->
                record.lastMutation() != null && !record.lastMutation().authorityId().equals(authority))) {
            throw new IllegalStateException("hosting mutation belongs to a different authority");
        }
        if (recovered != null) {
            if (image == null || image.formatVersion() != 2 || !cluster.equals(image.clusterId())
                    || !recovered.epoch().equals(image.version().catalogEpoch())) {
                throw new IllegalStateException("used hosting catalog missing or mismatched");
            }
            return image;
        }
        if (!initialize) {
            throw new IllegalStateException("explicit hosting initialization required");
        }
        if (image == null) {
            return null;
        }
        if (image.formatVersion() == 1) {
            return new HostingCatalogImage(2, cluster, node, new HostingVersion(UUID.randomUUID(), 1),
                    image.records());
        }
        if (!cluster.equals(image.clusterId()) || image.version().catalogRevision() != 1
                || image.records().values().stream().anyMatch(record -> record.lastMutation() != null)) {
            throw new IllegalStateException("used catalog cannot recreate missing enrollment");
        }
        return image;
    }

    HostingCatalogImage initial(java.util.Map<io.hyperraft.core.identity.GroupId,
            HostingCatalogRecord> records) {
        return new HostingCatalogImage(2, cluster, node, new HostingVersion(UUID.randomUUID(), 1), records);
    }

    void activate(HostingCatalogImage image) {
        var identity = new HostingCatalogIdentity(cluster, node, authority, image.version().catalogEpoch());
        if (recovered == null) {
            marker.replace(identity.encode());
        } else if (!recovered.equals(identity)) {
            throw new IllegalStateException("hosting activation identity mismatch");
        }
    }

    void authorize(AdminStepIntent intent, AdminStepTicket ticket) {
        if (!authority.equals(ticket.authorityId())) {
            throw new HostingCatalogFailure(HostingCatalogFailure.Reason.AUTHORITY_MISMATCH);
        }
        if (!cluster.equals(ticket.clusterId()) || !node.equals(ticket.issuerNodeId()) || !ticket.matches(intent)) {
            throw new IllegalArgumentException("foreign or mismatched hosting ticket");
        }
    }

    @Override
    public void close() {
        lease.close();
    }
}
