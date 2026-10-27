package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * A delayed operation and a failed operation share workers with durable cold work.
 */
@Timeout(15)
class MultiGroupStorageIsolationTest {
    @Test
    void slowAndFailedGroupsDoNotStrandColdDurableWorkWhenAWorkerRemains(@TempDir Path root)
            throws Exception {
        NodeId node = new NodeId("node");
        var slow = owner(root, node, new GroupId("slow"));
        var failed = owner(root, node, new GroupId("failed"));
        GroupId coldId = new GroupId("cold");
        var cold = owner(root, node, coldId);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger failures = new AtomicInteger();
        AtomicInteger completed = new AtomicInteger();
        try (var workers = Executors.newFixedThreadPool(2)) {
            slow.start(workers);
            failed.start(workers);
            cold.start(workers);
            try {
                slow.submit(() -> {
                    entered.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test latch");
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(error);
                    }
                    slow.log().append(new LogEntry(1, 1, new byte[] {1}));
                }, () -> {}, error -> fail(error));
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                failed.submit(() -> { throw new IllegalStateException("injected durable operation failure"); },
                        () -> fail("failed operation cannot complete successfully"), error -> failures.incrementAndGet());
                cold.submit(() -> {
                    cold.log().append(List.of(new LogEntry(1, 1, new byte[] {2}),
                            new LogEntry(2, 1, new byte[] {3})));
                    cold.log().commit(2);
                }, completed::incrementAndGet, error -> fail(error));
                cold.pendingCompletion().get(5, TimeUnit.SECONDS);
                assertTrue(cold.complete());
                assertEquals(1, completed.get());
                assertTrue(slow.busy());
                assertFalse(slow.pendingCompletion().isDone());
                assertThrows(ExecutionException.class, () -> failed.pendingCompletion().get(5, TimeUnit.SECONDS));
                assertThrows(CompletionException.class, failed::complete);
                assertEquals(1, failures.get());
                var recovered = new FileLogStorage(root, node, coldId);
                assertEquals(2, recovered.commitIndex());
                assertArrayEquals(new byte[] {3}, recovered.entry(2).orElseThrow().payload());
                release.countDown();
                slow.pendingCompletion().get(5, TimeUnit.SECONDS);
                assertTrue(slow.complete());
                assertEquals(1, slow.log().lastIndex());
            } finally {
                release.countDown();
                for (var owner : List.of(slow, failed, cold)) {
                    owner.stop(new IllegalStateException("test closed"));
                }
            }
        }
    }

    private static ReplicaStorage owner(Path root, NodeId node, GroupId group) {
        return new ReplicaStorage(new FileElectionMetadataStorage(root, node, group),
                new FileLogStorage(root, node, group), () -> {}, new ElectionMetadata(0, null));
    }
}
