package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.ReplicaElectionPersistenceTest.Fixture;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercise the real protocol owner with deterministic control over disk completion.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class WindowPublicationTest {
    private final java.util.Map<String, String> previous = new java.util.LinkedHashMap<>();

    @BeforeEach
    void enableWindow() {
        for (String flag : List.of("journalV2", "orderedWrites", "writePipeline", "adaptiveAck",
                "efficientDispatch", "followerCoalescing", "batchPolicy", "pacedOffers", "applyWakeup",
                "coordinatedWrites", "creditWindow", "pairedDispatch", "compactRun", "readyPairs",
                "windowPublication")) {
            String property = "hyperraft.experimental." + flag;
            previous.put(property, System.setProperty(property, "true"));
        }
    }

    @AfterEach
    void restoreWindow() {
        previous.forEach((property, value) -> {
            if (value == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, value);
            }
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void qualifyOnlyCoveredLocalPrefix(int mode, @TempDir Path root) throws Exception {
        var forces = new ArrayList<LogIoObserver.ForceTarget>();
        var a = new NodeId("a");
        var b = new NodeId("b");
        var group = new GroupId("group");
        try (var fixture = new Fixture(root, 4, new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long elapsed) {
                forces.add(target);
            }
        })) {
            fixture.electAndCommitNoOp();
            forces.clear();
            var receipts = fixture.enqueueWrites(96);
            fixture.replica.step();
            var wire = fixture.sentAfterIndexTwo();
            assertEquals(3, wire.size());
            assertEquals(3, wire.stream().map(r -> r.requestId()).distinct().count());
            for (int i = 0; i < 3; i++) {
                var rpc = RaftPeerCodec.replication(wire.get(i).payload());
                assertEquals(1 + 32 * i, rpc.prevLogIndex());
                assertEquals(32, rpc.entries().size());
                assertEquals(1, rpc.leaderCommit());
            }
            if (mode == 0) {
                for (int i = 0; i < 3; i++) {
                    fixture.acknowledgeFromB(wire.get(i), 33 + 32 * i);
                }
            } else if (mode == 3) {
                fixture.acknowledgeFromB(wire.get(1), 1000);
            } else {
                fixture.acknowledgeFromB(wire.getLast(), 97);
                fixture.acknowledgeFromB(wire.getLast(), 97);
                fixture.acknowledgeFromB(wire.getFirst(), 33);
            }
            assertEquals(1, fixture.replica.progress(b).matchIndex());
            assertTrue(receipts.stream().noneMatch(CompletableFuture::isDone));
            assertTrue(forces.isEmpty());
            if (mode == 2) {
                var meta = ReplicaStorageDirectory.at(root, a, group).path().resolve("log.meta");
                Files.write(meta, new byte[] {1}, StandardOpenOption.APPEND);
                fixture.stepWithIo();
                assertFalse(fixture.replica.running());
                assertTrue(receipts.stream().allMatch(CompletableFuture::isCompletedExceptionally));
                assertEquals(1, new FileLogStorage(root, a, group).commitIndex());
                return;
            }
            fixture.stepWithIo();
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA), forces);
            assertEquals(97, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
            int qualified = mode == 3 ? 65 : 97;
            assertEquals(qualified, fixture.replica.progress(b).matchIndex());
            for (int i = 0; i < 96; i++) {
                assertEquals(i + 2, receipts.get(i).getNow(null).index());
            }
            fixture.stepWithIo();
            var recovered = new FileLogStorage(root, a, group);
            assertEquals(qualified, recovered.commitIndex());
            assertEquals(97, recovered.lastIndex());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void settleTwoPublications(int mode, @TempDir Path root) throws Exception {
        var forces = new ArrayList<LogIoObserver.ForceTarget>();
        try (var fixture = new Fixture(root, 4, new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long elapsed) {
                forces.add(target);
            }
        })) {
            fixture.electAndCommitNoOp();
            forces.clear();
            var writes = fixture.enqueueWrites(192);
            fixture.replica.step();
            var first = fixture.sentAfterIndexTwo();
            assertEquals(3, first.size());
            assertTrue(fixture.replica.step());
            assertTrue(writes.stream().noneMatch(CompletableFuture::isDone));
            assertEquals(3, fixture.sentAfterIndexTwo().size());
            if (mode == 1) {
                var stopped = fixture.replica.stopAndDrain().toCompletableFuture();
                assertFalse(stopped.isDone());
                fixture.executor.completeNext();
                stopped.get(2, java.util.concurrent.TimeUnit.SECONDS);
                assertTrue(writes.stream().allMatch(CompletableFuture::isCompletedExceptionally));
                assertEquals(97, fixture.log.lastIndex());
                assertEquals(1, fixture.log.commitIndex());
                return;
            }
            fixture.acknowledgeFromB(first.getLast(), 97);
            fixture.executor.completeNext();
            if (mode == 2) {
                fixture.executor.shutdown();
            }
            fixture.replica.step();
            if (mode == 2) {
                assertFalse(fixture.replica.running());
                assertTrue(writes.stream().allMatch(CompletableFuture::isCompletedExceptionally));
                assertEquals(97, fixture.log.lastIndex());
                assertEquals(1, fixture.log.commitIndex());
                return;
            }
            assertEquals(6, fixture.sentAfterIndexTwo().size());
            assertTrue(writes.subList(96, 192).stream().noneMatch(CompletableFuture::isDone));
            if (mode == 3) {
                fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getLast(), 193);
                var dir = ReplicaStorageDirectory.at(root, new NodeId("a"), new GroupId("group")).path();
                Files.write(dir.resolve("log.meta"), new byte[] {1}, StandardOpenOption.APPEND);
            }
            fixture.stepWithIo();
            if (mode == 3) {
                assertFalse(fixture.replica.running());
                assertTrue(writes.subList(96, 192).stream().allMatch(CompletableFuture::isCompletedExceptionally));
                var restored = new FileLogStorage(root, new NodeId("a"), new GroupId("group"));
                assertEquals(97, restored.lastIndex());
                assertEquals(1, restored.commitIndex());
                return;
            }
            assertEquals(193, fixture.log.lastIndex());
            assertEquals(97, fixture.log.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.DATA), forces);
            for (int i = 0; i < 192; i++) {
                assertEquals(2 + i, writes.get(i).getNow(null).index());
            }
        }
    }

    /**
     * The opt-in needs four configured credits and a complete third
     * range. Neither a partial suffix nor a two-slot owner can extend it.
     */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"4,95,true", "4,96,false", "2,96,true"})
    void retainPair(int slots, int count, boolean enabled, @TempDir Path root) throws Exception {
        System.setProperty("hyperraft.experimental.windowPublication", Boolean.toString(enabled));
        try (var fixture = new Fixture(root, slots, new LogIoObserver() {})) {
            fixture.electAndCommitNoOp();
            var writes = fixture.enqueueWrites(count);
            fixture.replica.step();
            assertEquals(2, fixture.sentAfterIndexTwo().size());
            fixture.stepWithIo();
            assertEquals(65, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(writes.subList(64, count).stream().noneMatch(CompletableFuture::isDone));
            var stopped = fixture.replica.stopAndDrain().toCompletableFuture();
            if (!stopped.isDone()) {
                fixture.executor.completeNext();
            }
            stopped.get(2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }
}
