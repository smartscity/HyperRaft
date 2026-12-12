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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Distinguishes retryable staging failures from authoritative storage failures. */
class ReplicaStorageFailureModeTest {
    @Test
    void ioCompletionWakesParkedOwnerWithoutRunningContinuationOnIoThread(@TempDir Path root)
            throws Exception {
        var node = new NodeId("node");
        var group = new GroupId("group");
        var storage = new ReplicaStorage(new FileElectionMetadataStorage(root, node, group),
                new FileLogStorage(root, node, group), () -> {}, new ElectionMetadata(0, null));
        var io = Executors.newSingleThreadExecutor();
        var owner = Executors.newSingleThreadExecutor();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var ownerThread = new java.util.concurrent.atomic.AtomicReference<Thread>();
        var callbackThread = new java.util.concurrent.atomic.AtomicReference<Thread>();
        try {
            storage.start(io);
            var work = owner.submit(() -> {
                ownerThread.set(Thread.currentThread());
                storage.submitCommit(1, () -> {
                    entered.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(error);
                    }
                }, () -> callbackThread.set(Thread.currentThread()), ignored -> {});
                while (!storage.complete()) {
                    java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.SECONDS.toNanos(5));
                }
            });
            org.junit.jupiter.api.Assertions.assertTrue(entered.await(5, TimeUnit.SECONDS));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (ownerThread.get().getState() != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) {
                Thread.sleep(1);
            }
            assertEquals(Thread.State.TIMED_WAITING, ownerThread.get().getState());
            org.junit.jupiter.api.Assertions.assertNull(callbackThread.get());
            release.countDown();
            work.get(2, TimeUnit.SECONDS);
            assertEquals(ownerThread.get(), callbackThread.get());
        } finally {
            release.countDown();
            owner.shutdownNow();
            owner.awaitTermination(5, TimeUnit.SECONDS);
            storage.stop(new IllegalStateException("test stopped"));
            io.shutdownNow();
        }
    }

    @Test
    void failedOwnerPublicationTerminatesTransferredReceipts(@TempDir Path root) throws Exception {
        var node = new NodeId("node");
        var group = new GroupId("group");
        var failure = new IllegalStateException("publication failed");
        var storage = new ReplicaStorage(new FileElectionMetadataStorage(root, node, group),
                new FileLogStorage(root, node, group), () -> {
                    throw failure;
                }, new ElectionMetadata(0, null));
        var completed = new AtomicInteger();
        var rejected = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        try (var worker = Executors.newSingleThreadExecutor()) {
            storage.start(worker);
            storage.submitAppend(null, () -> {}, completed::incrementAndGet, rejected::set);
            storage.pendingCompletion().get(5, TimeUnit.SECONDS);
            assertEquals(failure, assertThrows(IllegalStateException.class, storage::complete));
            assertEquals(0, completed.get());
            assertEquals(failure, rejected.get());
        }
    }

    @Test
    void failedCommitAllowsOnlyMemoryProgressAndNeverInvokesApply(@TempDir Path root) throws Exception {
        var node = new NodeId("node");
        var group = new GroupId("group");
        ReplicaStorage storage = new ReplicaStorage(new FileElectionMetadataStorage(root, node, group),
                new FileLogStorage(root, node, group), () -> {}, new ElectionMetadata(0, null));
        var worker = Executors.newSingleThreadExecutor();
        var applied = new AtomicInteger();
        var failed = new AtomicInteger();
        try {
            storage.start(worker);
            storage.submitCommit(1, () -> { throw new IllegalStateException("commit force failed"); },
                    applied::incrementAndGet, ignored -> failed.incrementAndGet());
            org.junit.jupiter.api.Assertions.assertTrue(storage.permitsMemoryReplication());
            assertThrows(IllegalStateException.class,
                    () -> storage.submitAppend(null, () -> {}, () -> {}, ignored -> {}));
            assertThrows(ExecutionException.class, () -> storage.pendingCompletion().get(5, TimeUnit.SECONDS));
            assertThrows(CompletionException.class, storage::complete);
            assertEquals(0, applied.get());
            assertEquals(1, failed.get());
            org.junit.jupiter.api.Assertions.assertFalse(storage.permitsMemoryReplication());
            storage.submit(() -> {}, () -> {}, ignored -> {});
            org.junit.jupiter.api.Assertions.assertFalse(storage.permitsMemoryReplication(),
                    "unclassified/destructive operations remain full barriers");
            storage.pendingCompletion().get(5, TimeUnit.SECONDS);
            storage.complete();
        } finally {
            storage.stop(new IllegalStateException("test stopped"));
            worker.shutdownNow();
        }
    }

    @Test
    void secondStorageOperationIsRejectedWhileTheSharedWorkerOwnsOne(@TempDir Path root)
            throws Exception {
        ReplicaStorage storage = new ReplicaStorage(
                new FileElectionMetadataStorage(root, new NodeId("node"), new GroupId("group")),
                new FileLogStorage(root, new NodeId("node"), new GroupId("group")),
                () -> {}, new ElectionMetadata(0, null));
        var worker = Executors.newSingleThreadExecutor();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            storage.start(worker);
            storage.submit(() -> {
                entered.countDown();
                try {
                    release.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }, () -> {}, ignored -> {});
            entered.await(5, TimeUnit.SECONDS);
            assertThrows(IllegalStateException.class,
                    () -> storage.submit(() -> {}, () -> {}, ignored -> {}));
            release.countDown();
            storage.pendingCompletion().get(5, TimeUnit.SECONDS);
            storage.complete();
            storage.submit(() -> {}, () -> {}, ignored -> {});
            storage.pendingCompletion().get(5, TimeUnit.SECONDS);
            storage.complete();
        } finally {
            release.countDown();
            storage.stop(new IllegalStateException("test stopped"));
            worker.shutdownNow();
        }
    }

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
