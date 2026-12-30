package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.ReplicaElectionPersistenceTest.Fixture;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogIoObserver;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Exercises publication admission and independent peer ownership with
 * the actual inbox, delayed storage executor and forced file journal.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ReadyPublicationTest {
    private final Map<String, String> saved = new HashMap<>();

    @BeforeEach
    void enable() {
        for (var name : new String[] {"orderedWrites", "writePipeline", "coordinatedWrites", "pairedDispatch",
                "readyPairs", "adaptiveAck", "journalV2"}) {
            String key = "hyperraft.experimental." + name;
            saved.put(key, System.setProperty(key, "true"));
        }
    }

    @AfterEach
    void restore() {
        saved.forEach((k, v) -> {
            if (v == null) {
                System.clearProperty(k);
            } else {
                System.setProperty(k, v);
            }
        });
    }

    @Test
    void inspectorLeavesIncompletePairsAndRetainsFifo() {
        var box = new AppendMailbox(AppendSettings.defaults(), System::nanoTime);
        var rows = new ArrayList<ReplicaInbox.Append>();
        for (int i = 0; i < 65; i++) {
            var a = new ReplicaInbox.Append(new byte[1], new CompletableFuture<>(), null, 3);
            rows.add(a);
            assertTrue(box.offer(a));
            if (i < 63) {
                assertNull(box.takePair(3));
            }
        }
        assertNull(box.takePair(4));
        var pair = box.takePair(3);
        assertEquals(rows.subList(0, 32), pair.first());
        assertEquals(rows.subList(32, 64), pair.second());
        assertEquals(rows.subList(64, 65), box.drain());
        assertTrue(box.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rejectedSecondBatchDoesNotTransferTheFirst(boolean stale) {
        var box = new AppendMailbox(AppendSettings.defaults(), System::nanoTime);
        var rows = new ArrayList<ReplicaInbox.Append>();
        for (int i = 0; i < 64; i++) {
            var r = new ReplicaInbox.Append(new byte[!stale && i >= 62 ? 32768 : 1],
                    new CompletableFuture<>(), null, stale && i == 63 ? 7 : 3);
            rows.add(r);
            assertTrue(box.offer(r));
        }
        assertNull(box.takePair(3));
        assertNull(box.takePair(3));
        var rejected = new ArrayList<ReplicaInbox.Append>();
        box.discard(rejected::add);
        assertEquals(rows, rejected);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void exactRetirementRefillsBothSlotsBeforeLocalForce(boolean excess, @TempDir Path root) throws Exception {
        try (var f = new Fixture(root, 2, new LogIoObserver() {})) {
            f.electAndCommitNoOp();
            f.enqueueWrites(64);
            f.replica.step();
            var prior = f.sentAfterIndexTwo();
            assertEquals(2, prior.size());
            var tickets = f.enqueueWrites(64);
            f.replica.step();
            f.stepWithIo();
            assertEquals(65, f.log.lastIndex());
            assertEquals(2, f.sentAfterIndexTwo().size());
            // Expire the fixture's 35 ms pacing credit without running the
            // manual storage executor. Otherwise this ACK can start a normal
            // append instead of finding the second one already submitted.
            Thread.sleep(40);
            assertTrue(f.replica.step());
            assertEquals(2, f.sentAfterIndexTwo().size());
            f.acknowledgeFromB(prior.getLast(), excess ? 999 : 65);
            var sends = f.sentAfterIndexTwo();
            assertEquals(excess ? 2 : 4, sends.size());
            if (!excess) {
                assertEquals(65, RaftPeerCodec.replication(sends.get(2).payload()).prevLogIndex());
                assertEquals(97, RaftPeerCodec.replication(sends.get(3).payload()).prevLogIndex());
                assertNotEquals(sends.get(2).requestId(), sends.get(3).requestId());
                f.acknowledgeFromB(sends.getLast(), 129);
                f.acknowledgeFromB(sends.get(2), 97);
                f.acknowledgeFromB(prior.getLast(), 65);
                assertEquals(4, f.sentAfterIndexTwo().size());
            }
            assertEquals(65, f.replica.progress(new io.hyperraft.core.identity.NodeId("b")).matchIndex());
            assertEquals(1, f.log.commitIndex());
            assertTrue(tickets.stream().noneMatch(CompletableFuture::isDone));
            f.stepWithIo();
            assertEquals(129, f.log.lastIndex());
            assertEquals(65, f.log.commitIndex());
            if (!excess) {
                f.stepWithIo();
                assertEquals(129, f.log.commitIndex());
            }
            var recovered = new FileLogStorage(root, new io.hyperraft.core.identity.NodeId("a"),
                    new io.hyperraft.core.identity.GroupId("group"));
            assertEquals(f.log.commitIndex(), recovered.commitIndex());
            assertEquals(f.log.entries(2, 129), recovered.entries(2, 129));
        }
    }

    /**
     * A peer can acknowledge the new tail before the leader opens the
     * journal. Losing that path must fence the replica and every receipt.
     * Reopen the untouched directory to inspect the last durable prefix.
     */
    @Test
    void lostJournalAfterEarlyReplyFencesBothBatches(@TempDir Path root) throws Exception {
        Path node = root.resolve("live");
        Path savedPrefix = root.resolve("saved");
        try (var f = new Fixture(node, 2, LogIoObserver.DISABLED)) {
            f.electAndCommitNoOp();
            f.enqueueWrites(64);
            f.replica.step();
            var prior = f.sentAfterIndexTwo();
            assertEquals(2, prior.size());
            var pending = f.enqueueWrites(64);
            f.replica.step();
            f.stepWithIo();
            assertEquals(65, f.log.lastIndex());

            // Expire pacing credit while the manual storage executor stays paused.
            Thread.sleep(40);
            assertTrue(f.replica.step());
            assertEquals(2, f.sentAfterIndexTwo().size());
            f.acknowledgeFromB(prior.getLast(), 65);
            var refill = f.sentAfterIndexTwo();
            assertEquals(4, refill.size());
            f.acknowledgeFromB(refill.getLast(), 129);
            assertEquals(65, f.replica.progress(new io.hyperraft.core.identity.NodeId("b")).matchIndex());
            assertEquals(1, f.log.commitIndex());
            assertTrue(pending.stream().noneMatch(CompletableFuture::isDone));

            Files.move(node, savedPrefix);
            f.stepWithIo();
            assertFalse(f.replica.running());
            assertTrue(pending.stream().allMatch(CompletableFuture::isCompletedExceptionally));
        }
        var recovered = new FileLogStorage(savedPrefix, new io.hyperraft.core.identity.NodeId("a"),
                new io.hyperraft.core.identity.GroupId("group"));
        assertEquals(65, recovered.lastIndex());
        assertEquals(1, recovered.commitIndex());
        assertEquals(64, recovered.entries(2, 65).size());
    }
}
