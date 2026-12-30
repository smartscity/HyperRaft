package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.replica.ReplicaElectionPersistenceTest.Fixture;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogIoObserver;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * Holds the actual file worker while the dispatcher receives two correlated
 * RPCs. A local receipt is not proof of a committed application result.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class CommitCreditIntegrationTest {
    private final Map<String, String> saved = new HashMap<>();

    @TempDir
    Path root;

    @BeforeEach
    void configure() {
        for (var feature : List.of("orderedWrites", "writePipeline", "journalV2", "adaptiveAck",
                "pacedOffers", "coordinatedWrites", "creditWindow")) {
            String key = "hyperraft.experimental." + feature;
            saved.put(key, System.setProperty(key, "true"));
        }
    }

    @AfterEach
    void restore() {
        saved.forEach((key, value) -> {
            if (value == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, value);
            }
        });
    }

    @Test
    void secondFlightNeverCommitsItsOwnCarrier() throws Exception {
        try (var fixture = new Fixture(root, 2, LogIoObserver.DISABLED)) {
            fixture.electAndCommitNoOp();
            var writes = fixture.enqueueWrites(128);
            fixture.replica.step();
            var wire = fixture.sentAfterIndexTwo();
            assertEquals(2, wire.size());
            fixture.acknowledgeFromB(wire.getFirst(), 33);
            assertEquals(1, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(writes.stream().noneMatch(CompletableFuture::isDone));
            fixture.acknowledgeFromB(wire.getLast(), 65);
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(1, fixture.log.commitIndex());
            assertEquals(65, fixture.log.lastIndex());
            assertTrue(writes.subList(64, 128).stream().noneMatch(CompletableFuture::isDone));
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(65, fixture.log.commitIndex());
            assertEquals(129, fixture.log.lastIndex());
            assertTrue(writes.stream().allMatch(CompletableFuture::isDone));
            var reopened = new FileLogStorage(root, new NodeId("a"), new GroupId("group"));
            assertEquals(65, reopened.commitIndex());
            assertEquals(fixture.log.entries(1, 129), reopened.entries(1, 129));
        }
    }

    @Test
    void absentSecondAckRechecksOnlyConfirmedPrefix() throws Exception {
        try (var fixture = new Fixture(root, 2, LogIoObserver.DISABLED)) {
            fixture.electAndCommitNoOp();
            fixture.enqueueWrites(128);
            fixture.replica.step();
            var first = fixture.sentAfterIndexTwo().getFirst();
            fixture.acknowledgeFromB(first, 33);
            fixture.executor.completeNext();
            fixture.replica.step();
            assertEquals(1, fixture.log.commitIndex());
            Thread.sleep(15);
            for (int i = 0; i < 4; i++) {
                fixture.stepWithIo();
            }
            assertEquals(33, fixture.log.commitIndex());
            fixture.acknowledgeFromB(first, 65);
            assertEquals(33, fixture.log.commitIndex());
            assertEquals(33, fixture.replica.progress(new NodeId("b")).matchIndex());
        }
    }

    @Test
    void stopSettlesEveryReservedOrInFlightReceipt() throws Exception {
        try (var fixture = new Fixture(root, 2, LogIoObserver.DISABLED)) {
            fixture.electAndCommitNoOp();
            var writes = fixture.enqueueWrites(128);
            fixture.replica.step();
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getFirst(), 33);
            fixture.replica.stop();
            fixture.executor.completeNext();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            assertTrue(writes.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertEquals(1, fixture.log.commitIndex());
        }
    }
}
