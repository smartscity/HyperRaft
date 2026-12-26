package io.hyperraft.runtime.replica;

import static io.hyperraft.storage.log.LogIoObserver.ForceTarget.DATA;
import static io.hyperraft.storage.log.LogIoObserver.ForceTarget.METADATA;
import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.ReplicaElectionPersistenceTest.Fixture;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Controls the response order and actual journal publications independently.
 * Local receipts prove persistence only. The test never treats them as Apply.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class PairedAcknowledgementTest {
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
        for (String option : List.of("orderedWrites", "writePipeline", "journalV2",
                "multiReserve", "pairedAcks")) {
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

    private Fixture open() {
        return open(ReadSettings.defaults());
    }

    private Fixture open(ReadSettings reads) {
        return new Fixture(root, 2, new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long durationNanos) {
                forces.add(target);
            }
        }, reads);
    }

    private void elect(Fixture fixture) throws InterruptedException {
        fixture.electAndCommitNoOp();
        respond(fixture, C, 1, 1);
        fixture.replica.step();
        assertEquals(1, fixture.replica.progress(C).matchIndex());
        forces.clear();
    }

    /**
     * Queue a reply for an actual request without executing a dispatcher turn.
     */
    private static void respond(Fixture fixture, NodeId peer, long match, long term) {
        PeerMessage request = fixture.sentDataTo(peer).stream()
                .filter(message -> RaftPeerCodec.replication(message.payload())
                        .entries().getLast().index() == match)
                .findFirst().orElseThrow();
        var reply = new PeerMessage(MessageType.REPLICATION_RESULT, request.requestId(),
                new ClusterId("cluster"), GROUP, peer,
                RaftPeerCodec.encode(new ReplicationResult(term, true, match, 0)));
        assertEquals(PeerAdmission.ACCEPTED, fixture.replica.onPeerMessage(reply));
    }

    private static void both(Fixture fixture, long match) {
        respond(fixture, B, match, 1);
        respond(fixture, C, match, 1);
    }

    /**
     * Both ACKs arrive after local persistence. The first is sufficient for
     * quorum, while the second normally prevents the next append from carrying it.
     */
    @Nested
    final class IdleCommitCarry {
        @BeforeEach
        void selectCarrier() {
            for (String option : List.of("commitSharing", "commitCarry")) {
                previous.put(PREFIX + option, System.setProperty(PREFIX + option, "true"));
            }
        }

        private void persistTail(Fixture fixture) throws InterruptedException {
            elect(fixture);
            fixture.enqueueWrites(32);
            fixture.replica.step();
            fixture.stepWithIo();
            assertEquals(List.of(DATA), forces);
            assertEquals(33, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void onlyAnEnabledCarrierPublishesTheQuorumWithItsSuccessor(boolean enabled) throws Exception {
            if (!enabled) {
                System.clearProperty(PREFIX + "commitCarry");
            }
            try (var fixture = open()) {
                System.setProperty(PREFIX + "commitCarry", Boolean.toString(!enabled));
                persistTail(fixture);
                var next = fixture.enqueueWrites(1).getFirst();
                both(fixture, 33);
                fixture.replica.step();
                assertEquals(enabled ? 33 : 1, fixture.replica.progress(C).matchIndex());
                assertEquals(1, fixture.log.commitIndex());
                assertFalse(next.isDone());
                fixture.stepWithIo();
                assertEquals(List.of(DATA, enabled ? DATA : METADATA), forces);
                var reopened = new FileLogStorage(root, A, GROUP);
                assertEquals(33, reopened.commitIndex());
                assertEquals(enabled ? 34 : 33, reopened.lastIndex());
                assertEquals(enabled, next.isDone());
                if (!enabled) {
                    for (int i = 0; i < 3; i++) {
                        fixture.stepWithIo();
                    }
                    assertEquals(List.of(DATA, METADATA, DATA), forces);
                }
                assertEquals(34, next.get(1, TimeUnit.SECONDS).index());
                assertEquals(33, fixture.log.commitIndex());
                respond(fixture, B, 34, 1);
                fixture.replica.step();
                fixture.stepWithIo();
                assertEquals(METADATA, forces.getLast());
                assertEquals(34, new FileLogStorage(root, A, GROUP).commitIndex());
            }
        }

        @ParameterizedTest
        @ValueSource(strings = {"missing", "stale-pin", "higher-term", "duplicate", "extra", "malformed", "conflict"})
        void otherHeadsDoNotDelayTheStandaloneCommit(String scenario) throws Exception {
            try (var fixture = open()) {
                persistTail(fixture);
                var next = switch (scenario) {
                    case "missing" -> null;
                    case "stale-pin" -> fixture.replica.append(new byte[] {7}, null, 0);
                    default -> fixture.enqueueWrites(1).getFirst();
                };
                respond(fixture, B, 33, 1);
                switch (scenario) {
                    case "higher-term" -> respond(fixture, C, 33, 2);
                    case "duplicate" -> respond(fixture, B, 33, 1);
                    case "extra" -> both(fixture, 33);
                    case "malformed", "conflict" -> {
                        var request = fixture.sentDataTo(C).getLast();
                        byte[] payload = scenario.equals("malformed") ? new byte[] {1}
                                : RaftPeerCodec.encode(new ReplicationResult(1, false, 0, 2));
                        var response = new PeerMessage(MessageType.REPLICATION_RESULT, request.requestId(),
                                new ClusterId("cluster"), GROUP, C, payload);
                        assertEquals(PeerAdmission.ACCEPTED, fixture.replica.onPeerMessage(response));
                    }
                    default -> respond(fixture, C, 33, 1);
                }
                fixture.replica.step();
                assertEquals(1, fixture.log.commitIndex());
                fixture.stepWithIo();
                assertEquals(List.of(DATA, METADATA), forces);
                assertEquals(33, fixture.log.commitIndex());
                for (int i = 0; i < 6; i++) {
                    fixture.stepWithIo();
                }
                assertTrue(fixture.replica.running());
                if (scenario.equals("higher-term")) {
                    assertEquals(2, fixture.replica.view().currentTerm());
                }
                if (next != null) {
                    assertTrue(next.isDone());
                    assertEquals(scenario.equals("higher-term") || scenario.equals("stale-pin"),
                            next.isCompletedExceptionally());
                }
            }
        }

        @Test
        void readIndexConfirmationRemainsAvailableToItsOwnRound() throws Exception {
            // Seal on admission so the next tick sends the probe regardless
            // of how much wall time elapsed between the two manual turns.
            var defaults = ReadSettings.defaults();
            var single = new ReadSettings(1, defaults.maxBatchDelay(), defaults.maxPendingReadsPerGroup(),
                    defaults.pendingTimeout(), defaults.slowQueryThreshold());
            try (var fixture = open(single)) {
                persistTail(fixture);
                var read = fixture.replica.readIndex(System.nanoTime() + TimeUnit.SECONDS.toNanos(10));
                fixture.replica.step();
                fixture.replica.step();
                var next = fixture.enqueueWrites(1).getFirst();
                respond(fixture, B, 33, 1);
                fixture.confirmReadFromC(1, 33);
                fixture.replica.step();
                assertFalse(read.isDone());
                assertFalse(next.isDone());
                fixture.stepWithIo();
                assertEquals(List.of(DATA, METADATA), forces);
                for (int i = 0; i < 4; i++) {
                    fixture.stepWithIo();
                }
                assertEquals(33, read.get(1, TimeUnit.SECONDS));
                assertEquals(1, fixture.replica.progress(C).matchIndex());
                assertEquals(34, next.get(1, TimeUnit.SECONDS).index());
            }
        }

        @Test
        void rejectedCarrierSettlesTheReceiptWithoutPublishingThePrefix() throws Exception {
            try (var fixture = open()) {
                persistTail(fixture);
                var next = fixture.enqueueWrites(1).getFirst();
                both(fixture, 33);
                fixture.executor.shutdown();
                fixture.replica.step();
                assertFalse(fixture.replica.running());
                assertTrue(next.isCompletedExceptionally());
                assertEquals(List.of(DATA), forces);
                assertEquals(1, new FileLogStorage(root, A, GROUP).commitIndex());
            }
        }

        @Test
        void shutdownWaitsForTheCarrierAndPreservesTheDurableBoundary() throws Exception {
            try (var fixture = open()) {
                persistTail(fixture);
                var next = fixture.enqueueWrites(1).getFirst();
                both(fixture, 33);
                fixture.replica.step();
                var drain = fixture.replica.stopAndDrain().toCompletableFuture();
                assertFalse(drain.isDone());
                fixture.executor.completeNext();
                drain.get(1, TimeUnit.SECONDS);
                assertTrue(next.isDone());
                assertEquals(List.of(DATA, DATA), forces);
                var reopened = new FileLogStorage(root, A, GROUP);
                assertEquals(33, reopened.commitIndex());
                assertEquals(34, reopened.lastIndex());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {128, 256})
    void fourQueuedSuccessesCarryTheWholePrefixWithTheNextPublication(int outstanding) throws Exception {
        try (var fixture = open()) {
            elect(fixture);
            System.clearProperty(PREFIX + "pairedAcks");
            var writes = fixture.enqueueWrites(outstanding);
            fixture.replica.step();
            for (int start = 0; start < outstanding; start += 64) {
                both(fixture, start + 33);
                both(fixture, start + 65);
                assertEquals(start + 1, fixture.log.lastIndex());
                assertTrue(writes.subList(start, outstanding).stream().noneMatch(CompletableFuture::isDone));
                fixture.stepWithIo();
                assertEquals(start + 65, fixture.log.lastIndex());
                assertEquals(start + 1, fixture.log.commitIndex());
                assertEquals(Collections.nCopies(start / 64 + 1, DATA), forces);
                for (int i = start; i < start + 64; i++) {
                    assertEquals(i + 2, writes.get(i).get(1, TimeUnit.SECONDS).index());
                }
            }
            fixture.stepWithIo();
            assertEquals(outstanding / 64 + 1, forces.size());
            assertEquals(METADATA, forces.getLast());
            var reopened = new FileLogStorage(root, A, GROUP);
            assertEquals(outstanding + 1, reopened.commitIndex());
            assertEquals(fixture.log.entries(2, outstanding + 1), reopened.entries(2, outstanding + 1));
        }
    }

    @Test
    void originalBudgetStopsBeforeTheSecondRoundOfSuccesses() throws Exception {
        System.clearProperty(PREFIX + "pairedAcks");
        try (var fixture = open()) {
            elect(fixture);
            System.setProperty(PREFIX + "pairedAcks", "true");
            fixture.enqueueWrites(128);
            fixture.replica.step();
            both(fixture, 33);
            both(fixture, 65);
            assertStandalonePrefix(fixture);
        }
    }

    @Test
    void duplicateHeadRepliesConsumeTheBudgetWithoutVotingTwice() throws Exception {
        try (var fixture = open()) {
            elect(fixture);
            fixture.enqueueWrites(128);
            fixture.replica.step();
            both(fixture, 33);
            both(fixture, 33);
            both(fixture, 65);
            assertStandalonePrefix(fixture);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void leadershipControlOnEitherQueuePreventsAdditionalCollection(boolean confirmation) throws Exception {
        try (var fixture = open()) {
            elect(fixture);
            fixture.enqueueWrites(128);
            fixture.replica.step();
            if (confirmation) {
                fixture.replica.transfers().confirm(java.util.UUID.randomUUID(),
                        0, null, null, TimeUnit.SECONDS.toNanos(10));
                assertTrue(fixture.replica.transfers().hasPending());
            } else {
                fixture.replica.transferLeadership(C);
            }
            both(fixture, 33);
            both(fixture, 65);
            assertStandalonePrefix(fixture);
        }
    }

    @Test
    void singleBatchDoesNotExtendTheOrdinaryPass() throws Exception {
        try (var fixture = open()) {
            elect(fixture);
            fixture.enqueueWrites(32);
            fixture.replica.step();
            fixture.enqueueWrites(64);
            both(fixture, 33);
            both(fixture, 33);
            assertStandalonePrefix(fixture);
        }
    }

    private void assertStandalonePrefix(Fixture fixture) {
        fixture.stepWithIo();
        fixture.stepWithIo();
        assertEquals(List.of(DATA, METADATA), forces);
        assertEquals(33, fixture.log.commitIndex());
    }

    @Test
    void higherTermStopsCollectionBeforeTheSecondAcknowledgementAndLimitsReservedWork() throws Exception {
        try (var fixture = open()) {
            elect(fixture);
            var writes = fixture.enqueueWrites(256);
            fixture.replica.step();
            fixture.replica.step();
            both(fixture, 33);
            respond(fixture, C, 65, 2);
            respond(fixture, B, 65, 1);
            for (int i = 0; i < 10; i++) {
                fixture.stepWithIo();
            }
            assertEquals(2, fixture.replica.view().currentTerm());
            assertEquals(129, fixture.log.lastIndex());
            assertEquals(33, fixture.log.commitIndex());
            assertEquals(129, writes.get(127).get(1, TimeUnit.SECONDS).index());
            assertTrue(writes.subList(128, 256).stream().allMatch(CompletableFuture::isCompletedExceptionally));
        }
    }
}
