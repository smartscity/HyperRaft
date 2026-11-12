package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.ConfigurationCodec;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/** Drives the real dispatcher step while controlling each storage completion. */
class ReplicaElectionPersistenceTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final GroupId GROUP = new GroupId("group");
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");

    @Test
    void inheritedCommittedJointWaitsForCurrentTermCommitBeforeStable(
            @TempDir Path directory) throws InterruptedException {
        var timing = new ElectionConfig(
                Duration.ofMillis(120), Duration.ofMillis(190), Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing, 1, true)) {
            Thread.sleep(250);
            fixture.replica.step();
            fixture.grantLatestVoteFromB(1);
            fixture.replica.step();
            fixture.executor.completeNext();
            fixture.replica.step();
            fixture.grantLatestVoteFromB(2);
            fixture.replica.step();
            assertEquals(ReplicaRole.LEADER, fixture.replica.role());
            for (int step = 0; step < 12; step++) {
                fixture.stepWithIo();
            }
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(fixture.replica.queryMembership().configuration() instanceof JointMembership,
                    "an inherited Joint must govern the new term's first committed entry");
            assertEquals(2, fixture.log.lastIndex(), "only the current-term NO_OP may be appended");

            PeerMessage append = fixture.transport.toB.stream()
                    .filter(message -> message.type() == MessageType.REPLICATION)
                    .filter(message -> RaftPeerCodec.replication(message.payload()).entries().stream()
                            .anyMatch(entry -> entry.index() == 2))
                    .reduce((first, last) -> last).orElseThrow();
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    append.requestId(), CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(2, true, 2, 0))));
            for (int step = 0; step < 12; step++) {
                fixture.stepWithIo();
            }
            assertEquals(2, fixture.log.commitIndex());
            assertTrue(fixture.replica.queryMembership().configuration() instanceof StableMembership);
            assertEquals(3, fixture.replica.queryMembership().configurationLogIndex());
        }
    }

    @Test
    void peerIngressLeavesTermUntouchedUntilReplicaOwnerProcessesVote(
            @TempDir Path directory) throws Exception {
        try (Fixture fixture = new Fixture(directory);
                var ingress = Executors.newSingleThreadExecutor();
                var owner = Executors.newSingleThreadExecutor()) {
            long ingressThread = ingress.submit(() -> {
                fixture.requestVote();
                return Thread.currentThread().threadId();
            }).get(2, TimeUnit.SECONDS);
            assertEquals(0, fixture.replica.view().currentTerm());
            assertEquals(new ElectionMetadata(0, null), fixture.metadata.durable);
            assertTrue(fixture.transport.sent.isEmpty());

            long ownerThread = owner.submit(() -> {
                assertTrue(fixture.replica.step());
                return Thread.currentThread().threadId();
            }).get(2, TimeUnit.SECONDS);
            assertNotEquals(ingressThread, ownerThread);
            assertEquals(1, fixture.replica.view().currentTerm());
            assertEquals(new ElectionMetadata(0, null), fixture.metadata.durable);
            assertTrue(fixture.transport.sent.isEmpty());

            fixture.executor.completeNext();
            assertTrue(fixture.transport.sent.isEmpty());
            owner.submit(() -> {
                assertTrue(fixture.replica.step());
                assertEquals(ownerThread, Thread.currentThread().threadId());
            }).get(2, TimeUnit.SECONDS);
            assertEquals(new ElectionMetadata(1, B), fixture.metadata.durable);
            assertEquals(1, fixture.transport.sent.size());
        }
    }

    @Test
    void formalGrantWaitsForTermAndVotePersistence(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.requestVote();
            assertTrue(fixture.replica.step());
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(new ElectionMetadata(0, null), fixture.metadata.durable);

            fixture.executor.completeNext();
            assertTrue(fixture.replica.step());
            assertEquals(new ElectionMetadata(1, B), fixture.metadata.durable);
            assertEquals(1, fixture.transport.sent.size());
            PeerMessage reply = fixture.transport.sent.getFirst();
            assertEquals(42, reply.requestId());
            assertEquals(new VoteResult(1, true), RaftPeerCodec.voteResult(reply.payload()));
        }
    }

    @Test
    void failedVotePersistenceNeverGrantsAndFailsAcceptedWork(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.requestVote();
            fixture.replica.step();
            var append = fixture.replica.append(new byte[] {1});
            fixture.metadata.failSave = true;
            fixture.executor.completeNext();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(new ElectionMetadata(0, null), fixture.metadata.durable);
            assertTrue(append.isCompletedExceptionally());
            assertTrue(fixture.replica.view().failure().contains("injected metadata failure"));
        }
    }

    @Test
    void rejectedStorageSubmissionStopsReplicaWithoutGrant(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.executor.shutdown();
            fixture.requestVote();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(new ElectionMetadata(0, null), fixture.metadata.durable);
        }
    }

    @Test
    void shutdownPreventsGrantAfterUncollectedVoteBecomesDurable(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.requestVote();
            fixture.replica.step();
            var append = fixture.replica.append(new byte[] {1});
            fixture.executor.completeNext();
            fixture.replica.stop();
            assertFalse(fixture.replica.step());
            assertEquals(new ElectionMetadata(1, B), fixture.metadata.durable);
            assertTrue(fixture.transport.sent.isEmpty());
            assertTrue(append.isCompletedExceptionally());
        }
    }

    @Test
    void slowVotePersistenceDoesNotExpireTheGrantedVoteImmediately(@TempDir Path directory)
            throws InterruptedException {
        ElectionConfig timing =
                new ElectionConfig(
                        Duration.ofMillis(120), Duration.ofMillis(190), Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.requestVote();
            fixture.replica.step();
            Thread.sleep(250); // The accepted vote is still waiting for durable completion.
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(new ElectionMetadata(1, B), fixture.metadata.durable);
            assertEquals(1, fixture.transport.sent.size());
            fixture.replica.step();
            assertEquals(
                    0,
                    fixture.replica.view().electionRound(),
                    "grant completion must leave the candidate a full election interval");
        }
    }

    @Test
    void slowSelfVotePersistenceDoesNotDiscardItsCorrelatedQuorum(@TempDir Path directory)
            throws InterruptedException {
        ElectionConfig timing =
                new ElectionConfig(
                        Duration.ofMillis(120), Duration.ofMillis(190), Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            Thread.sleep(250);
            fixture.replica.step();
            PeerMessage preVote =
                    fixture.transport.toB.stream()
                            .filter(message -> message.type() == MessageType.VOTE)
                            .findFirst()
                            .orElseThrow();
            fixture.replica.onPeerMessage(
                    new PeerMessage(
                            MessageType.VOTE_RESULT,
                            preVote.requestId(),
                            CLUSTER,
                            GROUP,
                            B,
                            RaftPeerCodec.encode(new VoteResult(0, true))));
            fixture.replica.step();
            Thread.sleep(250); // The formal request cannot be sent before the self-vote is durable.
            assertEquals(ReplicaRole.FOLLOWER, fixture.replica.role());
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(ReplicaRole.CANDIDATE, fixture.replica.role());
            PeerMessage formal =
                    fixture.transport.toB.stream()
                            .filter(
                                    message ->
                                            message.type() == MessageType.VOTE
                                                    && RaftPeerCodec.vote(message.payload()).phase()
                                                            == VotePhase.ELECTION)
                            .findFirst()
                            .orElseThrow();
            fixture.replica.onPeerMessage(
                    new PeerMessage(
                            MessageType.VOTE_RESULT,
                            formal.requestId(),
                            CLUSTER,
                            GROUP,
                            B,
                            RaftPeerCodec.encode(new VoteResult(1, true))));
            fixture.replica.step();
            assertEquals(ReplicaRole.LEADER, fixture.replica.role());
        }
    }

    @Test
    void queuedLeaderContactPrecedesAnExpiredElectionTimer(@TempDir Path directory)
            throws InterruptedException {
        ElectionConfig timing =
                new ElectionConfig(
                        Duration.ofMillis(120), Duration.ofMillis(190), Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.replica.onPeerMessage(
                    new PeerMessage(
                            MessageType.REPLICATION,
                            51,
                            CLUSTER,
                            GROUP,
                            B,
                            RaftPeerCodec.encode(new Replication(1, B, 0, 0, 0, List.of()))));
            Thread.sleep(250); // Simulate a dispatcher delayed beyond its timer with input already
            // ready.
            fixture.replica.step();
            assertEquals(
                    0,
                    fixture.replica.view().electionRound(),
                    "queued leader contact must be processed before starting another election");
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(B, fixture.replica.view().leaderId());
        }
    }

    @Test
    void rejectedHigherTermVotePersistsTheNewTermBeforeReply(@TempDir Path directory) {
        ElectionConfig timing =
                new ElectionConfig(Duration.ofHours(1), Duration.ofHours(2), Duration.ofSeconds(1));
        try (Fixture fixture = new Fixture(directory, timing, 3)) {
            fixture.replica.onPeerMessage(
                    new PeerMessage(
                            MessageType.VOTE,
                            42,
                            CLUSTER,
                            GROUP,
                            B,
                            RaftPeerCodec.encode(new Vote(4, B, 0, 0, VotePhase.ELECTION))));
            fixture.replica.step();
            assertEquals(new ElectionMetadata(3, null), fixture.metadata.durable);
            assertTrue(fixture.transport.sent.isEmpty());
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(new ElectionMetadata(4, null), fixture.metadata.durable);
            assertEquals(1, fixture.transport.sent.size());
            assertEquals(
                    new VoteResult(4, false),
                    RaftPeerCodec.voteResult(fixture.transport.sent.getFirst().payload()));
        }
    }

    @Test
    void localAppendAdmissionCannotPostponeAnOverdueLeaderHeartbeat(@TempDir Path directory)
            throws InterruptedException {
        ElectionConfig timing =
                new ElectionConfig(
                        Duration.ofMillis(120), Duration.ofMillis(190), Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            Thread.sleep(250);
            fixture.replica.step();
            fixture.grantLatestVoteFromB(0);
            fixture.replica.step();
            fixture.executor.completeNext();
            fixture.replica.step();
            fixture.grantLatestVoteFromB(1);
            fixture.replica.step();
            assertEquals(ReplicaRole.LEADER, fixture.replica.role());
            fixture.executor.completeNext(); // Make the leader's NO_OP durable.
            fixture.replica.step();
            int sent = fixture.transport.sent.size();
            var append = fixture.replica.append(new byte[] {1});
            Thread.sleep(300); // Both heartbeat and unanswered replication retry are due.
            fixture.replica.step();
            assertTrue(
                    fixture.transport.sent.size() > sent,
                    "an admitted append must not postpone an already-due heartbeat behind its I/O");
            assertFalse(append.isDone());
        }
    }

    @Test
    void slowReplicationPersistenceLeavesTimeForTheNextHeartbeat(@TempDir Path directory)
            throws InterruptedException {
        ElectionConfig timing =
                new ElectionConfig(
                        Duration.ofMillis(120), Duration.ofMillis(190), Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.replica.onPeerMessage(
                    new PeerMessage(
                            MessageType.REPLICATION,
                            51,
                            CLUSTER,
                            GROUP,
                            B,
                            RaftPeerCodec.encode(
                                    new Replication(
                                            1,
                                            B,
                                            0,
                                            0,
                                            0,
                                            List.of(new LogEntry(1, 1, new byte[] {1}))))));
            fixture.replica.step();
            fixture.executor.completeNext(); // Term persistence precedes replication acceptance.
            fixture.replica.step();
            assertTrue(fixture.transport.sent.isEmpty());
            Thread.sleep(250); // Replica protocol dispatch waits for the accepted log write.
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(1, fixture.transport.sent.size());
            assertTrue(
                    RaftPeerCodec.replicationResult(fixture.transport.sent.getFirst().payload())
                            .success());
            fixture.replica.step();
            assertEquals(0, fixture.replica.view().electionRound());
            assertEquals(B, fixture.replica.view().leaderId());
        }
    }

    @Test
    void completionContinuesBoundedAdmissionWithoutDrainingBacklog(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            var receipts = new ArrayList<CompletableFuture<LogEntry>>();
            for (int i = 0; i < 512; i++) {
                receipts.add(fixture.replica.append(new byte[] {(byte) i}));
            }
            fixture.replica.step();
            fixture.executor.completeNext();
            fixture.replica.step();
            assertTrue(receipts.stream().anyMatch(CompletableFuture::isDone));
            assertTrue(fixture.log.lastIndex() >= 33 && fixture.log.lastIndex() < 513,
                    "a bounded owner turn can coalesce several batches but not the entire backlog");
            assertTrue(fixture.executor.pending != null,
                    "same completion turn should submit the next bounded batch");
            assertFalse(receipts.getLast().isDone(), "one turn cannot drain the backlog");
        }
    }

    @Test
    void commitOnlyReplicatesDuringHeldCommitAndRechecksLaterAcknowledgements(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        var settings = new io.hyperraft.runtime.config.AppendSettings(
                1, 49152, 32, 49152, Duration.ZERO);
        try (Fixture fixture = new Fixture(directory, timing, 0, false, settings)) {
            fixture.electAndCommitNoOp();
            fixture.log.append(java.util.stream.LongStream.rangeClosed(2, 65)
                    .mapToObj(index -> new LogEntry(index, 1, new byte[] {(byte) index})).toList());
            Thread.sleep(40);
            for (int i = 0; i < 4; i++) {
                fixture.replica.step();
            }
            PeerMessage first = fixture.transport.toB.stream()
                    .filter(message -> message.type() == MessageType.REPLICATION)
                    .filter(message -> RaftPeerCodec.replication(message.payload()).entries().size() == 32)
                    .findFirst().orElseThrow();
            assertEquals(2, RaftPeerCodec.replication(first.payload()).entries().getFirst().index());
            int before = fixture.transport.toB.size();
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    first.requestId(), CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(1, true, 33, 0))));
            fixture.replica.step();
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(fixture.executor.pending != null, "commit is queued but deliberately not run");
            var waiting = fixture.replica.append(new byte[] {66});
            for (int i = 0; i < 4; i++) {
                fixture.replica.step();
            }
            assertFalse(waiting.isDone(), "logical admission cannot complete a receipt before storage");
            var nextAdmission = fixture.replica.append(new byte[] {67});
            assertFalse(nextAdmission.isCompletedExceptionally(),
                    "held COMMIT must allow the first request to leave capacity-one ingress");
            assertEquals(65, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex(), "no commit publication before persistence");
            assertTrue(fixture.transport.toB.subList(before, fixture.transport.toB.size()).stream()
                    .filter(message -> message.type() == MessageType.REPLICATION)
                    .map(message -> RaftPeerCodec.replication(message.payload()))
                    .anyMatch(request -> request.prevLogIndex() == 33 && request.entries().size() == 32),
                    "next durable memory batch must send while commit I/O is held");
            PeerMessage second = fixture.transport.toB.getLast();
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    second.requestId(), CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(1, true, 65, 0))));
            fixture.replica.step();
            assertEquals(1, fixture.log.commitIndex(), "observed ACK cannot finish held commit I/O");
            fixture.executor.completeNext();
            assertEquals(65, fixture.log.commitIndex(),
                    "both qualified targets may share the held commit and append publication");
            fixture.replica.step();
            assertEquals(65, fixture.log.commitIndex());
            try (var recovered = new FileLogStorage(directory, A, GROUP)) {
                assertEquals(65, recovered.commitIndex());
            }
            assertTrue(fixture.log.lastIndex() >= 66,
                    "the autonomous worker persisted the append before any later owner collection");
            for (int turn = 0; turn < 4 && !waiting.isDone(); turn++) {
                fixture.replica.step(); // Only collect ready receipts; do not execute more I/O.
                assertEquals(65, fixture.log.commitIndex(),
                        "owner collection cannot commit the new append without its quorum");
            }
            assertTrue(waiting.isDone(), "bounded owner turns collect the already durable append receipt");
            assertEquals(66, waiting.join().index(),
                    "the autonomous consumer drains queued appends after the held commit");
            assertTrue(fixture.log.lastIndex() >= 66,
                    "a successful append receipt still requires local durability");
            assertEquals(65, fixture.log.commitIndex(),
                    "the later ACK needs no retransmission, second worker execution or fresh response");
        }
    }

    @Test
    void oldDurableEntriesSendWhileNewAppendStorageIsHeld(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            // A completed local prefix that this peer has not received yet.
            fixture.log.append(List.of(new LogEntry(2, 1, new byte[] {2}),
                    new LogEntry(3, 1, new byte[] {3})));
            Thread.sleep(40);
            int before = fixture.transport.toB.size();
            var next = fixture.replica.append(new byte[] {4});
            fixture.replica.step();
            for (int i = 0; i < 3; i++) {
                fixture.replica.step();
            }
            assertFalse(next.isDone());
            assertEquals(3, fixture.log.lastIndex(), "new append I/O is still held");
            assertTrue(fixture.transport.toB.subList(before, fixture.transport.toB.size()).stream()
                    .filter(message -> message.type() == MessageType.REPLICATION)
                    .map(message -> RaftPeerCodec.replication(message.payload()))
                    .anyMatch(request -> request.prevLogIndex() == 1
                            && request.prevLogTerm() == 1
                            && request.entries().size() == 2
                            && request.entries().getLast().index() == 3),
                    "old durable batch must send before completing the new append");
        }
    }

    @Test
    void batchedAppendOverlapsReplicationButCannotCommitBeforeLocalDurability(
            @TempDir Path directory) throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            long before = fixture.log.lastIndex();
            var receipts = new ArrayList<CompletableFuture<LogEntry>>();
            for (int i = 0; i < 8; i++) {
                receipts.add(fixture.replica.append(new byte[] {(byte) i}));
            }
            fixture.replica.step();
            PeerMessage sent = fixture.transport.toB.getLast();
            Replication batch = RaftPeerCodec.replication(sent.payload());
            assertEquals(8, batch.entries().size(), "real list crosses the replication boundary");
            assertEquals(before, fixture.log.lastIndex(), "I/O has not run yet");
            assertTrue(receipts.stream().noneMatch(CompletableFuture::isDone));
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    sent.requestId(), CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(batch.term(), true, before + 8, 0))));
            fixture.replica.step();
            assertEquals(before, fixture.log.commitIndex(), "early ACK must wait for durable local copy");
            fixture.executor.completeNext();
            assertEquals(before + 8, fixture.log.lastIndex());
            assertTrue(receipts.stream().noneMatch(CompletableFuture::isDone),
                    "only the Replica owner completes receipts");
            fixture.replica.step();
            for (int i = 0; i < 8; i++) {
                LogEntry entry = receipts.get(i).join();
                assertEquals(before + i + 1, entry.index());
                assertEquals((byte) i, entry.payload()[0]);
            }
            for (int i = 0; i < 12; i++) {
                fixture.stepWithIo();
            }
            assertEquals(before + 8, fixture.log.commitIndex());
            FileLogStorage reopened = new FileLogStorage(directory, A, GROUP);
            assertEquals(before + 8, reopened.commitIndex());
            for (int i = 0; i < 8; i++) {
                assertEquals((byte) i, reopened.entry(before + i + 1).orElseThrow().payload()[0]);
            }
        }
    }

    @Test
    void rejectedEarlyCommitCompletesEveryDurableAppendReceipt(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            long before = fixture.log.commitIndex();
            var receipts = new ArrayList<CompletableFuture<LogEntry>>();
            for (int i = 0; i < 8; i++) {
                receipts.add(fixture.replica.append(new byte[] {(byte) i}));
            }
            fixture.replica.step();
            PeerMessage sent = fixture.transport.toB.getLast();
            Replication batch = RaftPeerCodec.replication(sent.payload());
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    sent.requestId(), CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(batch.term(), true, before + 8, 0))));
            fixture.replica.step();
            fixture.executor.completeNext();
            fixture.executor.shutdown();
            fixture.replica.step();
            assertTrue(receipts.stream().allMatch(CompletableFuture::isDone),
                    "commit admission failure must not abandon already-durable local receipts");
            for (int i = 0; i < receipts.size(); i++) {
                assertEquals(before + i + 1, receipts.get(i).join().index(),
                        "local append receipts certify durability only, not commit or Apply");
            }
            assertEquals(before, fixture.log.commitIndex());
            assertFalse(fixture.replica.running());
        }
    }

    @Test
    void stalePreparedTermCannotReserveOrAppendIntoNewLeadership(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            long before = fixture.log.lastIndex();
            var stale = fixture.replica.append(new byte[] {7}, null, 0);
            var current = fixture.replica.append(new byte[] {8}, null, 1);
            fixture.replica.step();
            assertTrue(stale.isCompletedExceptionally());
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(before + 1, current.join().index());
            assertEquals(before + 1, fixture.log.lastIndex());
            assertEquals(8, fixture.log.entry(before + 1).orElseThrow().payload()[0]);
        }
    }

    @Test
    void stoppingPendingBatchRejectsEveryReceiptAndLateIoCannotResurrectThem(
            @TempDir Path directory) throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            long committed = fixture.log.commitIndex();
            var receipts = new ArrayList<CompletableFuture<LogEntry>>();
            for (int i = 0; i < 8; i++) {
                receipts.add(fixture.replica.append(new byte[] {(byte) i}));
            }
            fixture.replica.step();
            fixture.replica.stop();
            assertTrue(receipts.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            fixture.executor.completeNext();
            fixture.replica.step();
            assertTrue(receipts.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertEquals(committed, fixture.log.commitIndex());
            assertEquals(committed, new FileLogStorage(directory, A, GROUP).commitIndex());
        }
    }

    @Test
    void retainedStorageAndIngressBoundsRejectBeforeShutdown(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        var settings = new io.hyperraft.runtime.config.AppendSettings(
                1, 49152, 1, 49152, Duration.ZERO);
        try (Fixture fixture = new Fixture(directory, timing, 0, false, settings)) {
            fixture.electAndCommitNoOp();
            long durable = fixture.log.lastIndex();
            var first = fixture.replica.append(new byte[] {1});
            fixture.replica.step();
            var second = fixture.replica.append(new byte[] {2});
            fixture.replica.step();
            var overflow = fixture.replica.append(new byte[] {3});
            assertTrue(overflow.isCompletedExceptionally(),
                    "one retained storage entry plus capacity-one ingress is the configured bound");
            assertEquals(durable, fixture.log.lastIndex());
            assertFalse(first.isDone());
            assertFalse(second.isDone());
            fixture.replica.stop();
            assertTrue(first.isCompletedExceptionally());
            assertTrue(second.isCompletedExceptionally());
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(durable, fixture.log.lastIndex(), "unstarted work must be canceled on stop");
        }
    }

    @Test
    void delayedFirstBatchPreservesContiguousDurabilityAndNoEarlySecondReceipt(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            long before = fixture.log.lastIndex();
            var first = fixture.replica.append(new byte[] {1});
            fixture.replica.step();
            var second = fixture.replica.append(new byte[] {2});
            fixture.replica.step();
            var third = fixture.replica.append(new byte[] {3});
            fixture.replica.step();
            assertEquals(before, fixture.log.lastIndex());
            fixture.executor.completeNext();
            assertEquals(before + 3, fixture.log.lastIndex(),
                    "all admitted storage must progress without protocol completion collection");
            assertFalse(first.isDone());
            assertFalse(second.isDone());
            assertFalse(third.isDone());
            fixture.replica.step();
            assertEquals(before + 1, first.join().index());
            fixture.replica.step();
            fixture.replica.step();
            assertEquals(before + 2, second.join().index());
            assertEquals(before + 3, third.join().index());
            assertEquals(before + 3, fixture.log.lastIndex());
            assertEquals(before, fixture.log.commitIndex(), "local durability is not quorum success");
        }
    }

    @Test
    void queuedAppendsNeedNoOwnerResubmissionAfterWorkerFinishes(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            var first = fixture.replica.append(new byte[] {1});
            fixture.replica.step();
            var queued = fixture.replica.append(new byte[] {2});
            fixture.replica.step();
            fixture.executor.completeNext();
            fixture.executor.shutdown();
            fixture.replica.step();
            assertTrue(first.isDone());
            assertFalse(first.isCompletedExceptionally());
            fixture.replica.step();
            assertTrue(queued.isDone());
            assertFalse(queued.isCompletedExceptionally());
            assertEquals(3, fixture.log.lastIndex(),
                    "both queued appends finish before shutdown without owner resubmission");
        }
    }

    @Test
    void queuedHigherTermMessageSuppressesFurtherAheadAdmission(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        var settings = new io.hyperraft.runtime.config.AppendSettings(
                1, 49152, 1, 49152, Duration.ZERO);
        try (Fixture fixture = new Fixture(directory, timing, 0, false, settings)) {
            fixture.electAndCommitNoOp();
            var active = fixture.replica.append(new byte[] {1});
            fixture.replica.step();
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.VOTE, 999, CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new Vote(2, B, 100, 1, VotePhase.ELECTION))));
            var waiting = fixture.replica.append(new byte[] {2});
            fixture.replica.step();
            assertTrue(fixture.replica.append(new byte[] {3}).isCompletedExceptionally(),
                    "control traffic must prevent refilling the ahead pipeline");
            fixture.executor.completeNext();
            for (int i = 0; i < 8; i++) {
                fixture.stepWithIo();
            }
            assertEquals(2, fixture.replica.view().currentTerm());
            assertTrue(waiting.isCompletedExceptionally());
            assertEquals(2, fixture.log.lastIndex());
            assertTrue(active.isDone());
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final ManualStorageExecutor executor = new ManualStorageExecutor();
        private final ControlledMetadata metadata = new ControlledMetadata();
        private final RecordingTransport transport = new RecordingTransport();
        private final FileLogStorage log;
        private final ApplyCoordinator apply;
        private final ReplicaRuntime replica;

        private Fixture(Path directory) {
            this(
                    directory,
                    new ElectionConfig(
                            Duration.ofHours(1), Duration.ofHours(2), Duration.ofSeconds(1)));
        }

        private Fixture(Path directory, ElectionConfig timing) {
            this(directory, timing, 0);
        }

        private Fixture(Path directory, ElectionConfig timing, long initialTerm) {
            this(directory, timing, initialTerm, false);
        }

        private Fixture(Path directory, ElectionConfig timing, long initialTerm,
                        boolean committedJoint) {
            this(directory, timing, initialTerm, committedJoint,
                    io.hyperraft.runtime.config.AppendSettings.defaults());
        }

        private Fixture(Path directory, ElectionConfig timing, long initialTerm,
                        boolean committedJoint, io.hyperraft.runtime.config.AppendSettings settings) {
            log = new FileLogStorage(directory, A, GROUP);
            if (initialTerm > 0) {
                if (committedJoint) {
                    var joint = new JointMembership(GroupMembershipConfig.voters(Set.of(A, B, C)),
                            GroupMembershipConfig.voters(Set.of(A, B)));
                    log.append(new LogEntry(1, initialTerm, LogEntryKind.CONFIGURATION,
                            new ConfigurationCodec().encode(joint)));
                    log.commit(1);
                } else {
                    log.append(new LogEntry(1, initialTerm, new byte[] {1}));
                }
                metadata.durable = new ElectionMetadata(initialTerm, null);
            }
            apply = new ApplyCoordinator(Map.of(GROUP, log), Map.of(GROUP, entry -> {}), 1);
            GroupMembership membership =
                    GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(
                                    A,
                                    B,
                                    C)));
            replica =
                    new ReplicaRuntime(
                            CLUSTER,
                            GROUP,
                            A,
                            membership,
                            Map.of(
                                    A,
                                    new Endpoint("localhost", 9001),
                                    B,
                                    new Endpoint("localhost", 9002),
                                    C,
                                    new Endpoint("localhost", 9003)),
                            timing,
                            metadata,
                            log,
                            transport,
                            apply);
            replica.configureAppends(settings);
            replica.start(executor);
        }

        private void electAndCommitNoOp() throws InterruptedException {
            Thread.sleep(250);
            replica.step();
            grantLatestVoteFromB(0);
            replica.step();
            executor.completeNext();
            replica.step();
            grantLatestVoteFromB(1);
            replica.step();
            for (int i = 0; i < 12; i++) {
                stepWithIo();
            }
            PeerMessage request = transport.toB.stream()
                    .filter(message -> message.type() == MessageType.REPLICATION)
                    .filter(message -> !RaftPeerCodec.replication(message.payload()).entries().isEmpty())
                    .reduce((first, last) -> last).orElseThrow();
            replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    request.requestId(), CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(1, true, log.lastIndex(), 0))));
            for (int i = 0; i < 12; i++) {
                stepWithIo();
            }
            assertEquals(1, log.commitIndex());
        }

        private void stepWithIo() {
            if (executor.pending != null) {
                executor.completeNext();
            }
            replica.step();
        }

        private void grantLatestVoteFromB(long term) {
            PeerMessage request = transport.toB.getLast();
            replica.onPeerMessage(
                    new PeerMessage(
                            MessageType.VOTE_RESULT,
                            request.requestId(),
                            CLUSTER,
                            GROUP,
                            B,
                            RaftPeerCodec.encode(new VoteResult(term, true))));
        }

        private void requestVote() {
            replica.onPeerMessage(
                    new PeerMessage(
                            MessageType.VOTE,
                            42,
                            CLUSTER,
                            GROUP,
                            B,
                            RaftPeerCodec.encode(new Vote(1, B, 0, 0, VotePhase.ELECTION))));
        }

        @Override
        public void close() {
            replica.close();
            apply.close();
            executor.shutdownNow();
        }
    }

    private static final class ControlledMetadata implements ElectionMetadataStorage {
        private ElectionMetadata durable = new ElectionMetadata(0, null);
        private boolean failSave;

        @Override
        public ElectionMetadata load() {
            return durable;
        }

        @Override
        public void save(ElectionMetadata metadata) {
            if (failSave) throw new IllegalStateException("injected metadata failure");
            durable = metadata;
        }
    }

    private static final class RecordingTransport implements PeerTransport {
        private final List<PeerMessage> sent = new ArrayList<>();
        private final List<PeerMessage> toB = new ArrayList<>();

        @Override
        public void start(io.hyperraft.transport.peer.PeerInbound inbound, Executor executor) {}

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            sent.add(message);
            if (target.port() == 9002) {
                toB.add(message);
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() {}
    }

    private static final class ManualStorageExecutor extends AbstractExecutorService {
        private Runnable pending;
        private boolean stopped;

        @Override
        public void execute(Runnable command) {
            if (stopped || pending != null) throw new RejectedExecutionException();
            pending = command;
        }

        private void completeNext() {
            Runnable work = pending;
            pending = null;
            work.run();
        }

        @Override
        public void shutdown() {
            stopped = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            stopped = true;
            List<Runnable> remaining = pending == null ? List.of() : List.of(pending);
            pending = null;
            return remaining;
        }

        @Override
        public boolean isShutdown() {
            return stopped;
        }

        @Override
        public boolean isTerminated() {
            return stopped && pending == null;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return isTerminated();
        }
    }
}
