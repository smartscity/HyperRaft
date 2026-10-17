package io.hyperraft.runtime.snapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.snapshot.FileSnapshotStorage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies per-Group capture admission and the durable-before-compaction boundary. */
class SnapshotServiceTest {
    @Test
    void concurrentCaptureIsRejectedAndPrefixWaitsForDurableImage(@TempDir Path root)
            throws Exception {
        GroupId group = new GroupId("snapshot-group");
        NodeId node = new NodeId("snapshot-node");
        FileLogStorage log = new FileLogStorage(root, node, group);
        log.append(new LogEntry(1, 1, new byte[] {1}));
        log.commit(1);
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        SnapshotStateMachine machine = new WaitingImageMachine(writing, release);
        ApplyCoordinator apply = new ApplyCoordinator(
                Map.of(group, log), Map.of(group, entry -> {}), 1);
        apply.restore(group, 1);
        SnapshotService service = new SnapshotService(apply, Map.of(group, machine),
                Map.of(group, new FileSnapshotStorage(root, node, group)), Map.of(group, log));
        var stateWorker = Executors.newSingleThreadExecutor();
        var snapshotWorker = Executors.newSingleThreadExecutor();
        try {
            apply.start(stateWorker);
            service.start(snapshotWorker);
            var first = service.capture(group);
            assertTrue(writing.await(5, TimeUnit.SECONDS));
            assertEquals(0, log.boundaryIndex());
            assertThrows(ExecutionException.class,
                    () -> service.capture(group).get(5, TimeUnit.SECONDS));
            release.countDown();
            assertEquals(1, first.get(5, TimeUnit.SECONDS).snapshot().lastIncludedIndex());
            assertEquals(1, log.boundaryIndex());
        } finally {
            release.countDown();
            service.close();
            apply.close();
            snapshotWorker.shutdownNow();
            stateWorker.shutdownNow();
        }
    }

    private record WaitingImageMachine(CountDownLatch writing, CountDownLatch release)
            implements SnapshotStateMachine {
        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <R> R query(Query<R> query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SnapshotImage capture() {
            return destination -> {
                writing.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IOException("test Snapshot writer timed out");
                    }
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IOException("test Snapshot writer interrupted", failure);
                }
                destination.write(1);
            };
        }

        @Override
        public SnapshotImage readSnapshot(InputStream source) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void restore(SnapshotImage image) {
            throw new UnsupportedOperationException();
        }
    }
}
