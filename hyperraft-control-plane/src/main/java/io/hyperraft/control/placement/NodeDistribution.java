package io.hyperraft.control.placement;

import io.hyperraft.core.identity.NodeId;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.ToLongFunction;

/**
 * Immutable per-Node role counts and their reviewable balance summaries.
 */
public record NodeDistribution(Map<NodeId, NodeLoad> byNode, LoadSpread total,
                               LoadSpread voters, LoadSpread learners) {
    public NodeDistribution {
        Objects.requireNonNull(byNode, "byNode");
        Objects.requireNonNull(total, "total");
        Objects.requireNonNull(voters, "voters");
        Objects.requireNonNull(learners, "learners");
        Map<NodeId, NodeLoad> sorted = new TreeMap<>(Comparator.comparing(NodeId::value));
        sorted.putAll(byNode);
        byNode = Collections.unmodifiableMap(sorted);
    }

    public static NodeDistribution from(Map<NodeId, NodeLoad> loads) {
        if (loads.isEmpty()) {
            throw new IllegalArgumentException("distribution requires eligible Nodes");
        }
        return new NodeDistribution(loads, spread(loads, NodeLoad::total),
                spread(loads, NodeLoad::voters), spread(loads, NodeLoad::learners));
    }

    private static LoadSpread spread(Map<NodeId, NodeLoad> loads,
                                     ToLongFunction<NodeLoad> dimension) {
        long minimum = Long.MAX_VALUE;
        long maximum = 0;
        double sum = 0;
        for (NodeLoad load : loads.values()) {
            long value = dimension.applyAsLong(load);
            minimum = Math.min(minimum, value);
            maximum = Math.max(maximum, value);
            sum += value;
        }
        return new LoadSpread(minimum, maximum, sum / loads.size());
    }
}
