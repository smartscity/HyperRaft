package io.hyperraft.control.api;

import io.hyperraft.control.observation.ControlReadModel;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.util.Map;
import java.util.Objects;

/**
 * Authorizes S1 reads before touching the coalesced observation cache.
 *
 * <p>The returned admission hint is not a mutation precondition. This adapter
 * exposes no election or recovery action through a read request.
 */
public final class ReplicaStateApi {
    private final ControlReadModel reads;
    private final AuthorizationPolicy authorization;
    private final ClusterId clusterId;

    public ReplicaStateApi(ControlReadModel reads, AuthorizationPolicy authorization,
                           ClusterId clusterId) {
        this.reads = Objects.requireNonNull(reads);
        this.authorization = Objects.requireNonNull(authorization);
        this.clusterId = Objects.requireNonNull(clusterId);
    }

    Map<String, Object> read(GroupId group, Map<String, String> query, ControlPrincipal principal) {
        authorization.require(principal, Permission.GROUP_READ,
                new ControlResource.Group(clusterId, group));
        return reads.replicaState(group).page(clusterId.value(), query);
    }

    Map<String, Object> capabilities(ControlPrincipal principal) {
        authorization.require(principal, Permission.CLUSTER_READ,
                new ControlResource.Cluster(clusterId));
        return Map.of("schemaVersion", 1, "clusterId", clusterId.value(),
                "control", Map.of("replica-state-v1", "SUPPORTED",
                        "transfer-ticket-v1", "UNSUPPORTED",
                        "transfer-retirement-v1", "UNSUPPORTED",
                        "leadership-confirmation-v1", "UNSUPPORTED",
                        "leadership-revalidation-v1", "UNSUPPORTED"),
                "nodes", reads.capabilities());
    }
}
