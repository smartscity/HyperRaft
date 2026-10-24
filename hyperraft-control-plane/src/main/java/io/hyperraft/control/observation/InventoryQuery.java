package io.hyperraft.control.observation;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Validated server-side summary query with stable ordering and bounded pages.
 *
 * <p>Filters and sort operate on one immutable cache snapshot. Unknown values
 * sort last in both directions; IDs break ties. No remote reads occur here.
 */
public record InventoryQuery(int offset, int limit, String search, String health,
                             String state, String membership, String leader,
                             String sortField, boolean descending) {
    private static final Set<String> NODE_SORTS = Set.of("nodeId", "groupCount", "voterCount", "learnerCount", "leaderCount");
    private static final Set<String> GROUP_SORTS = Set.of("groupId", "term", "commitIndex", "appliedIndex", "voterCount", "learnerCount");

    public static InventoryQuery parse(Map<String, String> input, boolean nodes) {
        Set<String> allowed = nodes
                ? Set.of("offset", "limit", "search", "health", "state", "sortField", "sortOrder")
                : Set.of("offset", "limit", "search", "health", "membership", "leader", "sortField", "sortOrder");
        if (!allowed.containsAll(input.keySet())) {
            throw new IllegalArgumentException("unknown inventory query");
        }
        int offset = Integer.parseInt(input.getOrDefault("offset", "0"));
        int limit = Integer.parseInt(input.getOrDefault("limit", "20"));
        String sort = input.getOrDefault("sortField", nodes ? "nodeId" : "groupId");
        String order = input.getOrDefault("sortOrder", "asc");
        if (offset < 0 || limit < 1 || limit > 100 || !(nodes ? NODE_SORTS : GROUP_SORTS).contains(sort)
                || !Set.of("asc", "desc").contains(order)
                || input.values().stream().anyMatch(value -> value.length() > 256)) {
            throw new IllegalArgumentException("invalid inventory query");
        }
        choice(input, "health", Set.of("HEALTHY", "DEGRADED", "UNHEALTHY", "UNKNOWN"));
        choice(input, "state", Set.of("ACTIVE", "DRAINING", "UNAVAILABLE"));
        choice(input, "membership", Set.of("STABLE", "JOINT", "UNKNOWN"));
        return new InventoryQuery(offset, limit, input.getOrDefault("search", "").toLowerCase(Locale.ROOT),
                input.get("health"), input.get("state"), input.get("membership"), input.get("leader"),
                sort, order.equals("desc"));
    }

    public Map<String, Object> nodes(InventorySnapshot snapshot) {
        var rows = snapshot.nodes().stream().filter(row ->
                        row.nodeId().toLowerCase(Locale.ROOT).contains(search)
                                && (health == null || health.equals(row.health().name()))
                                && (state == null || state.equals(row.operationalState())))
                .sorted(order(row -> switch (sortField) {
                    case "groupCount" -> row.groupCount();
                    case "voterCount" -> row.voterCount();
                    case "learnerCount" -> row.learnerCount();
                    case "leaderCount" -> row.leaderCount();
                    default -> row.nodeId();
                }, InventorySnapshot.NodeRow::nodeId)).toList();
        return page(rows, snapshot);
    }

    public Map<String, Object> groups(InventorySnapshot snapshot) {
        var rows = snapshot.groups().stream().filter(row ->
                        row.groupId().toLowerCase(Locale.ROOT).contains(search)
                                && (health == null || health.equals(row.health().name()))
                                && (membership == null || membership.equals(
                                row.membershipKind() == null ? "UNKNOWN" : row.membershipKind()))
                                && (leader == null || leader.equals(row.leader())))
                .sorted(order(row -> switch (sortField) {
                    case "term" -> row.term();
                    case "commitIndex" -> row.commitIndex();
                    case "appliedIndex" -> row.appliedIndex();
                    case "voterCount" -> row.voterCount();
                    case "learnerCount" -> row.learnerCount();
                    default -> row.groupId();
                }, InventorySnapshot.GroupRow::groupId)).toList();
        return page(rows, snapshot);
    }

    private <T> Map<String, Object> page(List<T> rows, InventorySnapshot snapshot) {
        Map<String, Object> result = new LinkedHashMap<>(snapshot.coverage());
        result.put("items", rows.stream().skip(offset).limit(limit).toList());
        result.put("total", rows.size());
        result.put("offset", offset);
        result.put("limit", limit);
        return result;
    }

    private <T> Comparator<T> order(Function<T, Object> key, Function<T, String> id) {
        return (left, right) -> {
            Object a = key.apply(left);
            Object b = key.apply(right);
            int compared;
            if (a == null || b == null) {
                compared = a == b ? 0 : a == null ? 1 : -1;
            } else {
                compared = a instanceof Long number ? number.compareTo((Long) b)
                        : ((String) a).compareTo((String) b);
                if (descending) {
                    compared = -compared;
                }
            }
            return compared == 0 ? id.apply(left).compareTo(id.apply(right)) : compared;
        };
    }

    private static void choice(Map<String, String> input, String field, Set<String> options) {
        if (input.containsKey(field) && !options.contains(input.get(field))) {
            throw new IllegalArgumentException("invalid " + field);
        }
    }
}
