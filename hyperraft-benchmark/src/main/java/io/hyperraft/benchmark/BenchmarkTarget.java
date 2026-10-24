package io.hyperraft.benchmark;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;

/**
 * Shares replica verification between in-process and remote observation adapters.
 *
 * <p>The calling benchmark thread performs bounded observations and settling.
 * Workload callbacks never use this control path. Subclasses own resources;
 * all business writes still use the public {@link HyperRaftClient}.
 */
abstract class BenchmarkTarget implements AutoCloseable {
    abstract List<GroupId> groups();

    abstract List<NodeId> nodes();

    abstract HyperRaftClient client(int maxInflight);

    abstract List<ReplicaSample> observations();

    /**
     * Saves topology-specific evidence at phase boundaries, outside timed load.
     */
    void checkpoint(String phase) {
    }

    final List<ReplicaSample> checkedObservations() {
        List<ReplicaSample> samples = observations();
        var expectedNodes = java.util.Set.copyOf(nodes());
        var expectedGroups = java.util.Set.copyOf(groups());
        var identities = new HashSet<String>();
        for (ReplicaSample sample : samples) {
            if (!expectedNodes.contains(sample.node()) || !expectedGroups.contains(sample.group())
                    || !identities.add(sample.node().value() + "/" + sample.group().value())
                    || !sample.running() || sample.failure() != null) {
                throw new IllegalStateException("invalid replica observation: " + sample);
            }
        }
        if (samples.size() != expectedNodes.size() * expectedGroups.size()) {
            throw new IllegalStateException("incomplete replica observations");
        }
        return samples;
    }

    public final void awaitLeaders(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (leaders(checkedObservations()).size() == groups().size()) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(100).toNanos());
        }
        throw new IllegalStateException("leader election timed out");
    }

    public final Map<GroupId, String> leadership() {
        Map<GroupId, String> leaders = leaders(checkedObservations());
        if (leaders.size() != groups().size()) {
            throw new IllegalStateException("unstable leaders: " + leaders);
        }
        return leaders;
    }

    private Map<GroupId, String> leaders(List<ReplicaSample> samples) {
        Map<GroupId, String> result = new LinkedHashMap<>();
        var duplicated = new HashSet<GroupId>();
        for (ReplicaSample sample : samples) {
            if (sample.leader() && result.put(sample.group(),
                    sample.node().value() + ":" + sample.term()) != null) {
                duplicated.add(sample.group());
            }
        }
        duplicated.forEach(result::remove);
        return result;
    }

    public final void verify(Map<GroupId, Long> expected, Duration timeout) {
        verifyBounds(expected, Map.of(), timeout);
    }

    public final void verifyAmbiguous(Map<GroupId, Long> expected,
                                      Map<GroupId, LongAdder> ambiguous, Duration timeout) {
        Map<GroupId, Long> counts = new LinkedHashMap<>();
        ambiguous.forEach((group, count) -> counts.put(group, count.sum()));
        verifyBounds(expected, counts, timeout);
    }

    private void verifyBounds(Map<GroupId, Long> expected, Map<GroupId, Long> ambiguous,
                              Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        List<ReplicaSample> samples = List.of();
        do {
            samples = checkedObservations();
            Map<GroupId, Long> first = new LinkedHashMap<>();
            boolean valid = true;
            for (ReplicaSample sample : samples) {
                long minimum = expected.getOrDefault(sample.group(), 0L);
                long maximum = Math.addExact(minimum,
                        ambiguous.getOrDefault(sample.group(), 0L));
                Long previous = first.putIfAbsent(sample.group(), sample.counter());
                if (sample.counter() < minimum || sample.counter() > maximum
                        || previous != null && previous != sample.counter()) {
                    valid = false;
                }
            }
            if (valid) {
                checkpoint("verified");
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(100).toNanos());
        } while (System.nanoTime() < deadline);
        throw new IllegalStateException("counter mismatch: expected=" + expected
                + ", ambiguous=" + ambiguous + ", observed=" + samples);
    }

    @Override
    public abstract void close();
}
