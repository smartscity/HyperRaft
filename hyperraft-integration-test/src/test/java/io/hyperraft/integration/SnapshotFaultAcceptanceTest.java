package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.InstallSnapshotChunk;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.peer.SnapshotPeerCodec;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.storage.snapshot.FileSnapshotStorage;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Deterministic Snapshot packet faults around the real Aeron peer transport. */
class SnapshotFaultAcceptanceTest {
    private static final GroupId GROUP = new GroupId("snapshot-fault");
    private static final Duration WAIT = Duration.ofSeconds(20);

    @Test
    void matchingLogRejectsWrongSnapshotMembershipBeforePublicationThenRetries(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.start();
            int leader = fixture.leader();
            int follower = (leader + 1) % 3;
            fixture.write(leader, 1);
            fixture.awaitConverged(1, List.of(1L));
            long frozenCommit = fixture.cluster.server(follower).view(GROUP).commitIndex();
            NodeId followerId = fixture.cluster.id(follower);
            // Keep real replication progressing while withholding its newer commit notification.
            fixture.network.mutate(envelope -> envelope.target().equals(followerId)
                            && envelope.message().type() == MessageType.REPLICATION,
                    message -> {
                        var original = RaftPeerCodec.replication(message.payload());
                        var frozen = new Replication(original.term(), original.leaderId(),
                                original.prevLogIndex(), original.prevLogTerm(), frozenCommit,
                                original.entries());
                        return new PeerMessage(message.type(), message.requestId(), message.clusterId(),
                                message.groupId(), message.sourceNodeId(), RaftPeerCodec.encode(frozen));
                    });
            fixture.write(leader, 2);
            SnapshotDescriptor snapshot = fixture.capture(leader);
            long index = snapshot.snapshot().lastIncludedIndex();
            fixture.cluster.await(() -> fixture.cluster.server(follower).view(GROUP).lastLogIndex()
                    >= index, WAIT);
            assertTrue(fixture.cluster.server(follower).applyView(GROUP).appliedIndex() < index);
            var source = new FileSnapshotStorage(root.resolve("storage"), fixture.cluster.id(leader), GROUP);
            byte[] bytes;
            try (var reader = source.open(snapshot); var input = reader.stream()) {
                bytes = input.readAllBytes();
            }
            var wrong = new GroupMembership(snapshot.membership().configuration(), 1);
            var allowRetry = new AtomicBoolean();
            var rejected = new AtomicBoolean();
            var installed = new AtomicBoolean();
            var offset = new AtomicLong();
            // Deliver complete encoded chunks and their replies over the existing real Aeron link.
            fixture.network.mutate(envelope -> (envelope.target().equals(followerId)
                            && envelope.message().type() == MessageType.REPLICATION)
                            || (envelope.source().equals(followerId)
                            && envelope.message().type() == MessageType.INSTALL_SNAPSHOT_RESULT),
                    message -> {
                        if (message.type() == MessageType.INSTALL_SNAPSHOT_RESULT) {
                            var result = SnapshotPeerCodec.result(message.payload());
                            offset.set(result.expectedOffset());
                            if (result.status() == InstallSnapshotResult.Status.RETRY) {
                                rejected.set(true);
                            } else if (result.status() == InstallSnapshotResult.Status.INSTALLED) {
                                installed.set(true);
                            }
                            return message;
                        }
                        int start = (int) Math.min(offset.get(), bytes.length);
                        int end = Math.min(bytes.length, start + InstallSnapshotChunk.MAX_DATA_BYTES);
                        var original = RaftPeerCodec.replication(message.payload());
                        var chunk = new InstallSnapshotChunk(original.term(), original.leaderId(),
                                snapshot.snapshot(), bytes.length, start,
                                java.util.Arrays.copyOfRange(bytes, start, end), end == bytes.length,
                                allowRetry.get() ? snapshot.membership() : wrong);
                        return new PeerMessage(MessageType.INSTALL_SNAPSHOT, message.requestId(),
                                message.clusterId(), message.groupId(), message.sourceNodeId(),
                                SnapshotPeerCodec.encode(chunk));
                    });
            fixture.cluster.await(rejected::get, WAIT);
            var target = new FileSnapshotStorage(root.resolve("storage"), followerId, GROUP);
            assertTrue(target.latest().isEmpty(), "wrong metadata must not publish a current pointer");
            assertEquals(0, fixture.cluster.server(follower).queryMembership(GROUP).configurationLogIndex());
            assertEquals(1, fixture.counter(follower).observedValue());
            allowRetry.set(true);
            fixture.cluster.await(installed::get, WAIT);
            fixture.network.clearRules();
            fixture.awaitConverged(3, List.of(1L, 2L));
            assertEquals(snapshot, target.latest().orElseThrow());
            fixture.write(leader, 3);
            fixture.awaitConverged(6, List.of(1L, 2L, 3L));
        }
    }

    @Test
    void duplicateChunksAndResultsActivateOnce(@TempDir Path root) throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.start();
            int leader = fixture.leader();
            int follower = (leader + 1) % 3;
            fixture.write(leader, 1);
            fixture.stop(follower);
            for (long amount = 2; amount <= 6; amount++) {
                fixture.write(leader, amount);
            }
            SnapshotDescriptor snapshot = fixture.capture(leader);
            assertTrue(snapshot.payloadLength() > 3 * 32 * 1024);
            fixture.network.duplicate(envelope -> envelope.message().groupId().equals(GROUP)
                    && (envelope.message().type() == MessageType.INSTALL_SNAPSHOT
                    || envelope.message().type() == MessageType.INSTALL_SNAPSHOT_RESULT));

            fixture.start(follower);
            fixture.awaitConverged(21, List.of(1L, 2L, 3L, 4L, 5L, 6L));
            assertTrue(fixture.network.duplicateDeliveries(MessageType.INSTALL_SNAPSHOT) > 0);
            assertEquals(6, fixture.counter(follower).appliedAmounts().size());
        }
    }

    @Test
    void delayedFirstChunkAndPartitionRetryRemainSafe(@TempDir Path root) throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.start();
            int leader = fixture.leader();
            int follower = (leader + 1) % 3;
            fixture.write(leader, 1);
            fixture.stop(follower);
            for (long amount = 2; amount <= 5; amount++) {
                fixture.write(leader, amount);
            }
            fixture.capture(leader);
            AtomicBoolean first = new AtomicBoolean();
            fixture.network.delay(envelope -> envelope.message().groupId().equals(GROUP)
                    && envelope.target().equals(fixture.cluster.id(follower))
                    && envelope.message().type() == MessageType.INSTALL_SNAPSHOT
                    && first.compareAndSet(false, true));

            fixture.start(follower);
            fixture.cluster.await(() -> fixture.network.delayedCount() == 1, WAIT);
            fixture.awaitConverged(15, List.of(1L, 2L, 3L, 4L, 5L));
            fixture.network.releaseDelayed();
            fixture.network.clearRules();
            assertEquals(15, fixture.counter(follower).observedValue());
            assertTrue(fixture.network.releasedCount() > 0);
        }

        try (Fixture fixture = new Fixture(root.resolve("partition"))) {
            fixture.start();
            int leader = fixture.leader();
            int follower = (leader + 1) % 3;
            fixture.write(leader, 1);
            fixture.stop(follower);
            for (long amount = 2; amount <= 5; amount++) {
                fixture.write(leader, amount);
            }
            fixture.capture(leader);
            fixture.network.partition(fixture.cluster.id(leader), fixture.cluster.id(follower));
            fixture.start(follower);
            fixture.cluster.await(() -> fixture.network.droppedCount() > 0, WAIT);
            fixture.network.heal();
            fixture.awaitConverged(15, List.of(1L, 2L, 3L, 4L, 5L));
        }
    }

    @Test
    void leaderChangeInvalidatesOldSnapshotTransfer(@TempDir Path root) throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.start();
            int oldLeader = fixture.leader();
            int lagging = (oldLeader + 1) % 3;
            int successor = (oldLeader + 2) % 3;
            fixture.write(oldLeader, 1);
            fixture.network.partition(fixture.cluster.id(lagging), fixture.cluster.id(oldLeader));
            fixture.network.partition(fixture.cluster.id(lagging), fixture.cluster.id(successor));
            fixture.stop(lagging);
            for (long amount = 2; amount <= 5; amount++) {
                fixture.write(oldLeader, amount);
            }
            fixture.capture(oldLeader);
            // Admit the first chunk, then hold the rest so the follower owns a partial install.
            fixture.network.delay(envelope -> envelope.message().groupId().equals(GROUP)
                    && envelope.source().equals(fixture.cluster.id(oldLeader))
                    && envelope.target().equals(fixture.cluster.id(lagging))
                    && envelope.message().type() == MessageType.INSTALL_SNAPSHOT
                    && SnapshotPeerCodec.chunk(envelope.message().payload()).offset() > 0);
            fixture.start(lagging);
            fixture.network.heal();
            try {
                fixture.cluster.await(() -> fixture.network.delayedCount() >= 1, WAIT);
            } catch (AssertionError failure) {
                throw new AssertionError("Snapshot first chunk was not acknowledged: "
                        + fixture.describe(), failure);
            }
            fixture.network.partition(fixture.cluster.id(oldLeader), fixture.cluster.id(lagging));
            fixture.network.partition(fixture.cluster.id(oldLeader), fixture.cluster.id(successor));
            long oldTerm = fixture.cluster.server(oldLeader).view(GROUP).currentTerm();
            try {
                fixture.cluster.await(() -> List.of(lagging, successor).stream()
                        .map(candidate -> fixture.cluster.server(candidate).view(GROUP))
                        .anyMatch(view -> view.role() == ReplicaRole.LEADER
                                && view.currentTerm() > oldTerm), WAIT);
            } catch (AssertionError failure) {
                throw new AssertionError("Snapshot transfer leader-change views: "
                        + fixture.cluster.server(oldLeader).view(GROUP) + " / "
                        + fixture.cluster.server(lagging).view(GROUP) + " / "
                        + fixture.cluster.server(successor).view(GROUP)
                        + "; faults=" + fixture.network.describe(), failure);
            }
            int newLeader = fixture.cluster.server(successor).view(GROUP).role()
                    == ReplicaRole.LEADER ? successor : lagging;
            fixture.write(newLeader, 6);
            fixture.cluster.await(() -> fixture.counter(lagging).observedValue() == 21, WAIT);
            fixture.network.heal();
            fixture.network.releaseDelayed();
            fixture.network.clearRules();
            fixture.awaitConverged(21, List.of(1L, 2L, 3L, 4L, 5L, 6L));
            fixture.cluster.await(() -> fixture.cluster.server(oldLeader).view(GROUP).role()
                    != ReplicaRole.LEADER, WAIT);
        }
    }

    @Test
    void followerRestartDuringTransferDiscardsPartialImage(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.start();
            int leader = fixture.leader();
            int follower = (leader + 1) % 3;
            fixture.write(leader, 1);
            for (int peer = 0; peer < 3; peer++) {
                if (peer != follower) {
                    fixture.network.partition(GROUP, fixture.cluster.id(follower),
                            fixture.cluster.id(peer));
                }
            }
            fixture.stop(follower);
            for (long amount = 2; amount <= 5; amount++) {
                fixture.write(leader, amount);
            }
            fixture.capture(leader);
            AtomicBoolean secondChunk = new AtomicBoolean();
            fixture.network.delay(envelope -> envelope.message().groupId().equals(GROUP)
                    && envelope.target().equals(fixture.cluster.id(follower))
                    && envelope.message().type() == MessageType.INSTALL_SNAPSHOT
                    && SnapshotPeerCodec.chunk(envelope.message().payload()).offset() > 0
                    && secondChunk.compareAndSet(false, true));
            fixture.start(follower);
            fixture.network.heal();
            fixture.cluster.await(() -> fixture.network.delayedCount() == 1, WAIT);
            fixture.stop(follower);
            assertTrue(new FileSnapshotStorage(root.resolve("storage"),
                    fixture.cluster.id(follower), GROUP).latest().isEmpty());
            fixture.network.reset();
            fixture.start(follower);
            fixture.awaitConverged(15, List.of(1L, 2L, 3L, 4L, 5L));
        }
    }

    @Test
    void transientSendBackpressureRetriesSnapshotChunk(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.start();
            int leader = fixture.leader();
            int follower = (leader + 1) % 3;
            fixture.write(leader, 1);
            for (int peer = 0; peer < 3; peer++) {
                if (peer != follower) {
                    fixture.network.partition(GROUP, fixture.cluster.id(follower),
                            fixture.cluster.id(peer));
                }
            }
            fixture.stop(follower);
            for (long amount = 2; amount <= 5; amount++) {
                fixture.write(leader, amount);
            }
            fixture.capture(leader);
            AtomicBoolean first = new AtomicBoolean();
            fixture.network.backpressure(envelope -> envelope.message().groupId().equals(GROUP)
                    && envelope.target().equals(fixture.cluster.id(follower))
                    && envelope.message().type() == MessageType.INSTALL_SNAPSHOT
                    && SnapshotPeerCodec.chunk(envelope.message().payload()).offset() == 0
                    && first.compareAndSet(false, true));
            fixture.start(follower);
            fixture.network.heal();
            fixture.awaitConverged(15, List.of(1L, 2L, 3L, 4L, 5L));
            assertEquals(1, fixture.network.backpressuredCount());
            assertTrue(new FileSnapshotStorage(root.resolve("storage"),
                    fixture.cluster.id(follower), GROUP).latest().isPresent());
        }
    }

    @Test
    void corruptedTransferRetriesWithoutFailingFollower(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.start();
            int leader = fixture.leader();
            int follower = (leader + 1) % 3;
            fixture.write(leader, 1);
            for (int peer = 0; peer < 3; peer++) {
                if (peer != follower) {
                    fixture.network.partition(GROUP, fixture.cluster.id(follower),
                            fixture.cluster.id(peer));
                }
            }
            fixture.stop(follower);
            for (long amount = 2; amount <= 5; amount++) {
                fixture.write(leader, amount);
            }
            fixture.capture(leader);
            AtomicBoolean first = new AtomicBoolean();
            fixture.network.mutate(envelope -> envelope.message().groupId().equals(GROUP)
                            && envelope.target().equals(fixture.cluster.id(follower))
                            && envelope.message().type() == MessageType.INSTALL_SNAPSHOT
                            && SnapshotPeerCodec.chunk(envelope.message().payload()).offset() == 0
                            && first.compareAndSet(false, true),
                    message -> {
                        InstallSnapshotChunk original = SnapshotPeerCodec.chunk(message.payload());
                        byte[] corrupted = original.data();
                        corrupted[0] ^= 1;
                        InstallSnapshotChunk changed = new InstallSnapshotChunk(
                                original.term(), original.leaderId(), original.snapshot(),
                                original.payloadLength(), original.offset(), corrupted,
                                original.done(), original.membership());
                        return new PeerMessage(message.type(), message.requestId(),
                                message.clusterId(), message.groupId(), message.sourceNodeId(),
                                SnapshotPeerCodec.encode(changed));
                    });
            fixture.start(follower);
            fixture.network.heal();
            fixture.awaitConverged(15, List.of(1L, 2L, 3L, 4L, 5L));
            assertEquals(1, fixture.network.mutatedCount());
            assertTrue(new FileSnapshotStorage(root.resolve("storage"),
                    fixture.cluster.id(follower), GROUP).latest().isPresent());
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final FaultNetwork network = new FaultNetwork();
        private final Map<NodeId, CounterStateMachine> counters = new ConcurrentHashMap<>();
        private final ClusterHarness cluster;

        Fixture(Path root) {
            cluster = ClusterHarness.typedWithTransport(root, 3,
                    new ElectionConfig(Duration.ofMillis(300), Duration.ofMillis(600),
                            Duration.ofMillis(70)),
                    List.of(GROUP),
                    (node, group) -> {
                        CounterStateMachine counter = new CounterStateMachine(100_000);
                        counters.put(node, counter);
                        return counter;
                    },
                    (node, aeron) -> new FaultTransportConfig(node, aeron, network));
            for (int index = 0; index < 3; index++) {
                network.register(cluster.id(index), cluster.endpoint(index));
            }
        }

        void start() {
            cluster.startAll();
        }

        void start(int index) {
            cluster.start(index);
        }

        void stop(int index) {
            cluster.stop(index);
        }

        int leader() {
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            return cluster.leaderIndex(GROUP);
        }

        void write(int leader, long amount) throws Exception {
            byte[] encoded = new DefaultCommandCodec().encode(new CounterStateMachine.Add(amount));
            LogEntry entry = cluster.server(leader).append(GROUP, encoded)
                    .get(WAIT.toSeconds(), TimeUnit.SECONDS);
            try {
                cluster.await(() -> cluster.server(leader).view(GROUP).commitIndex() >= entry.index()
                        && cluster.server(leader).applyView(GROUP).appliedIndex() >= entry.index(), WAIT);
            } catch (AssertionError failure) {
                throw new AssertionError("Snapshot write index=" + entry.index() + " leader=" + leader
                        + "; " + describe(), failure);
            }
        }

        String describe() {
            return "views=" + java.util.stream.IntStream.range(0, 3)
                    .mapToObj(index -> cluster.server(index) == null ? "stopped"
                            : cluster.server(index).view(GROUP).toString())
                    .toList() + "; faults=" + network.describe();
        }

        SnapshotDescriptor capture(int leader) throws Exception {
            return cluster.server(leader).captureSnapshot(GROUP)
                    .get(WAIT.toSeconds(), TimeUnit.SECONDS);
        }

        CounterStateMachine counter(int index) {
            return counters.get(cluster.id(index));
        }

        void awaitConverged(long value, List<Long> amounts) {
            cluster.await(() -> counters.size() == 3
                    && counters.values().stream().allMatch(counter ->
                    counter.observedValue() == value
                            && counter.appliedAmounts().equals(amounts)), WAIT);
        }

        @Override
        public void close() {
            try {
                cluster.close();
            } finally {
                network.close();
            }
        }
    }
}
