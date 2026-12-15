package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.ReplicaElectionPersistenceTest.Fixture;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Holds the real file worker at each publication while the dispatcher processes
 * correlated replies. A local receipt proves durability only, never client Apply.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class LeaderWritePipelineTest {
    private static final String JOURNAL = "hyperraft.experimental.journalV2";
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final GroupId GROUP = new GroupId("group");
    private final List<LogIoObserver.ForceTarget> forced = new ArrayList<>();
    private String priorOrdered;
    private String priorPipeline;
    private String priorJournal;

    @TempDir
    Path root;

    @BeforeEach
    void enable() {
        priorOrdered = System.setProperty(ReplicaStorage.ORDERED_WRITES, "true");
        priorPipeline = System.setProperty(ReplicaStorage.WRITE_PIPELINE, "true");
        priorJournal = System.setProperty(JOURNAL, "true");
    }

    @AfterEach
    void restore() {
        restore(ReplicaStorage.ORDERED_WRITES, priorOrdered);
        restore(ReplicaStorage.WRITE_PIPELINE, priorPipeline);
        restore(JOURNAL, priorJournal);
    }

    private static void restore(String key, String prior) {
        if (prior == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, prior);
        }
    }

    private Fixture open(int window) {
        return new Fixture(root, window, new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long durationNanos) {
                forced.add(target);
            }
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void twoCorrelatedRequestsOneForceAndNoEarlyVote(boolean reverse) throws Exception {
        try (var fixture = open(2)) {
            fixture.electAndCommitNoOp();
            forced.clear();
            var receipts = fixture.enqueueWrites(64);
            fixture.replica.step();
            var wire = fixture.sentAfterIndexTwo();
            assertEquals(2, wire.size());
            assertNotEquals(wire.getFirst().requestId(), wire.getLast().requestId());
            for (int i = 0; i < 2; i++) {
                var request = RaftPeerCodec.replication(wire.get(i).payload());
                assertEquals(32, request.entries().size());
                assertEquals(1 + i * 32, request.prevLogIndex());
                assertEquals(1, request.prevLogTerm());
                assertEquals(1, request.leaderCommit());
            }
            int i = reverse ? 1 : 0;
            fixture.acknowledgeFromB(wire.get(i), 33 + i * 32);
            fixture.acknowledgeFromB(wire.get(1 - i), 65 - i * 32);
            assertEquals(1, fixture.replica.progress(B).matchIndex());
            assertTrue(receipts.stream().noneMatch(CompletableFuture::isDone));
            assertTrue(forced.isEmpty());
            fixture.stepWithIo();
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA), forced);
            assertEquals(65, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertEquals(65, fixture.replica.progress(B).matchIndex());
            for (int j = 0; j < receipts.size(); j++) {
                assertEquals(j + 2, receipts.get(j).get(1, TimeUnit.SECONDS).index());
            }
            fixture.stepWithIo();
            assertEquals(65, fixture.log.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.METADATA), forced);
            var reopened = new FileLogStorage(root, A, GROUP);
            assertEquals(65, reopened.commitIndex());
            assertEquals(fixture.log.entries(2, 65), reopened.entries(2, 65));
        }
    }

    @Test
    void fullSuccessorBindsDuringAppendAndCarriesOnlyThePriorDecision() throws Exception {
        try (var fixture = open(2)) {
            fixture.electAndCommitNoOp();
            forced.clear();
            var first = fixture.enqueueWrites(32);
            fixture.replica.step();
            var sent = fixture.sentAfterIndexTwo().getFirst();
            var next = fixture.enqueueWrites(32);
            assertTrue(fixture.replica.step(), "the active worker must not block reservation");
            assertEquals(1, fixture.sentAfterIndexTwo().size());
            assertEquals(1, fixture.log.lastIndex());
            fixture.acknowledgeFromB(sent, 33);
            fixture.stepWithIo();
            assertTrue(first.stream().allMatch(CompletableFuture::isDone));
            assertTrue(next.stream().noneMatch(CompletableFuture::isDone));
            assertEquals(33, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertEquals(2, fixture.sentAfterIndexTwo().size());
            fixture.stepWithIo();
            assertEquals(65, fixture.log.lastIndex());
            assertEquals(33, fixture.log.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.DATA), forced);
            assertEquals(33, new FileLogStorage(root, A, GROUP).commitIndex());
        }
    }

    @Test
    void largePartialSuccessorOnlyLeavesWithAnAlreadyQualifiedPrefix() throws Exception {
        String option = "hyperraft.experimental.batchPolicy";
        String prior = System.setProperty(option, "true");
        try (var fixture = open(2)) {
            System.clearProperty(option);
            fixture.electAndCommitNoOp();
            forced.clear();
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var first = fixture.sentAfterIndexTwo().getFirst();
            var next = fixture.enqueueWrites(24);
            fixture.replica.step();
            assertEquals(1, fixture.sentAfterIndexTwo().size());
            fixture.stepWithIo();
            fixture.acknowledgeFromB(first, 33);
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(next.stream().noneMatch(CompletableFuture::isDone));
            fixture.stepWithIo();
            assertEquals(57, fixture.log.lastIndex());
            assertEquals(33, fixture.log.commitIndex());
            assertTrue(next.stream().allMatch(CompletableFuture::isDone));
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.DATA), forced);
        } finally {
            restore(option, prior);
        }
    }

    @Test
    void idleAckJoinsReadySuccessorAndDoesNotInventAQuorumForIt() throws Exception {
        try (var fixture = open(2)) {
            fixture.electAndCommitNoOp();
            forced.clear();
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var request = fixture.sentAfterIndexTwo().getFirst();
            fixture.stepWithIo();
            fixture.enqueueWrites(32);
            fixture.acknowledgeFromB(request, 33);
            fixture.stepWithIo();
            assertEquals(65, fixture.log.lastIndex());
            assertEquals(33, fixture.log.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.DATA), forced);
        }
    }

    @Test
    void lateAckLetsAlreadyReservedWorkPublishTheQualifiedPrefix() throws Exception {
        try (var fixture = open(2)) {
            fixture.electAndCommitNoOp();
            forced.clear();
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var first = fixture.sentAfterIndexTwo().getFirst();
            var successor = fixture.enqueueWrites(32);
            fixture.replica.step();
            fixture.stepWithIo();
            assertEquals(33, fixture.log.lastIndex());
            assertEquals(1, fixture.sentAfterIndexTwo().size());
            fixture.acknowledgeFromB(first, 33);
            fixture.stepWithIo();
            assertEquals(65, fixture.log.lastIndex());
            assertEquals(33, fixture.log.commitIndex());
            assertTrue(successor.stream().allMatch(CompletableFuture::isDone));
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.DATA), forced);
        }
    }

    @Test
    void noAckCannotStrandAReservationAndPartialAdjacentWorkDoesNotSplitTheWindow() throws Exception {
        try (var fixture = open(2)) {
            fixture.electAndCommitNoOp();
            var writes = fixture.enqueueWrites(33);
            fixture.replica.step();
            fixture.stepWithIo();
            assertEquals(33, fixture.log.lastIndex());
            assertFalse(writes.getLast().isDone());
            Thread.sleep(80);
            for (int i = 0; i < 5 && !writes.getLast().isDone(); i++) {
                fixture.stepWithIo();
            }
            assertEquals(34, writes.getLast().get(2, TimeUnit.SECONDS).index());
            assertEquals(1, fixture.log.commitIndex());
        }
    }

    @Test
    void higherTermAtQueueHeadPreventsAnotherReservationDuringPacing() throws Exception {
        try (var fixture = open(2)) {
            fixture.electAndCommitNoOp();
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var request = fixture.sentAfterIndexTwo().getFirst();
            fixture.stepWithIo();
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    request.requestId(), new ClusterId("cluster"), GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(2, true, 33, 0))));
            var next = fixture.enqueueWrites(32);
            fixture.replica.step();
            for (int i = 0; i < 4; i++) {
                fixture.stepWithIo();
            }
            assertEquals(2, fixture.replica.view().currentTerm());
            assertEquals(33, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(next.stream().allMatch(CompletableFuture::isCompletedExceptionally));
        }
    }

    @Test
    void missingPeerReplyStillReleasesAFullReservationAfterTheDeadline() throws Exception {
        try (var fixture = open(2)) {
            fixture.electAndCommitNoOp();
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var next = fixture.enqueueWrites(32);
            fixture.replica.step();
            fixture.stepWithIo();
            assertTrue(next.stream().noneMatch(CompletableFuture::isDone));
            Thread.sleep(80);
            for (int i = 0; i < 4; i++) {
                fixture.stepWithIo();
            }
            assertEquals(65, next.getLast().get(1, TimeUnit.SECONDS).index());
            assertEquals(1, fixture.log.commitIndex());
        }
    }

    @Test
    void duplicateActivityCannotRenewTheAdmissionDeadline() {
        var shortCredit = new PublicationCredit(java.time.Duration.ofNanos(50));
        shortCredit.acquire(20);
        shortCredit.acquire(55);
        assertTrue(shortCredit.occupied(69));
        assertFalse(shortCredit.occupied(70));
        var capped = new PublicationCredit(java.time.Duration.ofSeconds(1));
        capped.acquire(0);
        assertFalse(capped.occupied(TimeUnit.MILLISECONDS.toNanos(64)));
        capped.acquire(100);
        capped.release();
        assertFalse(capped.occupied(101));
    }

    @Test
    void smallerWindowRetainsTheSecondRangeForCatchUp() throws Exception {
        try (var fixture = open(1)) {
            fixture.electAndCommitNoOp();
            fixture.enqueueWrites(64);
            fixture.replica.step();
            var first = fixture.sentAfterIndexTwo();
            assertEquals(1, first.size());
            fixture.acknowledgeFromB(first.getFirst(), 65);
            fixture.stepWithIo();
            assertEquals(65, fixture.log.lastIndex());
            assertEquals(33, fixture.replica.progress(B).matchIndex());
            fixture.stepWithIo();
            assertEquals(33, fixture.log.commitIndex());
            fixture.replica.step();
            var follow = RaftPeerCodec.replication(fixture.sentAfterIndexTwo().getLast().payload());
            assertEquals(33, follow.prevLogIndex());
            assertEquals(32, follow.entries().size());
        }
    }

    @Test
    void stopDrainsTheSubmittedPairAndFailsUnsentReservationAndQueue() throws Exception {
        try (var fixture = open(2)) {
            fixture.electAndCommitNoOp();
            var writes = fixture.enqueueWrites(97);
            fixture.replica.step();
            fixture.replica.step();
            var stopped = fixture.replica.stopAndDrain().toCompletableFuture();
            assertFalse(stopped.isDone());
            assertTrue(writes.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            fixture.executor.completeNext();
            stopped.get(1, TimeUnit.SECONDS);
            assertEquals(65, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertEquals(2, fixture.sentAfterIndexTwo().size());
        }
    }

    @Test
    void rejectionOfStagedPairSettlesEveryReceiptInOrder() throws Exception {
        try (var fixture = open(2)) {
            fixture.electAndCommitNoOp();
            var writes = fixture.enqueueWrites(128);
            var order = new ArrayList<Integer>();
            for (int i = 0; i < writes.size(); i++) {
                int position = i;
                writes.get(i).whenComplete((entry, failure) -> order.add(position));
            }
            fixture.replica.step();
            fixture.replica.step();
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getLast(), 65);
            fixture.executor.completeNext();
            fixture.executor.shutdown();
            fixture.replica.step();
            assertTrue(writes.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertEquals(java.util.stream.IntStream.range(0, 128).boxed().toList(), order);
            assertFalse(fixture.replica.running());
            assertEquals(65, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
        }
    }
}
