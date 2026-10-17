package io.hyperraft.control.api;

import io.hyperraft.control.observation.ControlReadModel;
import io.hyperraft.control.observation.InventoryQuery;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.control.observation.NodeTelemetry;
import io.hyperraft.control.observation.NodeTelemetryCache;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.List;
import java.util.Map;

/**
 * Maps the additive inventory routes to authorized, sampled read views.
 *
 * <p>The old ID-list endpoints keep their response shape. Authorization occurs
 * before a cache access can schedule remote observation work.
 */
public final class InventoryApi {
    private final ControlReadModel reads;
    private final AuthorizationPolicy authorization;
    private final ControlResource.Cluster cluster;
    private final NodeTelemetryCache telemetry;

    public InventoryApi(ControlReadModel reads, AuthorizationPolicy authorization,
                        ClusterId clusterId) {
        this(reads, authorization, clusterId, new NodeTelemetryCache(node ->
                NodeTelemetry.unavailable(node.value(), NodeTelemetry.Availability.NOT_CONFIGURED)));
    }

    public InventoryApi(ControlReadModel reads, AuthorizationPolicy authorization,
                        ClusterId clusterId, NodeTelemetryCache telemetry) {
        this.reads = java.util.Objects.requireNonNull(reads, "reads");
        this.authorization = java.util.Objects.requireNonNull(authorization, "authorization");
        cluster = new ControlResource.Cluster(clusterId);
        this.telemetry = java.util.Objects.requireNonNull(telemetry, "telemetry");
    }

    Map<String, Object> read(String method, List<String> path,
                             Map<String, String> query, ControlPrincipal principal) {
        if (!method.equals("GET")) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        if (path.size() == 3 && path.get(1).equals("nodes")) {
            NodeId node = new NodeId(path.get(2));
            authorization.require(principal, Permission.NODE_READ,
                    new ControlResource.Node(cluster.clusterId(), node));
            if (!reads.containsNode(node)) {
                throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
            }
            if (!query.isEmpty()) {
                throw new IllegalArgumentException("Node summary takes no query");
            }
            var snapshot = reads.snapshot();
            Map<String, Object> result = new LinkedHashMap<>(snapshot.coverage());
            result.put("node", snapshot.nodes().stream()
                    .filter(row -> row.nodeId().equals(node.value())).findFirst().orElseThrow());
            return result;
        }
        if (path.size() == 4 && path.get(1).equals("nodes") && path.get(3).equals("telemetry")) {
            return telemetry(new NodeId(path.get(2)), query, principal);
        }
        if (path.size() != 2) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        return switch (path.get(1)) {
            case "summary" -> {
                authorization.require(principal, Permission.CLUSTER_READ, cluster);
                if (!query.isEmpty()) {
                    throw new IllegalArgumentException("summary takes no query");
                }
                yield reads.snapshot().summary();
            }
            case "nodes" -> {
                authorization.require(principal, Permission.NODE_READ, cluster);
                InventoryQuery selection = InventoryQuery.parse(query, true);
                yield selection.nodes(reads.snapshot());
            }
            case "groups" -> {
                authorization.require(principal, Permission.GROUP_READ, cluster);
                InventoryQuery selection = InventoryQuery.parse(query, false);
                yield selection.groups(reads.snapshot());
            }
            default -> throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        };
    }

    private static String metricPrefix(String prefix) {
        return prefix.equals("queue") ? "hyperraft_runtime_" : "hyperraft_" + prefix + "_";
    }

    private Map<String, Object> telemetry(NodeId node, Map<String, String> query,
                                          ControlPrincipal principal) {
        ControlResource.Node resource = new ControlResource.Node(cluster.clusterId(), node);
        authorization.require(principal, Permission.NODE_READ, resource);
        authorization.require(principal, Permission.DIAGNOSTICS_READ, resource);
        if (!reads.containsNode(node)) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        if (!Set.of("section", "offset", "limit", "prefix").containsAll(query.keySet())) {
            throw new IllegalArgumentException("unknown telemetry query");
        }
        String section = query.getOrDefault("section", "groups");
        String prefix = query.getOrDefault("prefix", "all");
        int offset = Integer.parseInt(query.getOrDefault("offset", "0"));
        int limit = Integer.parseInt(query.getOrDefault("limit", "20"));
        if (!Set.of("groups", "metrics").contains(section)
                || !Set.of("all", "storage", "queue", "snapshot", "recovery", "client", "raft", "replication").contains(prefix)
                || offset < 0 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("invalid telemetry query");
        }
        NodeTelemetry sample = telemetry.read(node);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("nodeId", sample.nodeId());
        result.put("collectedAt", sample.collectedAt());
        result.put("availability", sample.availability().name());
        result.put("health", sample.health().name());
        result.put("metricsTruncated", sample.metricsTruncated());
        result.put("offset", offset);
        result.put("limit", limit);
        if (section.equals("groups")) {
            var groups = sample.groups().stream()
                    .sorted(java.util.Comparator.comparing(NodeTelemetry.Group::groupId)).toList();
            result.put("groups", groups.stream().skip(offset).limit(limit).toList());
            result.put("total", groups.size());
        } else {
            var metrics = sample.metrics().stream()
                    .filter(metric -> prefix.equals("all") || metric.name().startsWith(metricPrefix(prefix)))
                    .sorted(java.util.Comparator.comparing(NodeTelemetry.Metric::name)
                            .thenComparing(metric -> new java.util.TreeMap<>(metric.labels()).toString())).toList();
            result.put("metrics", metrics.stream().skip(offset).limit(limit).toList());
            result.put("total", metrics.size());
        }
        return result;
    }
}
