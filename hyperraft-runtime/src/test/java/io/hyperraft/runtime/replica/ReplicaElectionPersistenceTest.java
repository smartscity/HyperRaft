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
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.ConfigurationCodec;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/** Drives the real dispatcher step while controlling each storage completion. */
@org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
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
    void shutdownPreventsGrantEvenIfPendingVoteBecomesDurable(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.requestVote();
            fixture.replica.step();
            var append = fixture.replica.append(new byte[] {1});
            fixture.replica.stop();
            fixture.executor.completeNext();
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
    void forwardHintAtDurableTailSchedulesAnEmptyProbeThenResumesWrites(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            var toC = fixture.transport.toC;
            var missed = toC.stream()
                    .filter(message -> message.type() == MessageType.REPLICATION)
                    .filter(message -> !RaftPeerCodec.replication(message.payload()).entries().isEmpty())
                    .findFirst().orElseThrow();
            int before = toC.size();
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    missed.requestId(), CLUSTER, GROUP, C,
                    RaftPeerCodec.encode(new ReplicationResult(1, false, 0, 2))));
            fixture.replica.step();
            assertTrue(toC.size() > before);
            var probe = toC.getLast();
            var confirmation = RaftPeerCodec.replication(probe.payload());
            assertEquals(1, confirmation.prevLogIndex());
            assertEquals(1, confirmation.prevLogTerm());
            assertTrue(confirmation.entries().isEmpty());
            assertEquals(0, fixture.replica.progress(C).matchIndex());

            var write = fixture.replica.append(new byte[] {42});
            fixture.replica.step();
            var data = toC.getLast();
            assertNotEquals(probe.requestId(), data.requestId());
            assertEquals(2, RaftPeerCodec.replication(data.payload()).entries().getFirst().index());
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    probe.requestId(), CLUSTER, GROUP, C,
                    RaftPeerCodec.encode(new ReplicationResult(1, true, 1, 0))));
            fixture.stepWithIo();
            assertEquals(0, fixture.replica.progress(C).matchIndex());
            assertEquals(1, fixture.log.commitIndex());
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    data.requestId(), CLUSTER, GROUP, C,
                    RaftPeerCodec.encode(new ReplicationResult(1, true, 2, 0))));
            fixture.stepWithIo();
            fixture.stepWithIo();
            assertTrue(write.isDone());
            assertEquals(2, fixture.log.commitIndex());
            assertEquals(2, fixture.replica.progress(C).matchIndex());
        }
    }

    @Test
    void sustainedReadsCannotMonopolizeWriteOrAckProcessing(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            var read = fixture.replica.readIndex(deadline);
            var write = fixture.replica.append(new byte[] {42});
            fixture.replica.step();
            assertFalse(read.isDone(), "admission cannot reuse an earlier quorum");
            assertTrue(fixture.executor.pending != null, "one read must leave room for the append");
            PeerMessage append = fixture.transport.toB.stream()
                    .filter(message -> message.type() == MessageType.REPLICATION)
                    .filter(message -> RaftPeerCodec.replication(message.payload()).entries().stream()
                            .anyMatch(entry -> entry.index() == 2))
                    .findFirst().orElseThrow();
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    append.requestId(), CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(1, true, 2, 0))));
            for (int step = 0; step < 8; step++) {
                assertFalse(fixture.replica.readIndex(deadline).isDone());
                fixture.stepWithIo();
            }
            assertTrue(write.isDone());
            assertEquals(2, fixture.log.commitIndex());
            assertFalse(read.isDone(), "a write ACK is not a ReadIndex confirmation");
            fixture.replica.stop();
            assertTrue(read.isCompletedExceptionally());
        }
    }

    @Test
    void readAdmissionCannotDelayHigherTermAndMustNotJoinTheOldRound(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            var pending = fixture.replica.readIndex(deadline);
            fixture.replica.step();
            var next = fixture.replica.readIndex(deadline);
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    900, CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(2, false, 0, 0))));
            fixture.replica.step();
            assertEquals(2, fixture.replica.view().currentTerm());
            assertTrue(pending.isCompletedExceptionally());
            assertTrue(next.isCompletedExceptionally());
        }
    }

    /**
     * An invalidated read may stop the old owner before the term save is
     * admitted. A late old operation must never erase the replacement's vote.
     */
    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void drainedLifetimeCannotOverwriteAReplacementVote(boolean ordered, boolean reentrant,
                                                        @TempDir Path directory) throws Exception {
        String option = Boolean.toString(ordered);
        try (var first = persistentFixture(directory, option)) {
            first.electAndCommitNoOp();
            assertEquals(new ElectionMetadata(1, A), reopenedElection(directory));
            var read = first.replica.readIndex(System.nanoTime() + TimeUnit.SECONDS.toNanos(10));
            first.replica.step();
            assertFalse(read.isDone());
            var callback = read.handle((ignored, failure) ->
                    reentrant ? first.replica.stopAndDrain().toCompletableFuture() : null);
            first.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    900, CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(2, false, 0, 0))));
            first.replica.step();
            assertTrue(read.isCompletedExceptionally());
            var drain = reentrant ? callback.get(2, TimeUnit.SECONDS)
                    : first.replica.stopAndDrain().toCompletableFuture();
            assertFalse(first.replica.running());
            if (!reentrant) {
                assertFalse(drain.isDone(), "the old owner must wait for the accepted term save");
                first.executor.completeNext();
            }
            drain.get(2, TimeUnit.SECONDS);
            var expected = reentrant ? new ElectionMetadata(1, A) : new ElectionMetadata(2, null);
            assertEquals(expected, reopenedElection(directory));
            verifyReplacementVote(first, directory, option, expected);
        }
    }

    private static ElectionMetadata reopenedElection(Path directory) {
        return new FileElectionMetadataStorage(directory, A, GROUP).load();
    }

    /**
     * Runs the original stale task, if any, only after the next owner has
     * durably voted. A third owner must recover both the term and the voter.
     */
    private static void verifyReplacementVote(Fixture first, Path directory, String option,
                                              ElectionMetadata expected) throws Exception {
        var fresh = new ElectionMetadata(3, B);
        try (var replacement = persistentFixture(directory, option)) {
            assertEquals(expected.currentTerm(), replacement.replica.view().currentTerm());
            assertEquals(expected.votedFor(), replacement.replica.view().votedFor());
            replacement.replica.onPeerMessage(new PeerMessage(MessageType.VOTE, 901, CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new Vote(3, B, 1, 1, VotePhase.ELECTION))));
            replacement.replica.step();
            assertTrue(replacement.transport.sent.isEmpty());
            replacement.executor.completeNext();
            replacement.replica.step();
            assertEquals(fresh, reopenedElection(directory));
            assertEquals(MessageType.VOTE_RESULT, replacement.transport.sent.getFirst().type());
            boolean late = first.executor.pending != null;
            if (late) {
                first.executor.completeNext();
            }
            assertEquals(fresh, reopenedElection(directory), "a drained owner overwrote the new vote");
            assertFalse(late, "a drained owner retained a storage command");
            replacement.replica.stopAndDrain().toCompletableFuture().get(2, TimeUnit.SECONDS);
        }
        try (var recovered = persistentFixture(directory, option)) {
            assertEquals(fresh.currentTerm(), recovered.replica.view().currentTerm());
            assertEquals(fresh.votedFor(), recovered.replica.view().votedFor());
        }
    }

    @Test
    void reentrantStopDuringExecutorHandoffWaitsForTheAcceptedOperation(@TempDir Path directory)
            throws Exception {
        try (var fixture = new Fixture(directory)) {
            var callback = new CompletableFuture<CompletableFuture<Void>>();
            fixture.executor.onAccepted = () ->
                    callback.complete(fixture.replica.stopAndDrain().toCompletableFuture());
            fixture.requestVote();
            fixture.replica.step();
            var drain = callback.get(2, TimeUnit.SECONDS);
            assertFalse(drain.isDone());
            assertFalse(fixture.replica.stopAndDrain().toCompletableFuture().isDone());
            fixture.executor.completeNext();
            drain.get(2, TimeUnit.SECONDS);
            assertEquals(new ElectionMetadata(1, B), fixture.metadata.durable);
            assertTrue(fixture.transport.sent.isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void delayedVoteOnSharedWorkerMustSettleBeforeDrain(boolean failSave, @TempDir Path directory)
            throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var file = new FileElectionMetadataStorage(directory, A, GROUP);
        var delayed = new ElectionMetadataStorage() {
            @Override
            public ElectionMetadata load() {
                return file.load();
            }

            @Override
            public void save(ElectionMetadata metadata) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS) || failSave) {
                        throw new IllegalStateException("delayed vote save failed");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                file.save(metadata);
            }
        };
        try (var worker = Executors.newSingleThreadExecutor();
             var fixture = new Fixture(directory, delayed, worker)) {
            fixture.requestVote();
            fixture.replica.step();
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                var queued = fixture.replica.append(new byte[] {1});
                var nested = queued.handle((entry, failure) ->
                        fixture.replica.stopAndDrain().toCompletableFuture());
                var cancelled = fixture.replica.stopAndDrain().toCompletableFuture();
                assertTrue(cancelled.cancel(false));
                var drain = fixture.replica.stopAndDrain().toCompletableFuture();
                assertFalse(drain.isDone());
                assertFalse(nested.get(2, TimeUnit.SECONDS).isDone());
                assertTrue(fixture.replica.append(new byte[] {2}).isCompletedExceptionally());
                release.countDown();
                drain.get(2, TimeUnit.SECONDS);
                nested.join().get(2, TimeUnit.SECONDS);
                assertEquals(failSave ? new ElectionMetadata(0, null) : new ElectionMetadata(1, B),
                        reopenedElection(directory));
                assertFalse(fixture.replica.step());
                assertTrue(fixture.transport.sent.isEmpty());
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void completionContinuesOneBoundedAdmissionWithoutDrainingBacklog(@TempDir Path directory)
            throws Exception {
        var timing = new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            var receipts = new ArrayList<CompletableFuture<LogEntry>>();
            for (int i = 0; i < 65; i++) {
                receipts.add(fixture.replica.append(new byte[] {(byte) i}));
            }
            fixture.replica.step();
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(32, receipts.stream().filter(CompletableFuture::isDone).count());
            assertEquals(33, fixture.log.lastIndex());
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
        try (Fixture fixture = new Fixture(directory, timing)) {
            fixture.electAndCommitNoOp();
            fixture.log.append(java.util.stream.LongStream.rangeClosed(2, 65)
                    .mapToObj(index -> new LogEntry(index, 1, new byte[] {(byte) index})).toList());
            // A slow append can expire the previous empty probe. Its retry may
            // consume the first heartbeat before the data batch is scheduled.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            PeerMessage first;
            do {
                Thread.sleep(2);
                fixture.replica.step();
                first = fixture.transport.toB.stream()
                        .filter(message -> message.type() == MessageType.REPLICATION)
                        .filter(message -> RaftPeerCodec.replication(message.payload()).entries().size() == 32)
                        .findFirst().orElse(null);
            } while (first == null && System.nanoTime() < deadline);
            assertTrue(first != null, "first durable batch must be sent to B");
            assertEquals(2, RaftPeerCodec.replication(first.payload()).entries().getFirst().index());
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    first.requestId(), CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(1, true, 33, 0))));
            fixture.replica.step();
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(fixture.executor.pending != null, "commit is queued but deliberately not run");
            var waiting = fixture.replica.append(new byte[] {66});
            int before = fixture.transport.toB.size();
            for (int i = 0; i < 4; i++) {
                fixture.replica.step();
            }
            assertFalse(waiting.isDone(), "ordinary admission must retain the storage barrier");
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
            fixture.replica.step();
            assertEquals(33, fixture.log.commitIndex());
            assertEquals(33, new FileLogStorage(directory, A, GROUP).commitIndex());
            assertFalse(waiting.isDone());
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(65, fixture.log.commitIndex(), "later ACK needs no retransmission or fresh response");
        }
    }

    @Test
    void defaultKeepsAFullSuccessorBehindTheCommitBarrier(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = fixtureWithOption(directory, null)) {
            fixture.holdTailCommit();
            var writes = fixture.enqueueWrites(32);
            fixture.replica.step();
            assertTrue(fixture.sentAfterIndexTwo().isEmpty());
            fixture.stepWithIo();
            assertEquals(2, fixture.log.commitIndex());
            assertEquals(2, fixture.log.lastIndex());
            assertFalse(fixture.sentAfterIndexTwo().isEmpty());
            fixture.stepWithIo();
            assertEquals(34, writes.getLast().get(1, TimeUnit.SECONDS).index());
        }
    }

    @Test
    void disabledOptionDoesNotSharePublicationEvenOnCapableStorage(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = fixtureWithOption(directory, "false")) {
            var earlier = fixture.appendUnconfirmedEntry();
            var next = fixture.enqueueWrites(32).getLast();
            fixture.replica.step();
            fixture.acknowledgeFromB(earlier, 2);
            fixture.stepWithIo();
            var reopened = new FileLogStorage(directory, A, GROUP);
            assertEquals(34, reopened.lastIndex());
            assertEquals(1, reopened.commitIndex(), "previous commit still needs its own operation");
            assertEquals(34, next.get(1, TimeUnit.SECONDS).index());
            fixture.stepWithIo();
            assertEquals(2, new FileLogStorage(directory, A, GROUP).commitIndex());
        }
    }

    @Test
    void ackForEarlierAppendSharesNextPublicationOnlyThroughTheDurablePrefix(
            @TempDir Path directory) throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            var earlier = fixture.appendUnconfirmedEntry();
            var next = fixture.enqueueWrites(32).getLast();
            fixture.replica.step();
            fixture.acknowledgeFromB(earlier, 2);
            assertEquals(2, fixture.replica.progress(B).matchIndex());
            assertEquals(2, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex(), "the storage worker has not run");
            assertFalse(next.isDone());

            fixture.executor.completeNext();
            var reopened = new FileLogStorage(directory, A, GROUP);
            assertEquals(34, reopened.lastIndex());
            assertEquals(2, reopened.commitIndex(),
                    "one append publication must include only the already qualified prefix");
            assertFalse(next.isDone(), "only the owner can complete an append receipt");
            fixture.replica.step();
            assertEquals(34, next.get(1, TimeUnit.SECONDS).index());
            assertEquals(2, fixture.log.commitIndex());
            assertTrue(fixture.executor.pending == null, "no duplicate commit task");
        }
    }

    @Test
    void alreadySubmittedPartialSuccessorCanIncludeALateQualification(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            var earlier = fixture.appendUnconfirmedEntry();
            var next = fixture.enqueueWrites(31).getLast();
            fixture.replica.step();
            fixture.acknowledgeFromB(earlier, 2);
            fixture.stepWithIo();
            assertEquals(33, next.get(1, TimeUnit.SECONDS).index());
            assertTrue(fixture.executor.pending == null, "late qualification reused the publication");
            assertEquals(2, new FileLogStorage(directory, A, GROUP).commitIndex());
        }
    }

    @Test
    void ackAfterAppendPublicationStillSchedulesTheEarlierCommit(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            var earlier = fixture.appendUnconfirmedEntry();
            var next = fixture.replica.append(new byte[] {3});
            fixture.replica.step();
            fixture.executor.completeNext();
            assertEquals(3, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex(), "no quorum existed at publication");

            fixture.acknowledgeFromB(earlier, 2);
            assertEquals(3, next.get(1, TimeUnit.SECONDS).index());
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(fixture.executor.pending != null, "late ACK needs separate persistence");
            fixture.stepWithIo();
            var reopened = new FileLogStorage(directory, A, GROUP);
            assertEquals(3, reopened.lastIndex());
            assertEquals(2, reopened.commitIndex());
        }
    }

    @Test
    void qualifiedTailSharesPublicationWithAnAlreadyFullSuccessor(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            fixture.electAndCommitNoOp();
            var writes = fixture.enqueueWrites(64);
            fixture.replica.step();
            fixture.acknowledgeFromB(fixture.transport.toB.getLast(), 33);
            fixture.stepWithIo();
            assertEquals(33, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertEquals(32, writes.stream().filter(CompletableFuture::isDone).count());

            fixture.executor.completeNext();
            var reopened = new FileLogStorage(directory, A, GROUP);
            assertEquals(65, reopened.lastIndex(), "one worker turn must publish both changes");
            assertEquals(33, reopened.commitIndex(), "only the old tail has quorum");
            assertFalse(writes.getLast().isDone());
            fixture.replica.step();
            assertEquals(65, writes.getLast().get(1, TimeUnit.SECONDS).index());
            assertTrue(fixture.executor.pending == null, "no duplicate metadata publication");
        }
    }

    @Test
    void qualifiedTailNeverWaitsForAnotherEntryToFillASuccessor(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            fixture.electAndCommitNoOp();
            var writes = fixture.enqueueWrites(63);
            fixture.replica.step();
            fixture.acknowledgeFromB(fixture.transport.toB.getLast(), 33);
            fixture.stepWithIo();
            fixture.executor.completeNext();
            var reopened = new FileLogStorage(directory, A, GROUP);
            assertEquals(33, reopened.lastIndex());
            assertEquals(33, reopened.commitIndex());
            assertFalse(writes.getLast().isDone());
        }
    }

    @Test
    void qualifiedTailStillPublishesWhenEverySuccessorHasAStaleTerm(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            fixture.electAndCommitNoOp();
            var prior = fixture.enqueueWrites(32);
            fixture.replica.step();
            fixture.acknowledgeFromB(fixture.transport.toB.getLast(), 33);
            var stale = new ArrayList<CompletableFuture<LogEntry>>();
            for (int i = 0; i < 32; i++) {
                stale.add(fixture.replica.append(new byte[] {2}, null, 0));
            }
            var order = stale.getFirst().handle((entry, cause) ->
                    prior.stream().allMatch(CompletableFuture::isDone));
            fixture.stepWithIo();
            assertTrue(order.get(1, TimeUnit.SECONDS), "no rejection callback ahead of prior receipts");
            assertTrue(stale.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            fixture.executor.completeNext();
            var reopened = new FileLogStorage(directory, A, GROUP);
            assertEquals(33, reopened.lastIndex());
            assertEquals(33, reopened.commitIndex());
        }
    }

    @Test
    void rejectedCombinedSubmissionFailsPredecessorBeforeSuccessor(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            fixture.electAndCommitNoOp();
            var writes = fixture.enqueueWrites(64);
            var order = writes.get(32).handle((entry, cause) ->
                    writes.subList(0, 32).stream().allMatch(CompletableFuture::isCompletedExceptionally));
            fixture.replica.step();
            fixture.acknowledgeFromB(fixture.transport.toB.getLast(), 33);
            fixture.executor.completeNext();
            fixture.executor.shutdown();
            fixture.replica.step();
            assertTrue(order.get(1, TimeUnit.SECONDS));
            assertTrue(writes.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertFalse(fixture.replica.running());
            assertEquals(1, new FileLogStorage(directory, A, GROUP).commitIndex());
        }
    }

    @Test
    void tailCommitAllowsOneSpeculativeBatchButCannotPromoteItsAckBeforeAppend(
            @TempDir Path directory) throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            fixture.holdTailCommit();
            var writes = fixture.stageDuringCommit();
            fixture.stepWithIo();
            assertEquals(2, fixture.log.commitIndex());
            assertEquals(2, fixture.log.lastIndex());
            assertEquals(2, fixture.replica.progress(B).matchIndex());
            assertTrue(writes.stream().noneMatch(CompletableFuture::isDone));
            assertTrue(fixture.executor.pending != null, "next append must follow the held commit");

            fixture.executor.completeNext();
            assertEquals(34, fixture.log.lastIndex());
            assertEquals(2, fixture.replica.progress(B).matchIndex(),
                    "the storage worker cannot promote the deferred ACK");
            assertTrue(writes.stream().noneMatch(CompletableFuture::isDone));
            fixture.replica.step();
            assertEquals(34, fixture.replica.progress(B).matchIndex());
            assertEquals(2, fixture.log.commitIndex(), "next commit still needs its own persistence");
            for (int i = 0; i < 32; i++) {
                var entry = writes.get(i).get(1, TimeUnit.SECONDS);
                assertEquals(i + 3, entry.index());
                assertEquals((byte) i, entry.payload()[0]);
            }
            assertFalse(writes.getLast().isDone());
            fixture.stepWithIo();
            assertEquals(34, new FileLogStorage(directory, A, GROUP).commitIndex(),
                    "the original early ACK must suffice without another response");
            fixture.stepWithIo();
            assertEquals(35, writes.getLast().get(1, TimeUnit.SECONDS).index());
            assertEquals(34, fixture.log.commitIndex(), "the next batch has no ACK");
        }
    }

    @Test
    void stopDuringTailCommitRejectsStagedAndQueuedWritesEvenAfterLateIo(
            @TempDir Path directory) throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            fixture.holdTailCommit();
            var writes = fixture.stageDuringCommit();
            fixture.replica.stop();
            assertTrue(writes.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertTrue(writes.stream().limit(32).noneMatch(write ->
                    write.exceptionNow() instanceof RuntimeFailure failure
                            && failure.reason() == RuntimeFailure.Reason.SERVER_STOPPED),
                    "already sent entries may survive on peers and their outcome is uncertain");
            assertTrue(writes.getLast().exceptionNow() instanceof RuntimeFailure failure
                    && failure.reason() == RuntimeFailure.Reason.SERVER_STOPPED,
                    "the next request must still be in the bounded inbox");
            fixture.stepWithIo();
            assertEquals(2, new FileLogStorage(directory, A, GROUP).lastIndex());
            assertTrue(writes.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertFalse(fixture.replica.running());
        }
    }

    @Test
    void rejectedAppendAfterTailCommitFailsStagedAndQueuedWrites(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            fixture.holdTailCommit();
            var writes = fixture.stageDuringCommit();
            fixture.executor.completeNext();
            fixture.executor.shutdown();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            assertTrue(writes.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertEquals(2, fixture.log.commitIndex());
            assertEquals(2, new FileLogStorage(directory, A, GROUP).lastIndex());
        }
    }

    @Test
    void queuedHigherTermBlocksSpeculationDuringTailCommit(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            fixture.holdTailCommit();
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    900, CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(2, false, 0, 0))));
            var writes = fixture.enqueueWrites(32);
            for (int i = 0; i < 3; i++) {
                fixture.replica.step();
            }
            assertTrue(writes.stream().noneMatch(CompletableFuture::isDone));
            assertTrue(fixture.sentAfterIndexTwo().isEmpty());
            for (int i = 0; i < 5; i++) {
                fixture.stepWithIo();
            }
            assertEquals(2, fixture.replica.view().currentTerm());
            assertTrue(writes.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertTrue(fixture.sentAfterIndexTwo().isEmpty());
            assertEquals(2, fixture.log.lastIndex());
        }
    }

    @Test
    void staleReceiptCallbackCanStopReplicaBeforeSiblingAppendSubmission(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            fixture.electAndCommitNoOp();
            var stale = fixture.replica.append(new byte[] {2}, null, 0);
            var valid = fixture.replica.append(new byte[] {3}, null, 1);
            var stopped = stale.handle((entry, cause) -> {
                fixture.replica.stop();
                return cause;
            });
            fixture.replica.step();
            assertTrue(stopped.get(1, TimeUnit.SECONDS) instanceof RuntimeFailure failure
                    && failure.reason() == RuntimeFailure.Reason.LEADERSHIP_CHANGED);
            assertFalse(fixture.replica.running());
            assertTrue(valid.isCompletedExceptionally(),
                    "a transferred sibling must terminate even though the inbox no longer owns it");
            assertTrue(fixture.executor.pending == null, "no new storage submission after stop");
            fixture.replica.stopAndDrain().toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertEquals(1, new FileLogStorage(directory, A, GROUP).lastIndex());
        }
    }

    @Test
    void concurrentStopWaitsForDispatcherWithoutHoldingFacade(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = new Fixture(directory);
                var workers = Executors.newFixedThreadPool(3)) {
            var callbackThread = new CompletableFuture<Thread>();
            var stopperThread = new CompletableFuture<Thread>();
            var allowReentry = new CompletableFuture<Boolean>();
            var rejected = fixture.replica.append(new byte[] {1}).handle((entry, cause) -> {
                callbackThread.complete(Thread.currentThread());
                if (allowReentry.orTimeout(10, TimeUnit.SECONDS).join()) {
                    fixture.replica.stop();
                }
                return cause;
            });
            var dispatch = workers.submit(fixture.replica::step);
            Future<?> stopping;
            try {
                Thread owner = callbackThread.get(2, TimeUnit.SECONDS);
                stopping = workers.submit(() -> {
                    stopperThread.complete(Thread.currentThread());
                    fixture.replica.stop();
                });
                awaitAgentContention(stopperThread.get(2, TimeUnit.SECONDS), owner);
                var facade = workers.submit(() -> {
                    synchronized (fixture.replica) {
                        return true;
                    }
                });
                assertTrue(facade.get(2, TimeUnit.SECONDS));
                allowReentry.complete(true);
            } finally {
                // Even the old lock order can unwind after a failed facade probe.
                allowReentry.complete(false);
            }
            dispatch.get(2, TimeUnit.SECONDS);
            stopping.get(2, TimeUnit.SECONDS);
            assertTrue(rejected.get(2, TimeUnit.SECONDS) instanceof RuntimeFailure failure
                    && failure.reason() == RuntimeFailure.Reason.NOT_LEADER);
            assertFalse(fixture.replica.running());
        }
    }

    /**
     * Verifies actual lock contention before testing whether the facade is free.
     */
    private static void awaitAgentContention(Thread stopper, Thread owner) throws InterruptedException {
        var threads = ManagementFactory.getThreadMXBean();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        do {
            var info = threads.getThreadInfo(stopper.threadId());
            if (info != null && info.getThreadState() == Thread.State.BLOCKED
                    && info.getLockOwnerId() == owner.threadId()
                    && info.getLockInfo().getClassName().equals(ReplicaAgent.class.getName())) {
                return;
            }
            Thread.sleep(1);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("concurrent stop did not block on the callback's ReplicaAgent");
    }

    @Test
    void queuedLeadershipConfirmationPreventsLookahead(@TempDir Path directory) throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            fixture.holdTailCommit();
            var confirmation = fixture.replica.transfers().confirm(java.util.UUID.randomUUID(),
                    0, null, null, TimeUnit.SECONDS.toNanos(10));
            var writes = fixture.enqueueWrites(32);
            assertTrue(fixture.replica.transfers().hasPending());
            fixture.replica.step();
            assertTrue(fixture.sentAfterIndexTwo().isEmpty());
            assertFalse(confirmation.isDone());
            fixture.stepWithIo();
            assertFalse(fixture.replica.transfers().hasPending());
            fixture.replica.stop();
            assertTrue(confirmation.isDone());
            assertTrue(writes.stream().allMatch(CompletableFuture::isDone));
        }
    }

    @Test
    void partialBatchWaitsForOrdinaryAdmissionWithoutAnExtraDelay(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = orderedFixture(directory)) {
            fixture.holdTailCommit();
            var writes = fixture.enqueueWrites(31);
            fixture.replica.step();
            assertTrue(fixture.sentAfterIndexTwo().isEmpty());
            fixture.stepWithIo();
            assertFalse(fixture.sentAfterIndexTwo().isEmpty());
            fixture.stepWithIo();
            assertTrue(writes.stream().allMatch(CompletableFuture::isDone));
            assertEquals(33, fixture.log.lastIndex());
            assertEquals(2, fixture.log.commitIndex());
        }
    }

    /**
     * Only assembly sees the experimental option. All subsequent dispatch and
     * storage execution must honor that decision after restoring the property.
     */
    private static Fixture orderedFixture(Path directory) {
        return fixtureWithOption(directory, "true");
    }

    private static Fixture fixtureWithOption(Path directory, String option) {
        return assembleWithOption(option, () -> new Fixture(directory, writeTiming()));
    }

    private static Fixture persistentFixture(Path directory, String option) {
        return assembleWithOption(option, () -> new Fixture(directory,
                new FileElectionMetadataStorage(directory, A, GROUP), null));
    }

    private static Fixture assembleWithOption(String option, java.util.function.Supplier<Fixture> factory) {
        String previous = System.getProperty(ReplicaStorage.ORDERED_WRITES);
        try {
            if (option == null) {
                System.clearProperty(ReplicaStorage.ORDERED_WRITES);
            } else {
                System.setProperty(ReplicaStorage.ORDERED_WRITES, option);
            }
            return factory.get();
        } finally {
            if (previous == null) {
                System.clearProperty(ReplicaStorage.ORDERED_WRITES);
            } else {
                System.setProperty(ReplicaStorage.ORDERED_WRITES, previous);
            }
        }
    }

    private static ElectionConfig writeTiming() {
        return new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190),
                Duration.ofMillis(35));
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
            var next = fixture.replica.append(new byte[] {4});
            fixture.replica.step();
            int before = fixture.transport.toB.size();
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
            assertTrue(receipts.stream().allMatch(CompletableFuture::isCompletedExceptionally),
                    "commit admission failure must not abandon already-durable local receipts");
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

    static final class Fixture implements AutoCloseable {
        final ManualStorageExecutor executor = new ManualStorageExecutor();
        private final ControlledMetadata metadata = new ControlledMetadata();
        private final RecordingTransport transport = new RecordingTransport();
        final FileLogStorage log;
        private final ApplyCoordinator apply;
        final ReplicaRuntime replica;

        Fixture(Path directory, int peerWindow, io.hyperraft.storage.log.LogIoObserver observer) {
            this(directory, peerWindow, observer, ReadSettings.defaults());
        }

        Fixture(Path directory, int peerWindow, io.hyperraft.storage.log.LogIoObserver observer,
                ReadSettings readSettings) {
            log = new FileLogStorage(directory, A, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES, observer);
            apply = new ApplyCoordinator(Map.of(GROUP, log), Map.of(GROUP, entry -> {}), 1);
            replica = assemble(writeTiming(), metadata, readSettings);
            replica.configureReplication(new io.hyperraft.runtime.config.ReplicationWindowSettings(
                    peerWindow, peerWindow * 48 * 1024));
            replica.start(executor);
        }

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
            replica = assemble(timing, metadata);
            replica.start(executor);
        }

        private Fixture(Path directory, ElectionMetadataStorage elections, ExecutorService worker) {
            log = new FileLogStorage(directory, A, GROUP);
            apply = new ApplyCoordinator(Map.of(GROUP, log), Map.of(GROUP, entry -> {}), 1);
            replica = assemble(writeTiming(), elections);
            replica.start(worker == null ? executor : worker);
        }

        private ReplicaRuntime assemble(ElectionConfig timing, ElectionMetadataStorage elections) {
            return assemble(timing, elections, ReadSettings.defaults());
        }

        private ReplicaRuntime assemble(ElectionConfig timing, ElectionMetadataStorage elections,
                                        ReadSettings readSettings) {
            var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(A, B, C)));
            return new ReplicaRuntime(
                    CLUSTER,
                    GROUP,
                    A,
                    membership,
                    Map.of(
                            A, new Endpoint("localhost", 9001),
                            B, new Endpoint("localhost", 9002),
                            C, new Endpoint("localhost", 9003)),
                    timing,
                    elections,
                    log,
                    transport,
                    apply,
                    readSettings);
        }

        void electAndCommitNoOp() throws InterruptedException {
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

        /**
         * Persists index two locally and retains its original request for a later follower ACK.
         */
        private PeerMessage appendUnconfirmedEntry() throws InterruptedException {
            electAndCommitNoOp();
            var first = replica.append(new byte[] {2});
            replica.step();
            var sent = transport.toB.getLast();
            assertEquals(2, RaftPeerCodec.replication(sent.payload()).entries().getLast().index());
            stepWithIo();
            assertTrue(first.isDone() && !first.isCompletedExceptionally());
            assertEquals(2, log.lastIndex());
            assertEquals(1, log.commitIndex());
            return sent;
        }

        /**
         * Persists the first data entry and holds its quorum commit in the manual executor.
         */
        private void holdTailCommit() throws InterruptedException {
            electAndCommitNoOp();
            var first = replica.append(new byte[] {2});
            replica.step();
            var sent = transport.toB.getLast();
            assertEquals(2, RaftPeerCodec.replication(sent.payload()).entries().getLast().index());
            acknowledgeFromB(sent, 2);
            stepWithIo();
            assertTrue(first.isDone() && !first.isCompletedExceptionally());
            assertEquals(2, log.lastIndex());
            assertEquals(2, replica.progress(B).matchIndex());
            assertEquals(1, log.commitIndex());
            assertTrue(executor.pending != null);
        }

        List<CompletableFuture<LogEntry>> enqueueWrites(int count) {
            var writes = new ArrayList<CompletableFuture<LogEntry>>();
            for (int i = 0; i < count; i++) {
                writes.add(replica.append(new byte[] {(byte) i}));
            }
            return writes;
        }

        /**
         * Sends a full second batch and observes its early ACK without releasing commit I/O.
         */
        private List<CompletableFuture<LogEntry>> stageDuringCommit() {
            var writes = enqueueWrites(33);
            replica.step();
            var sent = sentAfterIndexTwo();
            assertFalse(sent.isEmpty(), "caught-up B should receive data before commit I/O runs");
            var batch = RaftPeerCodec.replication(sent.getFirst().payload());
            assertEquals(2, batch.prevLogIndex());
            assertEquals(1, batch.prevLogTerm());
            assertEquals(32, batch.entries().size());
            assertEquals(34, batch.entries().getLast().index());
            acknowledgeFromB(sent.getFirst(), 34);
            for (int i = 0; i < 3; i++) {
                replica.step();
            }
            assertEquals(1, sentAfterIndexTwo().stream().map(PeerMessage::requestId).distinct().count());
            assertEquals(2, log.lastIndex());
            assertEquals(1, log.commitIndex());
            assertEquals(2, replica.progress(B).matchIndex());
            assertTrue(writes.stream().noneMatch(CompletableFuture::isDone));
            return writes;
        }

        List<PeerMessage> sentAfterIndexTwo() {
            return transport.toB.stream()
                    .filter(message -> message.type() == MessageType.REPLICATION)
                    .filter(message -> RaftPeerCodec.replication(message.payload()).entries().stream()
                            .anyMatch(entry -> entry.index() > 2))
                    .toList();
        }

        /**
         * Returns recorded nonempty replication requests, including the election no-op.
         */
        List<PeerMessage> sentDataTo(NodeId peer) {
            if (!peer.equals(B) && !peer.equals(C)) {
                throw new IllegalArgumentException("unknown remote peer");
            }
            return (peer.equals(B) ? transport.toB : transport.toC).stream()
                    .filter(message -> message.type() == MessageType.REPLICATION)
                    .filter(message -> !RaftPeerCodec.replication(message.payload()).entries().isEmpty())
                    .toList();
        }

        /**
         * Reply to the fresh ReadIndex probe issued after a later data
         * window opened. The probe carries the older committed index.
         */
        void confirmReadFromC(long committed, long match) {
            long lastData = sentDataTo(C).getLast().requestId();
            var probe = transport.toC.stream()
                    .filter(message -> message.type() == MessageType.REPLICATION
                            && message.requestId() > lastData)
                    .filter(message -> {
                        var replication = RaftPeerCodec.replication(message.payload());
                        return replication.entries().isEmpty() && replication.prevLogIndex() == committed;
                    })
                    .findFirst().orElseThrow();
            var response = new PeerMessage(MessageType.REPLICATION_RESULT, probe.requestId(), CLUSTER, GROUP, C,
                    RaftPeerCodec.encode(new ReplicationResult(1, true, match, 0)));
            assertEquals(PeerAdmission.ACCEPTED, replica.onPeerMessage(response));
        }

        void acknowledgeFromB(PeerMessage request, long index) {
            replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    request.requestId(), CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(1, true, index, 0))));
            replica.step();
        }

        void stepWithIo() {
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
        private final List<PeerMessage> toC = new ArrayList<>();

        @Override
        public void start(io.hyperraft.transport.peer.PeerInbound inbound, Executor executor) {}

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            sent.add(message);
            if (target.port() == 9002) {
                toB.add(message);
            } else if (target.port() == 9003) {
                toC.add(message);
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() {}
    }

    static final class ManualStorageExecutor extends AbstractExecutorService {
        private Runnable pending;
        private Runnable onAccepted;
        private boolean stopped;

        @Override
        public void execute(Runnable command) {
            if (stopped || pending != null) throw new RejectedExecutionException();
            pending = command;
            if (onAccepted != null) {
                onAccepted.run();
            }
        }

        void completeNext() {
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
