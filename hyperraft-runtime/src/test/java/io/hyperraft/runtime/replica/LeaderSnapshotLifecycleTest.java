package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.snapshot.FileSnapshotStorage;
import io.hyperraft.storage.snapshot.IncomingSnapshot;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotReader;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks pinned reader ownership across storage completion, shutdown and term changes.
 */
class LeaderSnapshotLifecycleTest {
    private static final GroupId GROUP = new GroupId("leader-snapshot");
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");

    @Test
    void failedPublicationSignalsRetryAndTheSessionOwnsItsDeadline(@TempDir Path root) throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.flow.send(B, System.nanoTime());
            fixture.io.completeNext();
            fixture.storage.complete();
            fixture.io.completeNext();
            fixture.storage.complete();
            assertEquals(1, fixture.sent.size());
            long now = System.nanoTime();
            assertTrue(fixture.flow.nextDeadlineNanos(now) > now);
            fixture.sendCompletion.completeExceptionally(new IllegalStateException("publication failed"));
            assertEquals(1, fixture.wakeups.get());
            long retryAt = fixture.flow.nextDeadlineNanos(now);
            assertTrue(retryAt > now, "publication failure must not create an immediately due retry");
            fixture.sendCompletion = new CompletableFuture<>();
            fixture.flow.send(B, now);
            assertEquals(1, fixture.sent.size(), "completion readiness cannot bypass retry eligibility");
            fixture.flow.send(B, retryAt);
            assertEquals(2, fixture.sent.size());
            assertTrue(fixture.flow.nextDeadlineNanos(retryAt) > retryAt);
        }
    }

    @Test
    void shutdownBeforeSelectionClosesTheLateReader(@TempDir Path root) throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.flow.send(B, System.nanoTime());
            var stopped = fixture.stop();
            assertFalse(stopped.isDone());
            fixture.io.completeNext();
            stopped.get(5, TimeUnit.SECONDS);
            assertEquals(1, fixture.store.opens);
            assertEquals(1, fixture.store.closes);
            assertTrue(fixture.sent.isEmpty());
        }
    }

    @Test
    void shutdownAfterSelectionBeforeCallbackClosesReaderOnce(@TempDir Path root) throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.flow.send(B, System.nanoTime());
            fixture.io.completeNext();
            fixture.stop().get(5, TimeUnit.SECONDS);
            assertEquals(1, fixture.store.closes);
            assertEquals(0, fixture.store.reads);
            assertTrue(fixture.sent.isEmpty());
        }
    }

    @Test
    void shutdownWaitsForAcceptedReadAndSuppressesItsSend(@TempDir Path root) throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.flow.send(B, System.nanoTime());
            fixture.io.completeNext();
            fixture.storage.complete();
            var stopped = fixture.stop();
            assertFalse(stopped.isDone());
            assertEquals(0, fixture.store.closes);
            fixture.io.completeNext();
            stopped.get(5, TimeUnit.SECONDS);
            assertEquals(1, fixture.store.reads);
            assertEquals(1, fixture.store.closes);
            assertTrue(fixture.sent.isEmpty());
        }
    }

    @Test
    void higherTermRetiresReaderAndIgnoresOldTerminalAck(@TempDir Path root) throws Exception {
        try (Fixture fixture = new Fixture(root)) {
            fixture.flow.send(B, System.nanoTime());
            fixture.io.completeNext();
            fixture.storage.complete();
            fixture.io.completeNext();
            fixture.storage.complete();
            var chunk = fixture.sent.getFirst();
            assertTrue(fixture.election.advanceTerm(2));
            fixture.flow.stop();
            var result = new InstallSnapshotResult(1,
                    fixture.store.latest().orElseThrow().snapshot().snapshotId(),
                    1, 1, InstallSnapshotResult.Status.INSTALLED);
            assertEquals(0, fixture.flow.acknowledge(new PeerRequest<>(B, chunk.requestId(), result), 2));
            assertFalse(fixture.flow.transferring(B));
            assertEquals(1, fixture.store.closes);
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final ManualIo io = new ManualIo();
        private final List<PeerMessage> sent = new ArrayList<>();
        private final ReplicaStorage storage;
        private final ReplicaElection election;
        private final ReaderStore store;
        private final LeaderSnapshotFlow flow;
        private final java.util.concurrent.atomic.AtomicInteger wakeups = new java.util.concurrent.atomic.AtomicInteger();
        private CompletableFuture<Void> sendCompletion = new CompletableFuture<>();

        private Fixture(Path root) {
            var bootstrap = GroupMembership.bootstrap(new GroupMembershipConfig(Set.of(A), Set.of(B)));
            var log = new FileLogStorage(root, A, GROUP);
            log.append(new LogEntry(1, 1, new byte[] {7}));
            log.commit(1);
            log.compactPrefix(1, 1);
            var membership = new MembershipLog(log, bootstrap, 1);
            var timing = new ElectionConfig(Duration.ofHours(1), Duration.ofHours(2), Duration.ofSeconds(1));
            election = new ReplicaElection(A, membership::current, timing);
            election.beginPreVote();
            assertTrue(election.beginFormalElection());
            election.votePersisted();
            assertTrue(election.becomeLeader());
            storage = new ReplicaStorage(new FileElectionMetadataStorage(root, A, GROUP),
                    log, () -> {}, new ElectionMetadata(1, A));
            storage.start(io);
            store = new ReaderStore(new FileSnapshotStorage(root, A, GROUP));
            store.save(1, 1, out -> out.write(7), bootstrap);
            var topology = new ReplicaTopology(new ClusterId("cluster"), GROUP, A, bootstrap,
                    Map.of(A, new Endpoint("localhost", 9021), B, new Endpoint("localhost", 9022)));
            var transport = new PeerTransport() {
                @Override
                public void start(PeerInbound inbound, Executor executor) {}

                @Override
                public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
                    sent.add(message);
                    return sendCompletion;
                }

                @Override
                public void close() {}
            };
            flow = new LeaderSnapshotFlow(election, storage,
                    new ReplicaPeerChannel(topology, transport, membership), store, timing, wakeups::incrementAndGet);
        }

        private CompletableFuture<Void> stop() {
            var drain = flow.stop(storage.pendingCompletion()).toCompletableFuture();
            storage.stop(new IllegalStateException("test shutdown"));
            return drain;
        }

        @Override
        public void close() throws Exception {
            var stopped = stop();
            if (io.pending != null) {
                io.completeNext();
            }
            stopped.get(5, TimeUnit.SECONDS);
            io.shutdown();
        }
    }

    private static final class ReaderStore implements SnapshotStorage {
        private final FileSnapshotStorage delegate;
        private int opens;
        private int closes;
        private int reads;

        private ReaderStore(FileSnapshotStorage delegate) {
            this.delegate = delegate;
        }

        @Override
        public Optional<SnapshotDescriptor> latest() {
            return delegate.latest();
        }

        @Override
        public SnapshotDescriptor save(long index, long term, SnapshotImage image, GroupMembership membership) {
            return delegate.save(index, term, image, membership);
        }

        @Override
        public IncomingSnapshot beginInstall(SnapshotDescriptor descriptor) {
            return delegate.beginInstall(descriptor);
        }

        @Override
        public SnapshotReader open(SnapshotDescriptor descriptor) {
            SnapshotReader reader = delegate.open(descriptor);
            opens++;
            return new SnapshotReader() {
                private boolean closed;

                @Override
                public SnapshotDescriptor descriptor() {
                    return reader.descriptor();
                }

                @Override
                public InputStream stream() throws IOException {
                    return reader.stream();
                }

                @Override
                public byte[] readChunk(long offset, int maximum) throws IOException {
                    assertFalse(closed, "shutdown must not close a reader owned by accepted I/O");
                    reads++;
                    return reader.readChunk(offset, maximum);
                }

                @Override
                public void close() throws IOException {
                    assertFalse(closed, "reader must be released exactly once");
                    closed = true;
                    closes++;
                    reader.close();
                }
            };
        }
    }

    private static final class ManualIo extends AbstractExecutorService {
        private Runnable pending;
        private boolean stopped;

        @Override
        public void execute(Runnable command) {
            if (stopped || pending != null) {
                throw new RejectedExecutionException();
            }
            pending = command;
        }

        private void completeNext() {
            Runnable work = pending;
            pending = null;
            work.run();
        }

        @Override
        public void shutdown() {
            stopped = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            shutdown();
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return stopped;
        }

        @Override
        public boolean isTerminated() {
            return stopped && pending == null;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return isTerminated();
        }
    }
}
