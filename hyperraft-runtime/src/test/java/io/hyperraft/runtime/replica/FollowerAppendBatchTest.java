package io.hyperraft.runtime.replica;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.replication.follower.FollowerReplication;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.FollowerAppendBatch.Pairing;
import io.hyperraft.runtime.replica.ReplicaElectionPersistenceTest.ManualStorageExecutor;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises the actual owner, peer codec and durable journal under controlled
 * delivery. No timer, worker scheduling delay or election is required.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class FollowerAppendBatchTest {
    private static final String COORDINATED = "hyperraft.experimental.coordinatedWrites";
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final GroupId GROUP = new GroupId("group");
    private static final NodeId LOCAL = new NodeId("local");
    private static final NodeId LEADER = new NodeId("leader");
    private static final NodeId OTHER = new NodeId("other");
    private static final GroupMembership MEMBERSHIP =
            GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(LOCAL, LEADER, OTHER)));
    private static final Map<NodeId, Endpoint> ENDPOINTS = Map.of(
            LOCAL, new Endpoint("localhost", 9101), LEADER, new Endpoint("localhost", 9102),
            OTHER, new Endpoint("localhost", 9103));

    /**
     * A trailing RPC can arrive while the first command is queued. One
     * force covers the full pair without conferring the earlier commit
     * advertisement on the newly appended suffix.
     */
    @Test
    void fullLatePairPreservesBothRpcBoundsAndSurvivesRecovery(@TempDir Path root) {
        try (var fixture = new Fixture(root, true, true, true)) {
            fixture.deliver(51, request(0, entries(1, 32), 99));
            fixture.replica.step();
            fixture.deliver(52, request(32, entries(33, 64), 4));
            fixture.worker.completeNext();
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA), fixture.forces);
            var restored = new FileLogStorage(root, LOCAL, GROUP);
            assertEquals(32, restored.commitIndex());
            assertEquals(64, restored.lastIndex());
            fixture.replica.step();
            fixture.assertResponse(0, 51, 32);
            fixture.assertResponse(1, 52, 64);
        }
    }

    @Test
    void lateDataCanCarryOnlyItsAuthorizedCommitAtWorkerClaim(@TempDir Path root) {
        try (var fixture = new Fixture(root, true, true, true)) {
            fixture.seedUncommittedPrefix();
            fixture.deliver(51, request(32, List.of(), 99));
            fixture.replica.step();
            fixture.deliver(52, request(32, entries(33, 64), 0));
            fixture.deliver(53, request(64, entries(65, 66), 64));
            fixture.worker.completeNext();
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA), fixture.forces);
            assertEquals(64, fixture.log.lastIndex());
            assertEquals(32, fixture.log.commitIndex());
            assertTrue(fixture.transport.sent.isEmpty());
            fixture.replica.step();
            fixture.assertResponse(0, 51, 32);
            fixture.assertResponse(1, 52, 64);
            fixture.worker.completeNext();
            fixture.replica.step();
            fixture.assertResponse(2, 53, 66);
            assertEquals(64, new FileLogStorage(root, LOCAL, GROUP).commitIndex());
        }
    }

    @Test
    void closingTheInboxRevokesOnlyTheUnclaimedSuccessor(@TempDir Path root) throws Exception {
        try (var fixture = new Fixture(root, true, true, true)) {
            fixture.deliver(51, request(0, entries(1, 32), 32));
            fixture.replica.step();
            fixture.deliver(52, request(32, entries(33, 64), 64));
            var drain = fixture.replica.stopAndDrain().toCompletableFuture();
            assertFalse(drain.isDone());
            fixture.worker.completeNext();
            drain.get(2, TimeUnit.SECONDS);
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(32, new FileLogStorage(root, LOCAL, GROUP).lastIndex());
        }
    }

    @Test
    void aLateHigherTermBlocksPairingAndCannotBeSkipped(@TempDir Path root) {
        try (var fixture = new Fixture(root, true, true, true)) {
            fixture.deliver(51, request(0, entries(1, 32), 16));
            fixture.replica.step();
            fixture.deliver(52, new Replication(2, LEADER, 32, 1, 32, List.of()));
            fixture.deliver(53, request(32, entries(33, 64), 64));
            fixture.worker.completeNext();
            assertEquals(32, fixture.log.lastIndex());
            assertEquals(16, fixture.log.commitIndex());
            fixture.replica.step();
            fixture.assertResponse(0, 51, 32);
            assertEquals(1, fixture.transport.sent.size());
        }
    }

    @Test
    void latePairFailureHasNeitherApplyNorAck(@TempDir Path root) throws Exception {
        try (var fixture = new Fixture(root, true, true, true)) {
            fixture.deliver(51, request(0, entries(1, 32), 16));
            fixture.replica.step();
            fixture.deliver(52, request(32, List.of(), 32));
            Path path = ReplicaStorageDirectory.at(root, LOCAL, GROUP).path().resolve("log.meta");
            Files.write(path, new byte[] {1}, StandardOpenOption.APPEND);
            fixture.worker.completeNext();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(0, fixture.apply.view(GROUP).appliedIndex());
            assertEquals(0, new FileLogStorage(root, LOCAL, GROUP).commitIndex());
        }
    }

    @Test
    void oneForcedPublicationRepliesWithEachOriginalIdentityAndCommitCap(@TempDir Path root) {
        try (var fixture = new Fixture(root, true)) {
            fixture.deliverPair();
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(0, fixture.log.lastIndex());
            fixture.worker.completeNext();
            assertEquals(64, fixture.log.lastIndex());
            assertEquals(32, fixture.log.commitIndex(), "first request cannot commit the second");
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA), fixture.forces);
            assertTrue(fixture.transport.sent.isEmpty(), "worker cannot send a protocol response");
            fixture.replica.step();
            fixture.assertResponse(0, 51, 32);
            fixture.assertResponse(1, 52, 64);
            assertEquals(2, fixture.transport.sent.size());
            var restored = new FileLogStorage(root, LOCAL, GROUP);
            assertEquals(entries(1, 64), restored.entries(1, 64));
            assertEquals(32, restored.commitIndex());
        }
    }

    @Test
    void disabledPipelineKeepsTwoIndependentOperations(@TempDir Path root) {
        try (var fixture = new Fixture(root, false)) {
            fixture.deliverPair();
            fixture.worker.completeNext();
            fixture.replica.step();
            assertEquals(32, fixture.log.lastIndex());
            fixture.assertResponse(0, 51, 32);
            assertEquals(1, fixture.transport.sent.size());
            fixture.worker.completeNext();
            fixture.replica.step();
            fixture.assertResponse(1, 52, 64);
            assertEquals(2, fixture.forces.size());
        }
    }

    @Test
    void queuedDataCanPublishAPrecedingCommitWithoutExpandingItsMatch(@TempDir Path root) {
        try (var fixture = new Fixture(root, true, true)) {
            fixture.seedUncommittedPrefix();
            fixture.deliver(51, request(32, List.of(), 99));
            fixture.deliver(52, request(32, entries(33, 64), 0));
            fixture.replica.step();
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(0, fixture.log.commitIndex());
            fixture.worker.completeNext();
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA), fixture.forces);
            assertTrue(fixture.transport.sent.isEmpty());
            fixture.replica.step();
            fixture.assertResponse(0, 51, 32);
            fixture.assertResponse(1, 52, 64);
            assertEquals(2, fixture.transport.sent.size());
            var reopened = new FileLogStorage(root, LOCAL, GROUP);
            assertEquals(32, reopened.commitIndex());
            assertEquals(entries(1, 64), reopened.entries(1, 64));
        }
    }

    @Test
    void queuedCommitAdvancesBeyondTheDataRpcOnlyAfterSharedForce(@TempDir Path root) {
        try (var fixture = new Fixture(root, true, true)) {
            fixture.deliver(51, request(0, entries(1, 32), 16));
            fixture.deliver(52, request(32, List.of(), 99));
            fixture.replica.step();
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(0, fixture.log.commitIndex());
            fixture.worker.completeNext();
            assertEquals(32, fixture.log.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA), fixture.forces);
            assertTrue(fixture.transport.sent.isEmpty());
            fixture.replica.step();
            fixture.assertResponse(0, 51, 32);
            fixture.assertResponse(1, 52, 32);
            assertEquals(2, fixture.transport.sent.size());
            var reopened = new FileLogStorage(root, LOCAL, GROUP);
            assertEquals(32, reopened.commitIndex());
            assertEquals(entries(1, 32), reopened.entries(1, 32));
        }
    }

    @Test
    void failedSharedCommitCannotReleaseAnEarlierEligibleDataPrefix(@TempDir Path root) throws Exception {
        try (var fixture = new Fixture(root, true, true)) {
            fixture.deliver(51, request(0, entries(1, 32), 16));
            fixture.deliver(52, request(32, List.of(), 32));
            fixture.replica.step();
            Path path = ReplicaStorageDirectory.at(root, LOCAL, GROUP).path().resolve("log.meta");
            Files.write(path, new byte[] {1}, StandardOpenOption.APPEND);
            fixture.worker.completeNext();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            fixture.replica.stopAndDrain().toCompletableFuture().get(2, TimeUnit.SECONDS);
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(0, fixture.apply.view(GROUP).appliedIndex());
            var reopened = new FileLogStorage(root, LOCAL, GROUP);
            assertEquals(0, reopened.lastIndex());
            assertEquals(0, reopened.commitIndex());
        }
    }

    @ParameterizedTest
    @CsvSource({"false,true", "true,false"})
    void bothOptionsAreRequiredForCommitSharing(boolean pipeline, boolean coalescing, @TempDir Path root) {
        try (var fixture = new Fixture(root, pipeline, coalescing)) {
            fixture.deliver(51, request(0, entries(1, 32), 16));
            fixture.deliver(52, request(32, List.of(), 32));
            fixture.replica.step();
            fixture.worker.completeNext();
            fixture.replica.step();
            fixture.assertResponse(0, 51, 32);
            assertEquals(1, fixture.transport.sent.size());
            assertEquals(16, fixture.log.commitIndex());
            fixture.worker.completeNext();
            fixture.replica.step();
            fixture.assertResponse(1, 52, 32);
            assertEquals(32, fixture.log.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.METADATA),
                    fixture.forces);
        }
    }

    @Test
    void commitWithoutAQueuedSuccessorDoesNotWaitForALateAppend(@TempDir Path root) {
        try (var fixture = new Fixture(root, true, true)) {
            fixture.seedUncommittedPrefix();
            fixture.deliver(51, request(32, List.of(), 32));
            fixture.replica.step();
            fixture.deliver(52, request(32, entries(33, 64), 32));
            fixture.worker.completeNext();
            fixture.replica.step();
            fixture.assertResponse(0, 51, 32);
            assertEquals(1, fixture.transport.sent.size());
            assertEquals(32, fixture.log.lastIndex());
            assertEquals(32, fixture.log.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.METADATA), fixture.forces);
            fixture.worker.completeNext();
            fixture.replica.step();
            fixture.assertResponse(1, 52, 64);
        }
    }

    @Test
    void probesWithoutNewProgressAndTwoEmptyRequestsRetainTheirOwnTurns(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, GROUP);
        log.append(entries(1, 32));
        log.commit(12);
        var data = request(32, entries(33, 64), 42);
        var commit = request(32, List.of(), 32);
        assertSeparate(log, request(32, List.of(), 12), data);
        assertSeparate(log, commit, request(32, List.of(), 20));
        assertSeparate(log, data, request(64, List.of(), 42));
        assertSeparate(log, data, request(63, List.of(), 63));
        assertSeparate(log, data, new Replication(1, LEADER, 64, 0, 64, List.of()));
        assertSeparate(log, data, new Replication(2, LEADER, 64, 1, 64, List.of()));
        assertSeparate(log, new Replication(1, LEADER, 32, 0, 32, List.of()), data);
    }

    private static void assertSeparate(FileLogStorage log, Replication a, Replication b) {
        var inbox = inbox();
        var first = new PeerRequest<>(LEADER, 51, a);
        var second = envelope(52, LEADER, b);
        assertEquals(PeerAdmission.ACCEPTED, inbox.receive(second));
        assertEquals(List.of(first), FollowerAppendBatch.take(first, log, inbox, Pairing.WITH_COMMIT).requests());
        assertTrue(inbox.drain(message -> assertSame(second, message), ignored -> fail()));
        inbox.stop(new IllegalStateException("finished"));
    }

    @Test
    void failedPhysicalPublicationCannotAcknowledgeEitherRpc(@TempDir Path root) throws Exception {
        try (var fixture = new Fixture(root, true)) {
            fixture.deliverPair();
            Path path = ReplicaStorageDirectory.at(root, LOCAL, GROUP).path().resolve("log.meta");
            Files.write(path, new byte[] {1}, StandardOpenOption.APPEND);
            fixture.worker.completeNext();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            String failure = fixture.replica.view().failure();
            assertNotNull(failure);
            assertTrue(failure.contains("publication journal size changed"), failure);
            fixture.replica.stopAndDrain().toCompletableFuture().get(2, TimeUnit.SECONDS);
            assertEquals(failure, fixture.replica.view().failure());
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(0, new FileLogStorage(root, LOCAL, GROUP).lastIndex());
        }
    }

    @Test
    void stoppingBeforeTheWorkerCompletesSuppressesBothAcksAndDrainsTheWrite(@TempDir Path root)
            throws Exception {
        try (var fixture = new Fixture(root, true)) {
            fixture.deliverPair();
            var drained = fixture.replica.stopAndDrain().toCompletableFuture();
            assertFalse(drained.isDone());
            fixture.worker.completeNext();
            drained.get(2, TimeUnit.SECONDS);
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(64, new FileLogStorage(root, LOCAL, GROUP).lastIndex());
        }
    }

    @Test
    void incompatibleHeadRemainsQueuedAndNoLaterMessageIsInspected(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, GROUP);
        var first = new PeerRequest<>(LEADER, 51, request(0, entries(1, 1), 0));
        var second = request(1, entries(2, 2), 0);
        for (var head : List.of(
                envelope(52, OTHER, second),
                envelope(51, LEADER, second),
                envelope(52, LEADER, new Replication(1, OTHER, 1, 1, 0, entries(2, 2))),
                envelope(52, LEADER, new Replication(2, LEADER, 1, 1, 0, entries(2, 2))),
                envelope(52, LEADER, new Replication(1, LEADER, 1, 0, 0, entries(2, 2))),
                envelope(52, LEADER, request(2, entries(3, 3), 0)),
                envelope(52, LEADER, request(1, List.of(), 0)),
                envelope(52, LEADER, request(1, entries(2, 34), 0)),
                envelope(52, LEADER, request(1, List.of(new LogEntry(2, 1, new byte[32768]),
                        new LogEntry(3, 1, new byte[16384])), 0)),
                envelope(52, LEADER, request(1, List.of(
                        new LogEntry(2, 1, LogEntryKind.CONFIGURATION, new byte[] {1})), 0)),
                envelope(52, LEADER, request(1, List.of(
                        new LogEntry(2, 1, LogEntryKind.NO_OP, new byte[0])), 0)),
                new PeerMessage(MessageType.REPLICATION, 52, CLUSTER, GROUP, LEADER, new byte[] {3}),
                new PeerMessage(MessageType.VOTE, 52, CLUSTER, GROUP, LEADER, new byte[0]))) {
            var inbox = inbox();
            assertEquals(PeerAdmission.ACCEPTED, inbox.receive(head));
            assertEquals(PeerAdmission.ACCEPTED, inbox.receive(envelope(53, LEADER, second)));
            assertEquals(List.of(first), FollowerAppendBatch.take(first, log, inbox, Pairing.DATA_ONLY).requests());
            assertTrue(inbox.drain(message -> assertSame(head, message), ignored -> fail()));
            inbox.stop(new IllegalStateException("finished"));
        }
    }

    @Test
    void stalePrefixAndQueuedControlLeaveTheSecondRpcInPlace(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, GROUP);
        var inbox = inbox();
        var first = new PeerRequest<>(LEADER, 51, request(1, entries(2, 2), 0));
        var second = envelope(52, LEADER, request(2, entries(3, 3), 3));
        assertEquals(PeerAdmission.ACCEPTED, inbox.receive(second));
        assertEquals(List.of(first), FollowerAppendBatch.take(first, log, inbox, Pairing.DATA_ONLY).requests());
        log.append(entries(1, 1));
        var control = inbox.transferLeadership(OTHER);
        assertEquals(List.of(first), FollowerAppendBatch.take(first, log, inbox, Pairing.DATA_ONLY).requests());
        assertTrue(inbox.drainBatch(ignored -> fail(), ignored -> fail(), ignored -> fail(),
                transfer -> transfer.result().complete(OTHER)));
        assertEquals(OTHER, control.join());
        var combined = FollowerAppendBatch.take(first, log, inbox, Pairing.DATA_ONLY);
        assertEquals(2, combined.requests().size());
        var head = new FollowerReplication().inspect(log, first.payload());
        var publication = combined.publication(head, log.lastIndex());
        assertEquals(3, publication.commitIndex());
        assertEquals(3, publication.matchIndex());
        assertEquals(entries(2, 3), publication.replacement());
        assertThrows(IllegalStateException.class, () -> combined.publication(head, log.lastIndex() + 1));
        assertFalse(inbox.drain(ignored -> fail(), ignored -> fail()));
        inbox.stop(new IllegalStateException("finished"));
    }

    private static ReplicaInbox inbox() {
        var inbox = new ReplicaInbox(new ReplicaTopology(CLUSTER, GROUP, LOCAL, MEMBERSHIP, ENDPOINTS));
        inbox.start();
        return inbox;
    }

    private static List<LogEntry> entries(long first, long last) {
        return LongStream.rangeClosed(first, last)
                .mapToObj(index -> new LogEntry(index, 1, new byte[] {(byte) index})).toList();
    }

    private static Replication request(long previous, List<LogEntry> entries, long commit) {
        return new Replication(1, LEADER, previous, previous == 0 ? 0 : 1, commit, entries);
    }

    private static PeerMessage envelope(long id, NodeId source, Replication request) {
        return new PeerMessage(MessageType.REPLICATION, id, CLUSTER, GROUP, source, RaftPeerCodec.encode(request));
    }

    /**
     * Exercise queued and late third requests, duplicate identities,
     * incomplete ranges, failed metadata and a missing predecessor.
     */
    @ParameterizedTest
    @CsvSource({"0,96", "1,96", "2,64", "3,64", "4,0", "5,64"})
    void lateOrQueuedTriple(int mode, int durable, @TempDir Path root) throws Exception {
        String option = "hyperraft.experimental.windowPublication";
        String previous = System.setProperty(option, "true");
        try (var fixture = new Fixture(root, true, true, true)) {
            fixture.deliver(51, request(0, entries(1, 32), 500));
            if (mode != 1) {
                fixture.replica.step();
            }
            fixture.deliver(52, request(32, entries(33, 64), 49));
            fixture.deliver(mode == 2 ? 51 : 53, mode == 5
                    ? request(65, entries(66, 97), 80)
                    : request(64, entries(65, mode == 3 ? 95 : 96), 80));
            if (mode == 1) {
                fixture.replica.step();
            }
            if (mode == 4) {
                var path = ReplicaStorageDirectory.at(root, LOCAL, GROUP).path().resolve("log.meta");
                Files.write(path, new byte[] {1}, StandardOpenOption.APPEND);
            }
            fixture.worker.completeNext();
            assertTrue(fixture.transport.sent.isEmpty());
            var restored = new FileLogStorage(root, LOCAL, GROUP);
            assertEquals(durable, restored.lastIndex());
            fixture.replica.step();
            if (mode == 4) {
                assertEquals(0, restored.commitIndex());
                assertFalse(fixture.replica.running());
                assertTrue(fixture.transport.sent.isEmpty());
                assertEquals(0, fixture.apply.view(GROUP).appliedIndex());
                return;
            }
            assertEquals(durable == 96 ? 80 : 49, restored.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA), fixture.forces);
            assertEquals(durable / 32, fixture.transport.sent.size());
            for (int i = 0; i < durable / 32; i++) {
                fixture.assertResponse(i, 51 + i, 32 * (i + 1));
            }
        } finally {
            Fixture.restore(option, previous);
        }
    }

    /**
     * A deterministic follower with v2 storage and a caller-driven I/O slot.
     */
    private static final class Fixture implements AutoCloseable {
        private static final String JOURNAL = "hyperraft.experimental.journalV2";
        private static final String COALESCING = "hyperraft.experimental.followerCoalescing";
        private final List<LogIoObserver.ForceTarget> forces = new ArrayList<>();
        private final ManualStorageExecutor worker = new ManualStorageExecutor();
        private final Responses transport = new Responses();
        private final FileLogStorage log;
        private final ApplyCoordinator apply;
        private final ReplicaRuntime replica;
        private final String previousJournal;

        private Fixture(Path root, boolean pipeline) {
            this(root, pipeline, false);
        }

        private Fixture(Path root, boolean pipeline, boolean coalescing) {
            this(root, pipeline, coalescing, false);
        }

        private Fixture(Path root, boolean pipeline, boolean coalescing, boolean coordinated) {
            String old = System.setProperty(COORDINATED, Boolean.toString(coordinated));
            previousJournal = System.setProperty(JOURNAL, "true");
            String previousOrdered = System.setProperty(ReplicaStorage.ORDERED_WRITES, "true");
            String previousPipeline = System.setProperty(ReplicaStorage.WRITE_PIPELINE, Boolean.toString(pipeline));
            String previousCoalescing = System.setProperty(COALESCING, Boolean.toString(coalescing));
            try {
                log = new FileLogStorage(root, LOCAL, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES,
                        new LogIoObserver() {
                            @Override
                            public void forced(ForceTarget target, long nanos) {
                                forces.add(target);
                            }
                        });
                var election = new FileElectionMetadataStorage(root, LOCAL, GROUP);
                election.save(new ElectionMetadata(1, null));
                apply = new ApplyCoordinator(Map.of(GROUP, log), Map.of(GROUP, entry -> {}), 1);
                var config = new ElectionConfig(Duration.ofHours(1), Duration.ofHours(2), Duration.ofSeconds(1));
                replica = new ReplicaRuntime(CLUSTER, GROUP, LOCAL, MEMBERSHIP, ENDPOINTS, config,
                        election, log, transport, apply);
                replica.start(worker);
                forces.clear();
            } catch (RuntimeException | Error failure) {
                restore(JOURNAL, previousJournal);
                throw failure;
            } finally {
                restore(COORDINATED, old);
                restore(COALESCING, previousCoalescing);
                restore(ReplicaStorage.ORDERED_WRITES, previousOrdered);
                restore(ReplicaStorage.WRITE_PIPELINE, previousPipeline);
            }
        }

        private static void restore(String key, String oldValue) {
            if (oldValue == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, oldValue);
            }
        }

        private void deliverPair() {
            deliver(51, request(0, entries(1, 32), 64));
            deliver(52, request(32, entries(33, 64), 0));
            replica.step();
        }

        private void deliver(long id, Replication request) {
            assertEquals(PeerAdmission.ACCEPTED, replica.onPeerMessage(envelope(id, LEADER, request)));
        }

        private void seedUncommittedPrefix() {
            deliver(50, request(0, entries(1, 32), 0));
            replica.step();
            worker.completeNext();
            replica.step();
            assertResponse(0, 50, 32);
            assertEquals(0, log.commitIndex());
            transport.sent.clear();
            forces.clear();
        }

        private void assertResponse(int position, long id, long matched) {
            PeerMessage message = transport.sent.get(position);
            assertEquals(MessageType.REPLICATION_RESULT, message.type());
            assertEquals(id, message.requestId());
            assertEquals(new ReplicationResult(1, true, matched, 0),
                    RaftPeerCodec.replicationResult(message.payload()));
        }

        @Override
        public void close() {
            try {
                replica.close();
                apply.close();
                worker.shutdownNow();
            } finally {
                restore(JOURNAL, previousJournal);
            }
        }
    }

    private static final class Responses implements PeerTransport {
        private final List<PeerMessage> sent = new ArrayList<>();

        @Override
        public void start(PeerInbound inbound, Executor executor) {}

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            assertEquals(ENDPOINTS.get(LEADER), target);
            sent.add(message);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() {}
    }
}
