package io.hyperraft.control.observation;

import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

/**
 * One immutable inventory read used consistently for summary, sorting and paging.
 *
 * <p>Exact aggregate counts are absent until every configured Group has a fresh,
 * complete, stable and committed membership sample. Freshness never extends the
 * lifetime of the stored sample. Inventory completeness is a separate attestation.
 */
public final class InventorySnapshot {
    private final ControlInventory inventory;
    private final Map<GroupId, ObservedGroup> samples;
    private final Instant now;
    private final boolean refreshing;
    private final List<GroupRow> groups;

    InventorySnapshot(ControlInventory inventory, Map<GroupId, ObservedGroup> samples,
                      Instant now, boolean refreshing) {
        this.inventory = inventory;
        this.samples = samples;
        this.now = now;
        this.refreshing = refreshing;
        groups = inventory.groups().stream().map(this::groupRow).toList();
    }

    public List<GroupRow> groups() {
        return groups;
    }

    public List<NodeRow> nodes() {
        boolean exact = countsComplete();
        Map<NodeId, NodeCounts> counts = new HashMap<>();
        for (NodeId node : inventory.nodes()) {
            counts.put(node, new NodeCounts(exact));
        }
        for (ObservedGroup group : samples.values()) {
            if (!fresh(group)) {
                continue;
            }
            group.hostedNodes().forEach(node -> {
                NodeCounts value = counts.get(node);
                if (value != null) {
                    value.hosted++;
                    value.observeHealth(group.health(), group.stoppedNodes().contains(node));
                }
            });
            group.voters().forEach(node -> {
                if (counts.containsKey(node)) {
                    counts.get(node).voters++;
                }
            });
            group.learners().forEach(node -> {
                if (counts.containsKey(node)) {
                    counts.get(node).learners++;
                }
            });
            NodeCounts leader = counts.get(group.leader());
            if (leader != null) {
                leader.leaders++;
            }
        }
        List<NodeRow> result = new ArrayList<>();
        for (NodeId node : inventory.nodes()) {
            NodeCounts count = counts.get(node);
            var endpoint = inventory.registry().nodes().get(node).endpoint();
            result.add(new NodeRow(node.value(), endpoint.host() + ":" + endpoint.port(),
                    inventory.intents().state(node).name(), count.health,
                    exact ? count.hosted : null, exact ? count.voters : null,
                    exact ? count.learners : null, exact ? count.leaders : null));
        }
        return List.copyOf(result);
    }

    public Map<String, Object> summary() {
        boolean exact = countsComplete();
        Map<String, Object> view = new LinkedHashMap<>(coverage());
        view.put("clusterId", inventory.clusterId().value());
        view.put("nodeCount", inventory.nodes().size());
        view.put("groupCount", inventory.groups().size());
        view.put("leaderCount", exact ? groups.stream().filter(row -> row.leader() != null).count() : null);
        view.put("voterCount", exact ? groups.stream().mapToLong(GroupRow::voterCount).sum() : null);
        view.put("learnerCount", exact ? groups.stream().mapToLong(GroupRow::learnerCount).sum() : null);
        view.put("unhealthyGroups", groups.stream().allMatch(row -> !row.stale() && row.complete())
                ? groups.stream().filter(row ->
                row.health() == ObservationHealth.DEGRADED
                        || row.health() == ObservationHealth.UNHEALTHY).count() : null);
        view.put("unknownGroups", groups.stream().filter(row -> row.health() == ObservationHealth.UNKNOWN).count());
        view.put("health", groups.stream().anyMatch(row -> row.health() == ObservationHealth.UNKNOWN)
                ? ObservationHealth.UNKNOWN : groups.stream().allMatch(row -> row.health() == ObservationHealth.HEALTHY)
                ? ObservationHealth.HEALTHY : ObservationHealth.DEGRADED);
        return view;
    }

    public Map<String, Object> coverage() {
        return Map.of("sampledAt", now.toString(), "refreshing", refreshing,
                "completeGroupInventory", inventory.completeGroupInventory(),
                "configuredGroups", groups.size(),
                "observedGroups", samples.size(),
                "freshGroups", groups.stream().filter(row -> !row.stale()).count(),
                "countsComplete", countsComplete());
    }

    private boolean countsComplete() {
        return groups.stream().allMatch(row -> !row.stale() && row.complete()
                && row.membershipCommitted() && "STABLE".equals(row.membershipKind()));
    }

    private GroupRow groupRow(GroupId id) {
        ObservedGroup group = samples.get(id);
        if (group == null) {
            return new GroupRow(id.value(), null, null, null, null, null, null, null,
                    ObservationHealth.UNKNOWN, false, false, true, null, 0,
                    inventory.nodes().size());
        }
        boolean fresh = fresh(group);
        return new GroupRow(id.value(), group.leader() == null ? null : group.leader().value(),
                group.term(), group.commitIndex(), group.appliedIndex(), group.membershipKind(),
                group.membershipKind() == null ? null : (long) group.voters().size(),
                group.membershipKind() == null ? null : (long) group.learners().size(),
                fresh ? group.health() : ObservationHealth.UNKNOWN, group.complete(),
                group.membershipCommitted(), !fresh, group.observedAt().toString(),
                group.respondingNodes(), group.configuredNodes());
    }

    private boolean fresh(ObservedGroup group) {
        Duration age = Duration.between(group.observedAt(), now);
        return !age.isNegative() && age.compareTo(ControlReadModel.MAX_AGE) < 0;
    }

    /**
     * One request-local accumulator for a Node's sampled role counts and health.
     */
    private static final class NodeCounts {
        private long hosted;
        private long voters;
        private long learners;
        private long leaders;
        private ObservationHealth health;

        private NodeCounts(boolean exact) {
            health = exact ? ObservationHealth.HEALTHY : ObservationHealth.UNKNOWN;
        }

        private void observeHealth(ObservationHealth groupHealth, boolean stopped) {
            if (stopped) {
                health = ObservationHealth.UNHEALTHY;
            } else if (health == ObservationHealth.HEALTHY && groupHealth != ObservationHealth.HEALTHY) {
                health = ObservationHealth.DEGRADED;
            }
        }
    }

    /**
     * Application-facing Group summary; stale values remain visibly historical.
     */
    public record GroupRow(String groupId, String leader, Long term, Long commitIndex,
                           Long appliedIndex, String membershipKind, Long voterCount,
                           Long learnerCount, ObservationHealth health, boolean complete,
                           boolean membershipCommitted, boolean stale, String observedAt,
                           int respondingNodes, int configuredNodes) {}

    /**
     * Application-facing Node summary over the configured Group inventory.
     */
    public record NodeRow(String nodeId, String endpoint, String operationalState,
                          ObservationHealth health, Long groupCount, Long voterCount,
                          Long learnerCount, Long leaderCount) {}
}
