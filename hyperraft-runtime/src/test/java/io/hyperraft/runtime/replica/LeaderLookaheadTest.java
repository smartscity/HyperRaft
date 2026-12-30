package io.hyperraft.runtime.replica;

import static io.hyperraft.storage.log.LogIoObserver.ForceTarget.DATA;
import static io.hyperraft.storage.log.LogIoObserver.ForceTarget.METADATA;
import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.ReplicaElectionPersistenceTest.Fixture;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Holds each real journal operation behind the manual executor. Peer
 * acknowledgements can precede local publication, never client success.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class LeaderLookaheadTest {
    private static final String PREFIX = "hyperraft.experimental.";
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final GroupId GROUP = new GroupId("group");
    private final Map<String, String> previous = new LinkedHashMap<>();
    private final List<LogIoObserver.ForceTarget> forces = new ArrayList<>();

    @TempDir
    Path root;

    @BeforeEach
    void enable() {
        previous.put(PREFIX + "coordinatedWrites", System.clearProperty(PREFIX + "coordinatedWrites"));
        previous.put(PREFIX + "pacedOffers", System.clearProperty(PREFIX + "pacedOffers"));
        for (String option : List.of("orderedWrites", "writePipeline", "journalV2", "adaptiveAck",
                "batchPolicy", "multiReserve", "commitSharing")) {
            previous.put(PREFIX + option, System.setProperty(PREFIX + option, "true"));
        }
    }

    @AfterEach
    void restore() {
        previous.forEach((key, value) -> {
            if (value == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, value);
            }
        });
    }

    private Fixture open(int window) throws InterruptedException {
        var fixture = new Fixture(root, window, new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long durationNanos) {
                forces.add(target);
            }
        });
        fixture.electAndCommitNoOp();
        forces.clear();
        return fixture;
    }

    private static void holdCommit(Fixture fixture) {
        var writes = fixture.enqueueWrites(32);
        fixture.replica.step();
        fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getFirst(), 33);
        fixture.stepWithIo();
        assertTrue(writes.stream().allMatch(CompletableFuture::isDone));
        assertEquals(33, fixture.log.lastIndex());
        assertEquals(1, fixture.log.commitIndex());
    }

    private Fixture openPaced() throws InterruptedException {
        System.setProperty(PREFIX + "multiReserve", "false");
        System.setProperty(PREFIX + "pacedOffers", "true");
        var fixture = open(2);
        System.clearProperty(PREFIX + "pacedOffers");
        return fixture;
    }

    /**
     * Stage while the prefix is still held by the manual worker. Inspect
     * the same dispatcher turn that collects it and acquires the credit.
     */
    private static List<CompletableFuture<LogEntry>> publishPrefix(Fixture fixture, int queued) {
        var prefix = fixture.enqueueWrites(32);
        fixture.replica.step();
        var pending = fixture.enqueueWrites(queued);
        fixture.replica.step();
        assertEquals(1, fixture.sentAfterIndexTwo().size(), "the prefix still needs local I/O");
        fixture.stepWithIo();
        assertEquals(33, fixture.log.lastIndex());
        assertEquals(1, fixture.log.commitIndex());
        assertTrue(prefix.stream().allMatch(CompletableFuture::isDone));
        assertTrue(pending.stream().noneMatch(CompletableFuture::isDone));
        return pending;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void joinedTailPublishesOnlyTheQualifiedPrefix(boolean earlyAck) throws Exception {
        System.setProperty(PREFIX + "coordinatedWrites", "true");
        try (var fixture = openPaced()) {
            holdCommit(fixture);
            var receipts = fixture.enqueueWrites(32);
            fixture.replica.step();
            var sent = fixture.sentAfterIndexTwo().getLast();
            if (earlyAck) {
                fixture.acknowledgeFromB(sent, 65);
                fixture.acknowledgeFromB(sent, 65);
            }
            assertEquals(33, fixture.replica.progress(B).matchIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(receipts.stream().noneMatch(CompletableFuture::isDone));
            fixture.executor.completeNext();
            assertTrue(receipts.stream().noneMatch(CompletableFuture::isDone));
            fixture.replica.step();
            assertEquals(65, receipts.getLast().get(1, TimeUnit.SECONDS).index());
            assertEquals(List.of(DATA, DATA), forces);
            var recovered = new FileLogStorage(root, A, GROUP);
            assertEquals(65, recovered.lastIndex());
            assertEquals(33, recovered.commitIndex());
            if (!earlyAck) {
                assertEquals(33, fixture.replica.progress(B).matchIndex());
                fixture.acknowledgeFromB(sent, 65);
            }
            fixture.stepWithIo();
            assertEquals(List.of(DATA, DATA, METADATA), forces);
            assertEquals(65, new FileLogStorage(root, A, GROUP).commitIndex());
        }
    }

    @Test
    void claimedTailNeverReopensForALateReservation() throws Exception {
        System.setProperty(PREFIX + "coordinatedWrites", "true");
        try (var fixture = openPaced()) {
            holdCommit(fixture);
            fixture.executor.completeNext();
            var receipts = fixture.enqueueWrites(32);
            fixture.replica.step();
            assertEquals(List.of(DATA, METADATA), forces);
            assertTrue(receipts.stream().noneMatch(CompletableFuture::isDone));
            fixture.stepWithIo();
            assertEquals(List.of(DATA, METADATA, DATA), forces);
            assertEquals(65, receipts.getLast().get(1, TimeUnit.SECONDS).index());
            assertEquals(33, fixture.log.commitIndex());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void joinedTailRejectsOutstandingReceiptsOnFailureOrStop(boolean stop) throws Exception {
        System.setProperty(PREFIX + "coordinatedWrites", "true");
        try (var fixture = openPaced()) {
            holdCommit(fixture);
            var receipts = fixture.enqueueWrites(64);
            fixture.replica.step();
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getLast(), 65);
            if (stop) {
                var drain = fixture.replica.stopAndDrain().toCompletableFuture();
                assertFalse(drain.isDone());
                fixture.executor.completeNext();
                drain.get(2, TimeUnit.SECONDS);
            } else {
                Path metadata = ReplicaStorageDirectory.at(root, A, GROUP).path().resolve("log.meta");
                Files.write(metadata, new byte[] {1}, StandardOpenOption.APPEND);
                fixture.stepWithIo();
                assertFalse(fixture.replica.running());
            }
            assertTrue(receipts.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            var recovered = new FileLogStorage(root, A, GROUP);
            assertEquals(stop ? 65 : 33, recovered.lastIndex());
            assertEquals(stop ? 33 : 1, recovered.commitIndex());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pacedTailCommitRestoresOnlyALiveOfferAtLocalHandoff(boolean retired) throws Exception {
        try (var fixture = openPaced()) {
            holdCommit(fixture);
            var first = fixture.enqueueWrites(32);
            fixture.replica.step();
            var offered = fixture.sentAfterIndexTwo();
            assertEquals(2, offered.size());
            var flight = offered.getLast();
            assertEquals(33, RaftPeerCodec.replication(flight.payload()).prevLogIndex());
            if (retired) {
                fixture.acknowledgeFromB(flight, 65);
            }
            var second = fixture.enqueueWrites(32);
            fixture.replica.step();
            assertEquals(2, fixture.sentAfterIndexTwo().size());
            assertEquals(1, fixture.log.commitIndex());
            assertEquals(33, fixture.log.lastIndex());

            fixture.stepWithIo();
            var sent = fixture.sentAfterIndexTwo();
            assertEquals(retired ? 2 : 3, sent.size());
            assertEquals(33, fixture.log.commitIndex());
            assertEquals(33, fixture.replica.progress(B).matchIndex());
            if (!retired) {
                assertEquals(65, RaftPeerCodec.replication(sent.getLast().payload()).prevLogIndex());
                assertNotEquals(flight.requestId(), sent.getLast().requestId());
                fixture.acknowledgeFromB(sent.getLast(), 97);
                assertEquals(33, fixture.replica.progress(B).matchIndex());
            }
            assertTrue(first.stream().noneMatch(CompletableFuture::isDone));
            assertTrue(second.stream().noneMatch(CompletableFuture::isDone));
            fixture.stepWithIo();
            assertEquals(65, first.getLast().get(1, TimeUnit.SECONDS).index());
            assertEquals(97, second.getLast().get(1, TimeUnit.SECONDS).index());
            assertEquals(retired ? 65 : 97, fixture.replica.progress(B).matchIndex());
            assertEquals(List.of(DATA, METADATA, DATA), forces);
            fixture.stepWithIo();
            assertEquals(retired ? 65 : 97, new FileLogStorage(root, A, GROUP).commitIndex());
        }
    }

    @Test
    void shutdownDuringTailCommitRejectsThePacedReservationEvenAfterARemoteAck() throws Exception {
        try (var fixture = openPaced()) {
            holdCommit(fixture);
            var writes = fixture.enqueueWrites(32);
            fixture.replica.step();
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getLast(), 65);
            assertEquals(33, fixture.replica.progress(B).matchIndex());
            var draining = fixture.replica.stopAndDrain().toCompletableFuture();
            fixture.executor.completeNext();
            draining.get(1, TimeUnit.SECONDS);
            assertTrue(writes.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertEquals(33, new FileLogStorage(root, A, GROUP).lastIndex());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pacedOfferPreservesTheSharedCommitAndDefersTheSuccessorAck(boolean reversed) throws Exception {
        try (var fixture = openPaced()) {
            var pending = publishPrefix(fixture, 32);
            var sent = fixture.sentAfterIndexTwo();
            assertEquals(2, sent.size());
            assertNotEquals(sent.getFirst().requestId(), sent.getLast().requestId());
            var suffix = RaftPeerCodec.replication(sent.getLast().payload());
            assertEquals(33, suffix.prevLogIndex());
            assertEquals(1, suffix.prevLogTerm());
            assertEquals(1, suffix.leaderCommit());
            assertEquals(32, suffix.entries().size());
            assertEquals(34, suffix.entries().getFirst().index());
            assertEquals(65, suffix.entries().getLast().index());

            if (reversed) {
                fixture.acknowledgeFromB(sent.getLast(), 65);
                fixture.acknowledgeFromB(sent.getFirst(), 33);
                // B's cumulative reply retired its prefix. Only C can
                // qualify index 33 while the successor is not durable.
                var other = fixture.sentDataTo(C).stream()
                        .filter(message -> RaftPeerCodec.replication(message.payload())
                                .entries().getLast().index() == 33)
                        .findFirst().orElseThrow();
                fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                        other.requestId(), new ClusterId("cluster"), GROUP, C,
                        RaftPeerCodec.encode(new ReplicationResult(1, true, 33, 0))));
                fixture.replica.step();
            } else {
                fixture.acknowledgeFromB(sent.getFirst(), 33);
                fixture.acknowledgeFromB(sent.getLast(), 65);
            }
            // Drain any reply queued during handoff without releasing I/O.
            fixture.replica.step();
            assertEquals(reversed ? 1 : 33, fixture.replica.progress(B).matchIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertEquals(List.of(DATA), forces);
            assertTrue(pending.stream().noneMatch(CompletableFuture::isDone));
            fixture.stepWithIo();
            assertEquals(65, fixture.replica.progress(B).matchIndex());
            assertEquals(65, pending.getLast().get(1, TimeUnit.SECONDS).index());
            assertEquals(33, fixture.log.commitIndex());
            assertEquals(List.of(DATA, DATA), forces);
            assertEquals(2, fixture.sentAfterIndexTwo().stream().map(PeerMessage::requestId).distinct().count());
            fixture.stepWithIo();
            assertEquals(List.of(DATA, DATA, METADATA), forces);
            assertEquals(65, new FileLogStorage(root, A, GROUP).commitIndex());
        }
    }

    @ParameterizedTest
    @CsvSource({"false,true,false,2,32", "true,false,false,2,32", "true,true,true,2,32",
            "true,true,false,1,32", "true,true,false,2,31"})
    void earlyReplicationRequiresAnEnabledSingleReservationAndFreeSlot(
            boolean paced, boolean adaptive, boolean multiple, int window, int queued) throws Exception {
        System.setProperty(PREFIX + "pacedOffers", Boolean.toString(paced));
        System.setProperty(PREFIX + "adaptiveAck", Boolean.toString(adaptive));
        System.setProperty(PREFIX + "multiReserve", Boolean.toString(multiple));
        try (var fixture = open(window)) {
            System.setProperty(PREFIX + "pacedOffers", Boolean.toString(!paced));
            publishPrefix(fixture, queued);
            assertEquals(1, fixture.sentAfterIndexTwo().size());
        }
    }

    @Test
    void queuedHigherTermPreventsPacingANewReservation() throws Exception {
        try (var fixture = openPaced()) {
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var pending = fixture.enqueueWrites(32);
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    fixture.sentAfterIndexTwo().getFirst().requestId(), new ClusterId("cluster"), GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(2, true, 33, 0))));
            for (int i = 0; i < 8; i++) {
                fixture.stepWithIo();
            }
            assertEquals(2, fixture.replica.view().currentTerm());
            assertEquals(1, fixture.sentAfterIndexTwo().size());
            assertEquals(33, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(pending.stream().allMatch(CompletableFuture::isCompletedExceptionally));
        }
    }

    @Test
    void stoppingDuringPacingFindsNoSubmittedSuccessorAndRejectsTheQueue() throws Exception {
        try (var fixture = openPaced()) {
            var pending = publishPrefix(fixture, 64);
            assertEquals(2, fixture.sentAfterIndexTwo().size());
            assertTrue(fixture.executor.shutdownNow().isEmpty(), "only peer work can run before the ACK");
            fixture.replica.stopAndDrain().toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertTrue(pending.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            var reopened = new FileLogStorage(root, A, GROUP);
            assertEquals(33, reopened.lastIndex());
            assertEquals(1, reopened.commitIndex());
        }
    }

    @Test
    void failedPacedPublicationCannotPromoteTheDeferredAck() throws Exception {
        try (var fixture = openPaced()) {
            var pending = publishPrefix(fixture, 32);
            var sent = fixture.sentAfterIndexTwo();
            assertEquals(2, sent.size());
            fixture.acknowledgeFromB(sent.getFirst(), 33);
            fixture.acknowledgeFromB(sent.getLast(), 65);
            fixture.replica.step();
            Path metadata = ReplicaStorageDirectory.at(root, A, GROUP).path().resolve("log.meta");
            Files.write(metadata, new byte[] {1}, StandardOpenOption.APPEND);
            fixture.stepWithIo();
            assertFalse(fixture.replica.running());
            assertTrue(pending.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            fixture.replica.stopAndDrain().toCompletableFuture().get(2, TimeUnit.SECONDS);
            var reopened = new FileLogStorage(root, A, GROUP);
            assertEquals(33, reopened.lastIndex());
            assertEquals(1, reopened.commitIndex());
        }
    }

    @ParameterizedTest
    @CsvSource({"false,true,true,0", "true,false,true,1", "true,true,false,0", "true,true,true,2"})
    void onlyThePipelineCanOfferBothBatchesDuringTailCommit(
            boolean ordered, boolean pipeline, boolean multiple, int early) throws Exception {
        System.setProperty(PREFIX + "orderedWrites", Boolean.toString(ordered));
        System.setProperty(PREFIX + "writePipeline", Boolean.toString(pipeline));
        System.setProperty(PREFIX + "multiReserve", Boolean.toString(multiple));
        System.setProperty(PREFIX + "commitSharing", "false");
        try (var fixture = open(2)) {
            holdCommit(fixture);
            var pending = fixture.enqueueWrites(64);
            fixture.replica.step();
            assertEquals(1 + early, fixture.sentAfterIndexTwo().size());
            assertEquals(33, fixture.log.lastIndex());
            assertTrue(pending.stream().noneMatch(CompletableFuture::isDone));
            var drain = fixture.replica.stopAndDrain().toCompletableFuture();
            fixture.executor.completeNext();
            drain.get(1, TimeUnit.SECONDS);
            assertTrue(pending.stream().allMatch(CompletableFuture::isCompletedExceptionally));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void earlyOffersRespectWindowAndCannotPublishBeforeLocalAppend(int window) throws Exception {
        try (var fixture = open(window)) {
            holdCommit(fixture);
            var writes = fixture.enqueueWrites(64);
            fixture.replica.step();
            var sent = fixture.sentAfterIndexTwo();
            assertEquals(1 + window, sent.size());
            for (int i = 1; i <= window; i++) {
                var data = RaftPeerCodec.replication(sent.get(i).payload());
                assertEquals(1 + 32 * i, data.prevLogIndex());
                assertEquals(1, data.leaderCommit());
                assertEquals(32, data.entries().size());
            }
            fixture.acknowledgeFromB(sent.getLast(), 97);
            if (window == 2) {
                fixture.acknowledgeFromB(sent.get(1), 65);
            }
            assertEquals(33, fixture.replica.progress(B).matchIndex());
            assertEquals(List.of(DATA), forces);
            fixture.stepWithIo();
            assertEquals(33, fixture.log.commitIndex());
            assertEquals(33, fixture.log.lastIndex());
            assertTrue(writes.stream().noneMatch(CompletableFuture::isDone));
            assertEquals(sent.size(), fixture.sentAfterIndexTwo().size(), "no duplicate early offer");
            fixture.stepWithIo();
            assertEquals(97, fixture.log.lastIndex());
            assertEquals(33, fixture.log.commitIndex());
            assertEquals(33 + window * 32, fixture.replica.progress(B).matchIndex());
            assertEquals(List.of(DATA, METADATA, DATA), forces);
            for (int i = 0; i < 64; i++) {
                assertEquals(34 + i, writes.get(i).get(1, TimeUnit.SECONDS).index());
            }
            fixture.stepWithIo();
            assertEquals(33 + window * 32, fixture.log.commitIndex());
            assertEquals(fixture.log.commitIndex(), new FileLogStorage(root, A, GROUP).commitIndex());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void laterBatchJoinsOnlyALiveFirstOffer(boolean retired) throws Exception {
        try (var fixture = open(2)) {
            holdCommit(fixture);
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var first = fixture.sentAfterIndexTwo().getLast();
            if (retired) {
                fixture.acknowledgeFromB(first, 65);
            }
            var next = fixture.enqueueWrites(32);
            fixture.replica.step();
            var sent = fixture.sentAfterIndexTwo();
            assertEquals(retired ? 2 : 3, sent.size());
            if (!retired) {
                assertEquals(65, RaftPeerCodec.replication(sent.getLast().payload()).prevLogIndex());
                assertNotEquals(first.requestId(), sent.getLast().requestId());
            }
            assertEquals(33, fixture.log.lastIndex());
            assertEquals(33, fixture.replica.progress(B).matchIndex());
            assertTrue(next.stream().noneMatch(CompletableFuture::isDone));
            fixture.stepWithIo();
            fixture.stepWithIo();
            assertEquals(97, next.getLast().get(1, TimeUnit.SECONDS).index());
            assertEquals(List.of(DATA, METADATA, DATA), forces);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyTheTwoReservedBatchesPrecedeALaterHigherTerm(boolean separateArrivals) throws Exception {
        try (var fixture = open(2)) {
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var next = new ArrayList<>(fixture.enqueueWrites(separateArrivals ? 32 : 64));
            fixture.replica.step();
            if (separateArrivals) {
                next.addAll(fixture.enqueueWrites(32));
                assertTrue(fixture.replica.step());
            }
            var third = fixture.enqueueWrites(32);
            fixture.replica.step();
            assertEquals(1, fixture.sentAfterIndexTwo().size(), "unpublished prefix cannot be sent");
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.REPLICATION_RESULT,
                    fixture.sentAfterIndexTwo().getFirst().requestId(), new ClusterId("cluster"), GROUP, B,
                    RaftPeerCodec.encode(new ReplicationResult(2, true, 33, 0))));
            for (int i = 0; i < 8; i++) {
                fixture.stepWithIo();
            }
            assertEquals(2, fixture.replica.view().currentTerm());
            assertEquals(97, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertEquals(97, next.getLast().get(1, TimeUnit.SECONDS).index());
            assertTrue(third.stream().allMatch(CompletableFuture::isCompletedExceptionally));
        }
    }

    @Test
    void pinnedMismatchKeepsTheSecondBatchInTheMailbox() throws Exception {
        try (var fixture = open(2)) {
            holdCommit(fixture);
            var first = fixture.enqueueWrites(32);
            var stale = fixture.replica.append(new byte[] {7}, null, 0);
            fixture.enqueueWrites(31);
            fixture.replica.step();
            assertEquals(2, fixture.sentAfterIndexTwo().size());
            assertFalse(stale.isDone());
            fixture.stepWithIo();
            assertFalse(stale.isDone());
            fixture.stepWithIo();
            assertTrue(first.stream().allMatch(CompletableFuture::isDone));
            assertEquals(65, fixture.log.lastIndex());
            fixture.replica.close();
            assertTrue(stale.isCompletedExceptionally());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readyShortBatchCanCarryOnlyTheQualifiedPrefix(boolean share) throws Exception {
        System.setProperty(PREFIX + "multiReserve", "false");
        System.setProperty(PREFIX + "commitSharing", Boolean.toString(share));
        try (var fixture = open(2)) {
            System.setProperty(PREFIX + "commitSharing", Boolean.toString(!share));
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var tail = fixture.enqueueWrites(3);
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getFirst(), 33);
            fixture.stepWithIo();
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(tail.stream().noneMatch(CompletableFuture::isDone));
            fixture.stepWithIo();
            var reopened = new FileLogStorage(root, A, GROUP);
            assertEquals(33, reopened.commitIndex());
            assertEquals(share ? 36 : 33, reopened.lastIndex());
            assertEquals(List.of(DATA, share ? DATA : METADATA), forces);
            assertEquals(share, tail.getLast().isDone());
        }
    }

    /**
     * The dispatcher must submit the standalone commit immediately. A
     * short suffix remains queued until the ordinary turn or until enough
     * work arrives to attach a complete batch before the worker takes it.
     */
    @ParameterizedTest
    @ValueSource(ints = {1, 7, 23, 24, 31})
    void aCommitDoesNotSplitAnAdmittedBatch(int count) throws Exception {
        System.setProperty(PREFIX + "coordinatedWrites", "true");
        System.setProperty(PREFIX + "commitSharing", "false");
        try (var fixture = openPaced()) {
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var suffix = fixture.enqueueWrites(count);
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getFirst(), 33);
            fixture.stepWithIo();
            assertEquals(1, fixture.sentAfterIndexTwo().size());
            assertEquals(1, fixture.log.commitIndex());
            var rest = fixture.enqueueWrites(32 - count);
            fixture.replica.step();
            var sent = fixture.sentAfterIndexTwo();
            assertEquals(2, sent.size());
            assertEquals(32, RaftPeerCodec.replication(sent.getLast().payload()).entries().size());
            assertTrue(suffix.stream().noneMatch(CompletableFuture::isDone));
            fixture.stepWithIo();
            assertEquals(List.of(DATA, DATA), forces);
            assertEquals(33 + count, suffix.getLast().get(1, TimeUnit.SECONDS).index());
            assertEquals(65, rest.getLast().get(1, TimeUnit.SECONDS).index());
            var recovered = new FileLogStorage(root, A, GROUP);
            assertEquals(33, recovered.commitIndex());
            assertEquals(65, recovered.lastIndex());
        }
    }

    @Test
    void ordinaryDueSuffixRunsEvenWithoutFurtherTraffic() throws Exception {
        System.setProperty(PREFIX + "coordinatedWrites", "true");
        System.setProperty(PREFIX + "commitSharing", "false");
        try (var fixture = openPaced()) {
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var suffix = fixture.enqueueWrites(1);
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getFirst(), 33);
            fixture.stepWithIo();
            fixture.stepWithIo();
            assertEquals(List.of(DATA, METADATA), forces);
            assertEquals(33, fixture.log.commitIndex());
            assertFalse(suffix.getFirst().isDone());
            fixture.stepWithIo();
            assertEquals(34, suffix.getFirst().get(1, TimeUnit.SECONDS).index());
            assertEquals(33, new FileLogStorage(root, A, GROUP).commitIndex());
        }
    }

    /**
     * Duplicate early replies cannot qualify the suffix through its own
     * force. Reopen after each operation to check the separate boundaries.
     */
    @Test
    void fullTailCarriesAWholeBatchAndDoesNotSplitTheNextOne() throws Exception {
        int count = 32;
        System.setProperty(PREFIX + "coordinatedWrites", "true");
        System.setProperty(PREFIX + "commitSharing", "false");
        try (var fixture = openPaced()) {
            fixture.enqueueWrites(32);
            fixture.replica.step();
            var suffix = fixture.enqueueWrites(count);
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getFirst(), 33);
            fixture.stepWithIo();
            assertEquals(1, fixture.log.commitIndex());
            var message = fixture.sentAfterIndexTwo().getLast();
            assertEquals(33, RaftPeerCodec.replication(message.payload()).prevLogIndex());
            var next = fixture.enqueueWrites(2);
            fixture.acknowledgeFromB(message, 33 + count);
            fixture.acknowledgeFromB(message, 33 + count);
            assertTrue(suffix.stream().noneMatch(CompletableFuture::isDone));
            assertEquals(33, fixture.replica.progress(B).matchIndex());

            fixture.stepWithIo();
            assertEquals(List.of(DATA, DATA), forces);
            var recovered = new FileLogStorage(root, A, GROUP);
            assertEquals(33, recovered.commitIndex());
            assertEquals(33 + count, recovered.lastIndex());
            assertEquals(33 + count, suffix.getLast().get(1, TimeUnit.SECONDS).index());
            assertTrue(next.stream().noneMatch(CompletableFuture::isDone));

            fixture.stepWithIo();
            assertEquals(List.of(DATA, DATA, METADATA), forces);
            assertEquals(33 + count, fixture.log.commitIndex());
            assertEquals(33 + count, fixture.log.lastIndex());
            assertTrue(next.stream().noneMatch(CompletableFuture::isDone));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void progressDuringAPartialCommitRechecksReadyWorkWithoutWaiting(boolean coordinated) throws Exception {
        System.setProperty(PREFIX + "commitSharing", Boolean.toString(!coordinated));
        System.setProperty(PREFIX + "coordinatedWrites", Boolean.toString(coordinated));
        try (var fixture = open(2)) {
            fixture.enqueueWrites(64);
            fixture.replica.step();
            var sent = fixture.sentAfterIndexTwo();
            fixture.acknowledgeFromB(sent.getFirst(), 33);
            fixture.stepWithIo();
            int count = coordinated ? 32 : 3;
            var tail = fixture.enqueueWrites(count);
            fixture.acknowledgeFromB(sent.getLast(), 65);
            assertEquals(1, fixture.log.commitIndex());
            fixture.stepWithIo();
            assertEquals(33, fixture.log.commitIndex());
            assertTrue(tail.stream().noneMatch(CompletableFuture::isDone));
            fixture.stepWithIo();
            assertEquals(List.of(DATA, METADATA, DATA), forces);
            assertEquals(65 + count, fixture.log.lastIndex());
            assertEquals(65, fixture.log.commitIndex());
            assertEquals(65 + count, tail.getLast().get(1, TimeUnit.SECONDS).index());
        }
    }

    @Test
    void failedTailCommitCannotPromoteEarlyOffersOrLeakReservations() throws Exception {
        try (var fixture = open(2)) {
            holdCommit(fixture);
            var receipts = fixture.enqueueWrites(64);
            fixture.replica.step();
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getLast(), 97);
            Path metadata = ReplicaStorageDirectory.at(root, A, GROUP).path().resolve("log.meta");
            Files.write(metadata, new byte[] {1}, StandardOpenOption.APPEND);
            fixture.stepWithIo();
            assertFalse(fixture.replica.running());
            assertTrue(receipts.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            fixture.replica.stopAndDrain().toCompletableFuture().get(2, TimeUnit.SECONDS);
            var reopened = new FileLogStorage(root, A, GROUP);
            assertEquals(33, reopened.lastIndex());
            assertEquals(1, reopened.commitIndex());
        }
    }

    @Test
    void shutdownDrainsTheExistingCommitAndRejectsBothOfferedBatches() throws Exception {
        try (var fixture = open(2)) {
            holdCommit(fixture);
            var receipts = fixture.enqueueWrites(96);
            fixture.replica.step();
            assertEquals(3, fixture.sentAfterIndexTwo().size());
            var drain = fixture.replica.stopAndDrain().toCompletableFuture();
            assertFalse(drain.isDone());
            assertTrue(receipts.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            fixture.executor.completeNext();
            drain.get(1, TimeUnit.SECONDS);
            var reopened = new FileLogStorage(root, A, GROUP);
            assertEquals(33, reopened.lastIndex());
            assertEquals(33, reopened.commitIndex());
        }
    }

    @Test
    void rejectedHandoffSettlesTheReservedPairAndQueuedWork() throws Exception {
        try (var fixture = open(2)) {
            holdCommit(fixture);
            var receipts = fixture.enqueueWrites(96);
            fixture.replica.step();
            fixture.executor.completeNext();
            fixture.executor.shutdown();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            assertTrue(receipts.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertEquals(33, fixture.log.lastIndex());
            assertEquals(33, fixture.log.commitIndex());
        }
    }
}
