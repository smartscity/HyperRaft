package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.entity.PeerId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.stream.IntStream;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;

/**
 * Owns a bounded 3/5-node native JRaft topology with shared node listeners.
 *
 * <p>The iteration thread owns lifecycle. Requests use native Bolt TCP; each
 * replica has distinct durable storage. No retry or synthetic success is added.
 */
final class JraftBenchmarkCluster implements BenchmarkTarget {
    static final GroupId GROUP = new GroupId("group-1");
    private final List<GroupId> groups;
    private final Path root;
    private final List<PeerId> peers = new ArrayList<>();
    private final List<JraftBenchmarkNode> hosts = new ArrayList<>();
    private final ManagedExecutor requests = JraftBenchmarkWorkers.open("jraft-benchmark-rpc");
    private boolean closed;

    JraftBenchmarkCluster(Path root, BenchmarkScenario scenario) {
        groups = IntStream.rangeClosed(1, scenario.groups())
                .mapToObj(index -> new GroupId("group-" + index)).toList();
        this.root = root;
        try {
            Set<Integer> ports = new HashSet<>();
            while (ports.size() < scenario.nodes()) {
                try (ServerSocket socket = new ServerSocket(0)) {
                    int port = socket.getLocalPort();
                    if (ports.add(port)) {
                        peers.add(new PeerId("127.0.0.1", port));
                    }
                }
            }
            for (int i = 0; i < peers.size(); i++) {
                Path directory = Files.createDirectories(root.resolve("node-" + (i + 1)));
                hosts.add(new JraftBenchmarkNode(directory, peers.get(i),
                        peers, groups, requests.executor()));
            }
        } catch (IOException | RuntimeException failure) {
            try {
                close();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw new IllegalStateException("JRaft cluster startup failed", failure);
        }
    }

    @Override
    public List<GroupId> groups() {
        return groups;
    }

    @Override
    public List<NodeId> nodes() {
        return IntStream.rangeClosed(1, peers.size())
                .mapToObj(index -> new NodeId("node-" + index)).toList();
    }

    int leader(GroupId group) {
        int leader = -1;
        for (int i = 0; i < hosts.size(); i++) {
            var replica = hosts.get(i).replica(group);
            if (replica != null && replica.node().isLeader() && replica.machine().leaderTerm() > 0) {
                if (leader >= 0) {
                    return -1;
                }
                leader = i;
            }
        }
        return leader;
    }

    @Override
    public void awaitLeaders(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (groups.stream().allMatch(group -> leader(group) >= 0)) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        throw new IllegalStateException("JRaft leader readiness timed out");
    }

    @Override
    public Map<GroupId, String> leadership() {
        Map<GroupId, String> result = new LinkedHashMap<>();
        for (GroupId group : groups) {
            int leader = leader(group);
            if (leader < 0) {
                throw new IllegalStateException("JRaft leadership unavailable: " + group);
            }
            result.put(group, nodes().get(leader).value() + ":"
                    + hosts.get(leader).replica(group).machine().leaderTerm());
        }
        if (observe().failure() != null) {
            throw new IllegalStateException("JRaft replica unavailable");
        }
        return Map.copyOf(result);
    }

    @Override
    public BenchmarkWriteClient writeClient(int maxInflight) {
        var routes = new LinkedHashMap<GroupId, com.alipay.sofa.jraft.util.Endpoint>();
        for (GroupId group : groups) {
            int leader = leader(group);
            if (leader < 0) {
                throw new IllegalStateException("JRaft leader unavailable: " + group);
            }
            routes.put(group, peers.get(leader).getEndpoint());
        }
        return new JraftBenchmarkClient(routes, maxInflight);
    }

    /**
     * Stops one Group replica without closing its node's shared listener.
     */
    void stopReplica(GroupId group, int node) {
        hosts.get(node).stop(group);
    }

    /**
     * Reopens the same native durable files and replays the Counter state.
     */
    void startReplica(GroupId group, int node) {
        hosts.get(node).start(group);
    }

    @Override
    public BenchmarkObservation observe() {
        long committed = 0;
        long applied = 0;
        int backlog = 0;
        String failure = null;
        for (var host : hosts) {
            for (GroupId group : groups) {
                var replica = host.replica(group);
                if (replica == null) {
                    failure = "replica stopped: " + group;
                    continue;
                }
                var node = replica.node();
                long commit = node.getLastCommittedIndex();
                long apply = node.getLastAppliedLogIndex();
                backlog += Math.toIntExact(Math.max(0, commit - apply));
                if (node.isLeader()) {
                    committed += commit;
                    applied += apply;
                }
                if (replica.machine().failure() != null) {
                    failure = replica.machine().failure();
                }
            }
        }
        return new BenchmarkObservation(committed, applied, -1, -1, backlog, -1, failure);
    }

    @Override
    public void verify(Map<GroupId, Long> expected, Duration timeout) {
        verifyRange(expected, expected, timeout);
    }

    @Override
    public void verifyAmbiguous(Map<GroupId, Long> expected,
                                Map<GroupId, LongAdder> ambiguous, Duration timeout) {
        if (!ambiguous.keySet().equals(Set.copyOf(groups))) {
            throw new IllegalArgumentException("ambiguous counters must cover every Group");
        }
        Map<GroupId, Long> maximum = new LinkedHashMap<>();
        expected.forEach((group, count) -> maximum.put(group,
                Math.addExact(count, ambiguous.get(group).sum())));
        verifyRange(expected, maximum, timeout);
    }

    private void verifyRange(Map<GroupId, Long> minimum, Map<GroupId, Long> maximum, Duration timeout) {
        if (!minimum.keySet().equals(Set.copyOf(groups)) || !maximum.keySet().equals(minimum.keySet())) {
            throw new IllegalArgumentException("expected counters must cover every Group");
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (groups.stream().allMatch(group -> agrees(group, minimum.get(group), maximum.get(group)))
                    && observe().failure() == null) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        Map<GroupId, List<Long>> observed = new LinkedHashMap<>();
        groups.forEach(group -> observed.put(group, hosts.stream().map(host -> host.replica(group))
                .map(replica -> replica == null ? -1L : replica.machine().value()).toList()));
        throw new IllegalStateException("JRaft counter mismatch; expected=" + minimum + ".." + maximum
                + ", observed=" + observed);
    }

    private boolean agrees(GroupId group, long minimum, long maximum) {
        var first = hosts.getFirst().replica(group);
        if (first == null) {
            return false;
        }
        long value = first.machine().value();
        return value >= minimum && value <= maximum && hosts.stream().allMatch(host -> {
            var replica = host.replica(group);
            return replica != null && replica.machine().value() == value;
        });
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        var failures = new ArrayList<Exception>();
        for (var host : hosts) {
            try {
                host.close();
            } catch (RuntimeException failure) {
                failures.add(failure);
            }
        }
        try {
            requests.close();
        } catch (RuntimeException failure) {
            failures.add(failure);
        }
        if (failures.isEmpty() && Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            } catch (IOException failure) {
                failures.add(failure);
            }
        }
        if (!failures.isEmpty()) {
            var failure = new IllegalStateException("JRaft cleanup incomplete");
            failures.forEach(failure::addSuppressed);
            throw failure;
        }
    }
}
