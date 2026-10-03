package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Distinguishes retryable staging failures from authoritative storage failures. */
class ReplicaStorageFailureModeTest {
    @Test
    void temporaryReceiveFailureDoesNotPoisonNextDurableOperation(@TempDir Path root)
            throws Exception {
        NodeId node = new NodeId("node");
        GroupId group = new GroupId("group");
        ReplicaStorage storage = new ReplicaStorage(
                new FileElectionMetadataStorage(root, node, group),
                new FileLogStorage(root, node, group), () -> {},
                new ElectionMetadata(0, null));
        var worker = Executors.newSingleThreadExecutor();
        AtomicInteger failures = new AtomicInteger();
        AtomicInteger successes = new AtomicInteger();
        try {
            storage.start(worker);
            storage.submitRecoverable(
                    () -> { throw new IllegalStateException("temporary download failed"); },
                    successes::incrementAndGet, ignored -> failures.incrementAndGet());
            assertThrows(ExecutionException.class,
                    () -> storage.pendingCompletion().get(5, TimeUnit.SECONDS));
            assertDoesNotThrow(storage::complete);
            assertEquals(1, failures.get());
            assertEquals(0, successes.get());

            storage.submit(() -> {}, successes::incrementAndGet,
                    ignored -> failures.incrementAndGet());
            storage.pendingCompletion().get(5, TimeUnit.SECONDS);
            assertDoesNotThrow(storage::complete);
            assertEquals(1, successes.get());
            assertEquals(1, failures.get());

            storage.submit(() -> { throw new IllegalStateException("durable log failed"); },
                    successes::incrementAndGet, ignored -> failures.incrementAndGet());
            assertThrows(ExecutionException.class,
                    () -> storage.pendingCompletion().get(5, TimeUnit.SECONDS));
            assertThrows(CompletionException.class, storage::complete);
            assertEquals(2, failures.get());
        } finally {
            storage.stop(new IllegalStateException("test stopped"));
            worker.shutdownNow();
        }
    }
}
