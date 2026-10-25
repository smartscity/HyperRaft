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
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;

/**
 * Owns the minimal three-replica, one-Group JRaft comparison topology.
 *
 * <p>The iteration thread owns lifecycle. Requests use native Bolt TCP; each
 * replica has distinct durable storage. No retry or synthetic success is added.
 */
final class JraftBenchmarkCluster implements BenchmarkTarget {
    static final GroupId GROUP = new GroupId("group-1");
    private final GroupId groupId;
    private final Path root;
    private final List<PeerId> peers = new ArrayList<>();
    private final List<JraftBenchmarkReplica> replicas = new ArrayList<>();
    private final ManagedExecutor requests = JraftBenchmarkWorkers.open("jraft-benchmark-rpc");
    private boolean closed;

    JraftBenchmarkCluster(Path root, BenchmarkScenario scenario) {
        this(root, scenario, GROUP);
    }

    JraftBenchmarkCluster(Path root, BenchmarkScenario scenario, GroupId groupId) {
        this.groupId = java.util.Objects.requireNonNull(groupId, "groupId");
        this.root = root;
        try {
            if (scenario.nodes() != 3 || scenario.groups() != 1) {
                throw new IllegalArgumentException("JRaft smoke requires three replicas and one Group");
            }
            Set<Integer> ports = new HashSet<>();
            while (ports.size() < 3) {
                try (ServerSocket socket = new ServerSocket(0)) {
                    int port = socket.getLocalPort();
                    if (ports.add(port)) {
                        peers.add(new PeerId("127.0.0.1", port));
                    }
                }
            }
            for (int i = 0; i < peers.size(); i++) {
                Path directory = Files.createDirectories(root.resolve("node-" + (i + 1)));
                replicas.add(new JraftBenchmarkReplica(directory, peers.get(i),
                        peers, requests.executor(), groupId));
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
        return List.of(groupId);
    }

    @Override
    public List<NodeId> nodes() {
        return List.of(new NodeId("node-1"), new NodeId("node-2"), new NodeId("node-3"));
    }

    private int leader() {
        int leader = -1;
        for (int i = 0; i < replicas.size(); i++) {
            var replica = replicas.get(i);
            if (replica.node().isLeader() && replica.machine().leaderTerm() > 0) {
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
            if (leader() >= 0) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        throw new IllegalStateException("JRaft leader readiness timed out");
    }

    @Override
    public Map<GroupId, String> leadership() {
        int leader = leader();
        if (leader < 0 || observe().failure() != null) {
            throw new IllegalStateException("JRaft leadership unavailable");
        }
        return Map.of(groupId, nodes().get(leader).value() + ":"
                + replicas.get(leader).machine().leaderTerm());
    }

    @Override
    public BenchmarkWriteClient writeClient(int maxInflight) {
        int leader = leader();
        if (leader < 0) {
            throw new IllegalStateException("JRaft leader unavailable");
        }
        return new JraftBenchmarkClient(peers.get(leader).getEndpoint(), maxInflight, groupId);
    }

    @Override
    public BenchmarkObservation observe() {
        long committed = 0;
        long applied = 0;
        int backlog = 0;
        String failure = null;
        for (var replica : replicas) {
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
        return new BenchmarkObservation(committed, applied, -1, -1, backlog, -1, failure);
    }

    @Override
    public void verify(Map<GroupId, Long> expected, Duration timeout) {
        verifyRange(expected.get(groupId), expected.get(groupId), timeout);
    }

    @Override
    public void verifyAmbiguous(Map<GroupId, Long> expected,
                                Map<GroupId, LongAdder> ambiguous, Duration timeout) {
        long minimum = expected.get(groupId);
        verifyRange(minimum, Math.addExact(minimum, ambiguous.get(groupId).sum()), timeout);
    }

    private void verifyRange(long minimum, long maximum, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            List<Long> values = replicas.stream().map(r -> r.machine().value()).toList();
            long value = values.getFirst();
            if (value >= minimum && value <= maximum
                    && values.stream().allMatch(v -> v == value)
                    && observe().failure() == null) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        throw new IllegalStateException("JRaft counter mismatch; expected=" + minimum + ".." + maximum
                + ", observed=" + replicas.stream().map(r -> r.machine().value()).toList());
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        var failures = new ArrayList<Exception>();
        for (var replica : replicas) {
            try {
                replica.close();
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
