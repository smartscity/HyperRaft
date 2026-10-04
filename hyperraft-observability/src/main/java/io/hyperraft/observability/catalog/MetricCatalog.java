package io.hyperraft.observability.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Validated source of metric names, dimensions, units, and group budgets.
 *
 * <p>It is loaded once from the versioned catalog resource. Registration is
 * rejected if the resource and typed identities disagree. Hot-path recording
 * never parses or looks up catalog metadata.
 */
public final class MetricCatalog {
    private final Map<MetricId, MetricDescriptor> descriptors;
    private final Map<String, Set<String>> boundedLabels;
    private final int maxActiveGroups;
    private final int maxGroupSeriesPerGroup;

    private MetricCatalog(
            Map<MetricId, MetricDescriptor> descriptors,
            Map<String, Set<String>> boundedLabels,
            int maxActiveGroups,
            int maxGroupSeriesPerGroup) {
        this.descriptors = Map.copyOf(descriptors);
        this.boundedLabels = Map.copyOf(boundedLabels);
        this.maxActiveGroups = maxActiveGroups;
        this.maxGroupSeriesPerGroup = maxGroupSeriesPerGroup;
    }

    /**
     * Loads and validates the bundled catalog.
     *
     * @return the immutable catalog
     */
    public static MetricCatalog load() {
        try (InputStream stream = MetricCatalog.class.getResourceAsStream("/metric-catalog.json")) {
            if (stream == null) {
                throw new IllegalStateException("metric-catalog.json is missing");
            }
            JsonNode root = new ObjectMapper().readTree(stream);
            return parse(root);
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot load metric catalog", exception);
        }
    }

    private static MetricCatalog parse(JsonNode root) {
        if (root.path("schemaVersion").asInt() != 1) {
            throw new IllegalStateException("Unsupported metric catalog schema");
        }
        Map<String, Set<String>> bounded = new HashMap<>();
        root.path("boundedLabels").properties().forEach(entry -> {
            Set<String> values = new HashSet<>();
            entry.getValue().forEach(value -> {
                if (!values.add(value.asText())) {
                    throw new IllegalStateException("Duplicate label value: " + value);
                }
            });
            if (values.isEmpty()) {
                throw new IllegalStateException("Empty label domain: " + entry.getKey());
            }
            bounded.put(entry.getKey(), Set.copyOf(values));
        });
        Map<MetricId, MetricDescriptor> descriptors = new EnumMap<>(MetricId.class);
        Set<String> names = new HashSet<>();
        int groupCount = 0;
        for (JsonNode metric : root.path("metrics")) {
            MetricId id = MetricId.valueOf(metric.path("id").asText());
            String name = metric.path("name").asText();
            if (!name.matches("hyperraft_[a-z0-9_]+") || !names.add(name)) {
                throw new IllegalStateException("Invalid or duplicate metric name: " + name);
            }
            MetricKind kind = MetricKind.valueOf(metric.path("kind").asText());
            MetricTier tier = switch (metric.path("tier").asText()) {
                case "A" -> MetricTier.NODE;
                case "B" -> MetricTier.GROUP;
                default -> throw new IllegalStateException("Unknown metric tier: " + id);
            };
            if (kind == MetricKind.COUNTER && !name.endsWith("_total")) {
                throw new IllegalStateException("Counter name lacks _total: " + name);
            }
            List<String> labels = new ArrayList<>();
            metric.path("labels").forEach(label -> {
                String key = label.asText();
                if (!key.equals("group_id") && !bounded.containsKey(key)) {
                    throw new IllegalStateException("Unbounded label: " + key);
                }
                if (labels.contains(key)) {
                    throw new IllegalStateException("Duplicate label: " + key);
                }
                labels.add(key);
            });
            if (tier == MetricTier.GROUP) {
                groupCount++;
                if (kind != MetricKind.GAUGE || !labels.equals(List.of("group_id"))) {
                    throw new IllegalStateException("Group metrics must be one gauge per Group: " + id);
                }
            } else if (labels.contains("group_id")) {
                throw new IllegalStateException("Node metric uses group_id: " + id);
            }
            double[] buckets = new double[0];
            if (kind == MetricKind.HISTOGRAM) {
                JsonNode policy = root.path("buckets").path(metric.path("bucketPolicy").asText());
                if (!policy.isArray() || policy.isEmpty()) {
                    throw new IllegalStateException("Histogram has no bucket policy: " + id);
                }
                buckets = new double[policy.size()];
                for (int index = 0; index < policy.size(); index++) {
                    buckets[index] = policy.get(index).asDouble();
                    if (!Double.isFinite(buckets[index]) || buckets[index] <= 0
                            || (index > 0 && buckets[index] <= buckets[index - 1])) {
                        throw new IllegalStateException("Invalid histogram bucket: " + id);
                    }
                }
            }
            MetricDescriptor descriptor = new MetricDescriptor(
                    id, name, kind, metric.path("unit").asText(), tier, labels,
                    metric.path("help").asText(), buckets);
            if (descriptors.put(id, descriptor) != null) {
                throw new IllegalStateException("Duplicate metric identity: " + id);
            }
        }
        if (descriptors.size() != MetricId.values().length) {
            throw new IllegalStateException("MetricId and catalog differ");
        }
        int maxGroups = root.path("maxActiveGroups").asInt();
        int groupBudget = root.path("maxGroupSeriesPerGroup").asInt();
        if (maxGroups < 1 || groupBudget != groupCount) {
            throw new IllegalStateException("Invalid Group metric budget");
        }
        return new MetricCatalog(descriptors, bounded, maxGroups, groupBudget);
    }

    /**
     * Returns the descriptor for a typed identity.
     *
     * @param id registered identity
     * @return its immutable descriptor
     */
    public MetricDescriptor descriptor(MetricId id) {
        return Objects.requireNonNull(descriptors.get(id), "id");
    }

    /**
     * Validates a fixed label during handle binding, outside the hot path.
     *
     * @param key declared label name
     * @param value proposed enum value
     */
    public void validateLabel(String key, String value) {
        if (!boundedLabels.getOrDefault(key, Set.of()).contains(value)) {
            throw new IllegalArgumentException("Unknown bounded label value for " + key);
        }
    }

    public int maxActiveGroups() {
        return maxActiveGroups;
    }

    public int maxGroupSeriesPerGroup() {
        return maxGroupSeriesPerGroup;
    }
}
