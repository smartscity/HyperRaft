package io.hyperraft.integration;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.MessageType;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Observable multi-Group cluster with test-only faults around real Aeron peer transports. */
final class FaultClusterHarness implements AutoCloseable {
    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final ElectionConfig ELECTION = new ElectionConfig(
            Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70));

    private final FaultNetwork network = new FaultNetwork();
    private final String gateId;
    private final Map<NodeId, Map<GroupId, ApplyLedger>> ledgers = new HashMap<>();
    private final ClusterHarness cluster;
    private final List<GroupId> groups;

    FaultClusterHarness(String gateId, Path temporary, int voters, List<GroupId> groups) {
        this(gateId, temporary, voters, voters, groups);
    }

    FaultClusterHarness(String gateId, Path temporary, int nodes, int voters,
                        List<GroupId> groups) {
        this.gateId = gateId;
        this.groups = List.copyOf(groups);
        cluster = ClusterHarness.untypedWithLearnersAndTransport(
                temporary, nodes, voters, ELECTION, groups,
                (node, group) -> {
                    ApplyLedger ledger = new ApplyLedger();
                    ledgers.computeIfAbsent(node, ignored -> new HashMap<>()).put(group, ledger);
                    return ledger::record;
                }, 2,
                (node, aeron) -> new FaultTransportConfig(node, aeron, network));
        for (int index = 0; index < nodes; index++) {
            network.register(cluster.id(index), cluster.endpoint(index));
        }
    }

    void start() {
        cluster.startAll();
    }

    void stopNode(int index) {
        cluster.stop(index);
    }

    void startNode(int index) {
        cluster.start(index);
    }

    /**
     * Requires the same committed startup prefix on every host of each Group
     * before a scenario captures Leaders and injects its first fault.
     */
    void awaitInitialElections() {
        await("initial elections", groups.getFirst(),
                () -> groups.stream().allMatch(group -> ElectionPrefix.converged(cluster, group)));
    }

    int awaitLeader(GroupId group) {
        await("leader", group, () -> cluster.leaderIndex(group) >= 0);
        return cluster.leaderIndex(group);
    }

    int leader(GroupId group) {
        return cluster.leaderIndex(group);
    }

    NodeId node(int index) {
        return cluster.id(index);
    }

    HyperRaftServer server(int index) {
        return cluster.server(index);
    }

    ReplicaView view(int index, GroupId group) {
        return cluster.server(index).view(group);
    }

    long applied(int index, GroupId group) {
        return cluster.server(index).applyView(group).appliedIndex();
    }

    ReplicationProgress progress(int leader, GroupId group, int follower) {
        return cluster.server(leader).replica(group).progress(node(follower));
    }

    int size() {
        return cluster.size();
    }

    void partition(int first, int second) {
        network.partition(node(first), node(second));
    }

    void partition(GroupId group, int first, int second) {
        network.partition(group, node(first), node(second));
    }

    void isolate(int index) {
        for (int other = 0; other < size(); other++) {
            if (other != index) {
                partition(index, other);
            }
        }
    }

    void isolate(GroupId group, int index) {
        for (int other = 0; other < size(); other++) {
            if (other != index) {
                partition(group, index, other);
            }
        }
    }

    void heal() {
        network.heal();
    }

    void drop(Predicate<FaultNetwork.Envelope> rule) {
        network.drop(rule);
    }

    void delay(Predicate<FaultNetwork.Envelope> rule) {
        network.delay(rule);
    }

    void duplicate(Predicate<FaultNetwork.Envelope> rule) {
        network.duplicate(rule);
    }

    void clearRules() {
        network.clearRules();
    }

    void resetFaults() {
        network.reset();
    }

    void releaseDelayed() {
        network.releaseDelayed();
    }

    int delayedCount() {
        return network.delayedCount();
    }

    long duplicateCount() {
        return network.duplicatedCount();
    }

    long duplicateDeliveries(MessageType type) {
        return network.duplicateDeliveries(type);
    }

    long droppedCount() {
        return network.droppedCount();
    }

    long networkReleasedForTest() {
        return network.releasedCount();
    }

    LogEntry append(int index, GroupId group, byte[] payload) throws Exception {
        return cluster.server(index).append(group, payload)
                .get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
    }

    LogEntry write(GroupId group, byte[] payload) throws Exception {
        int leader = awaitLeader(group);
        LogEntry entry = append(leader, group, payload);
        await("commit " + entry.index(), group,
                () -> view(leader, group).commitIndex() >= entry.index());
        await("apply " + entry.index(), group,
                () -> applied(leader, group) >= entry.index());
        // After a term change the index may be occupied by a different entry.
        // Require business evidence for the exact append, without resending it.
        if (!ledger(leader, group).contains(entry)) {
            throw new AssertionError(diagnostics("missing applied entry at index "
                    + entry.index() + " in term " + entry.term(), group));
        }
        return entry;
    }

    void awaitCommitted(GroupId group, long index, int... nodes) {
        await("committed " + index, group, () -> {
            for (int node : nodes) {
                if (view(node, group).commitIndex() < index) {
                    return false;
                }
            }
            return true;
        });
    }

    void awaitConverged(GroupId group, byte[]... expectedCommands) {
        await("converged business ledger", group, () -> {
            for (int index = 0; index < size(); index++) {
                List<byte[]> actual = ledger(index, group).commands();
                if (actual.size() != expectedCommands.length) {
                    return false;
                }
                for (int command = 0; command < expectedCommands.length; command++) {
                    if (!Arrays.equals(actual.get(command), expectedCommands[command])) {
                        return false;
                    }
                }
            }
            return true;
        });
    }

    ApplyLedger ledger(int index, GroupId group) {
        return ledgers.get(node(index)).get(group);
    }

    void await(String reason, GroupId group, BooleanSupplier condition) {
        try {
            cluster.await(condition, WAIT);
        } catch (AssertionError failure) {
            throw new AssertionError(diagnostics(reason, group), failure);
        }
    }

    String diagnostics(String reason, GroupId group) {
        List<String> state = new ArrayList<>();
        for (int index = 0; index < size(); index++) {
            if (server(index) == null) {
                state.add(node(index) + " stopped");
            } else {
                ReplicaView view = view(index, group);
                state.add(node(index) + " role=" + view.role() + " term=" + view.currentTerm()
                        + " commit=" + view.commitIndex() + " applied=" + applied(index, group)
                        + " last=" + view.lastLogIndex() + " failure=" + view.failure());
            }
        }
        return "Gate=" + gateId + " Group=" + group + " reason=" + reason + " nodes=" + state
                + " faults=" + network.describe();
    }

    @Override
    public void close() {
        try {
            cluster.close();
        } finally {
            network.close();
        }
    }

    /** Business-visible apply ledger; one instance is owned by each node and Group. */
    static final class ApplyLedger {
        private final List<LogEntry> entries = new ArrayList<>();

        synchronized void record(LogEntry entry) {
            if (entry.kind() == LogEntryKind.DATA) {
                entries.add(entry);
            }
        }

        synchronized boolean contains(LogEntry expected) {
            return entries.contains(expected);
        }

        synchronized List<byte[]> commands() {
            return entries.stream().map(LogEntry::payload).toList();
        }

        synchronized List<Long> indices() {
            return entries.stream().map(LogEntry::index).toList();
        }

        synchronized int count() {
            return entries.size();
        }
    }
}
