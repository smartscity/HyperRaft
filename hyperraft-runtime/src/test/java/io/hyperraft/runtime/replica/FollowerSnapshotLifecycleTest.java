package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.core.protocol.InstallSnapshotChunk;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.snapshot.Snapshot;
import io.hyperraft.core.identity.SnapshotId;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.peer.SnapshotPeerCodec;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.ConfigurationCodec;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.snapshot.FileSnapshotStorage;
import io.hyperraft.storage.snapshot.IncomingSnapshot;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotReader;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Drives real Replica dispatch, file publication and State work at controlled I/O boundaries.
 */
class FollowerSnapshotLifecycleTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final GroupId GROUP = new GroupId("snapshot-lifecycle");
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final byte[] PAYLOAD = {7, 9};
    private static final GroupMembership BOOTSTRAP = GroupMembership.bootstrap(
            GroupMembershipConfig.voters(Set.of(A, B, C)));
    private static final GroupMembership JOINT = new GroupMembership(new JointMembership(
            ((StableMembership) BOOTSTRAP.configuration()).members(),
            GroupMembershipConfig.voters(Set.of(B, C))), 1);

    @Test
    void stateFreezeAndRestoreCompletionMakeTheReplicaReadyWithoutPolling(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root, false);
                var dispatcher = new ReplicaDispatcher(List.of(fixture.replica))) {
            var wakeups = new java.util.concurrent.atomic.AtomicInteger();
            dispatcher.open(wakeups::incrementAndGet);
            CountDownLatch stateEntered = new CountDownLatch(1);
            CountDownLatch freezeRelease = new CountDownLatch(1);
            fixture.releases.add(freezeRelease);
            fixture.apply.query(GROUP, () -> {
                stateEntered.countDown();
                try {
                    freezeRelease.await();
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                }
                return true;
            }, Long.MAX_VALUE);
            assertTrue(stateEntered.await(2, TimeUnit.SECONDS));
            var restoreRelease = new CountDownLatch(1);
            fixture.machine.restoreRelease = restoreRelease;
            fixture.releases.add(restoreRelease);
            var chunk = new InstallSnapshotChunk(1, B, fixture.descriptor.snapshot(), PAYLOAD.length,
                    0, PAYLOAD, true, fixture.descriptor.membership());
            fixture.replica.onPeerMessage(new PeerMessage(MessageType.INSTALL_SNAPSHOT, 11,
                    CLUSTER, GROUP, B, SnapshotPeerCodec.encode(chunk)));
            dispatcher.doWork(16, Long.MAX_VALUE);
            fixture.io.completeNext();
            dispatcher.doWork(16, Long.MAX_VALUE);
            int beforeFreeze = wakeups.get();
            freezeRelease.countDown();
            awaitReadyCount(wakeups, beforeFreeze);
            long now = System.nanoTime();
            assertEquals(now, dispatcher.nextDeadlineNanos(now));
            dispatcher.doWork(16, Long.MAX_VALUE);
            assertNotNull(fixture.io.pending, "freeze completion schedules image preparation");
            fixture.io.completeNext();
            dispatcher.doWork(16, Long.MAX_VALUE);
            assertTrue(fixture.machine.restoreEntered.await(2, TimeUnit.SECONDS));
            int beforeRestore = wakeups.get();
            restoreRelease.countDown();
            awaitReadyCount(wakeups, beforeRestore);
            dispatcher.doWork(16, Long.MAX_VALUE);
            assertNotNull(fixture.io.pending, "restore completion schedules cleanup");
            fixture.io.completeNext();
            dispatcher.doWork(16, Long.MAX_VALUE);
            assertTrue(fixture.results().stream().anyMatch(result ->
                    result.status() == InstallSnapshotResult.Status.INSTALLED));
        }
    }

    private static void awaitReadyCount(java.util.concurrent.atomic.AtomicInteger count, int previous)
            throws Exception {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (count.get() == previous && System.nanoTime() < limit) {
            Thread.sleep(1);
        }
        assertTrue(count.get() > previous, "State completion must publish readiness itself");
    }

    @Test
    void shutdownBeforePreparationRunsClosesTheLateImage(@TempDir Path root) throws Exception {
        try (Fixture fixture = new Fixture(root, false)) {
            fixture.prepareQueued();
            var stopped = fixture.replica.stopAndDrain().toCompletableFuture();
            assertFalse(stopped.isDone());
            fixture.io.completeNext();
            stopped.get(5, TimeUnit.SECONDS);
            assertEquals(1, fixture.machine.prepared.size());
            assertEquals(1, fixture.machine.prepared.getFirst().closes);
            assertEquals(0, fixture.machine.restores);
            assertTrue(fixture.results().isEmpty(), "shutdown cannot send a terminal ACK");
        }
    }

    @Test
    void shutdownAfterPreparationButBeforeOwnerCallbackClosesExactlyOnce(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root, false)) {
            fixture.prepareQueued();
            fixture.io.completeNext();
            fixture.replica.stopAndDrain().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(1, fixture.machine.prepared.getFirst().closes);
            assertEquals(0, fixture.machine.restores);
            assertTrue(fixture.results().isEmpty());
        }
    }

    @Test
    void preparationFailureAfterReadingClosesImageAndFailsReplica(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root, false)) {
            fixture.prepareQueued();
            fixture.store.failReaderClose = true;
            fixture.io.completeNext();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            fixture.replica.stopAndDrain().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(1, fixture.machine.prepared.getFirst().closes);
            assertEquals(0, fixture.machine.restores);
            assertTrue(fixture.results().isEmpty());
        }
        try (Fixture recovered = new Fixture(root, false)) {
            assertEquals(2, recovered.apply.view(GROUP).appliedIndex());
            assertEquals(BOOTSTRAP, recovered.replica.queryMembership());
        }
    }

    @Test
    void shutdownDuringCancellationDrainsCleanupExactlyOnce(@TempDir Path root) throws Exception {
        try (Fixture fixture = new Fixture(root, false)) {
            fixture.chunk(1, 0, new byte[] {7});
            fixture.driveIo();
            fixture.vote(2);
            fixture.io.completeNext();
            fixture.replica.step(); // Publish the durable higher term.
            fixture.replica.step(); // Queue cancellation cleanup.
            assertNotNull(fixture.io.pending);
            var stopped = fixture.replica.stopAndDrain().toCompletableFuture();
            assertFalse(stopped.isDone());
            assertEquals(0, fixture.store.receiversClosed);
            fixture.io.completeNext();
            stopped.get(5, TimeUnit.SECONDS);
            assertEquals(1, fixture.store.receiversClosed);
            assertEquals(0, fixture.store.offWorkerCloses);
            assertTrue(fixture.store.latest().isEmpty());
        }
    }

    @Test
    void rejectedCancellationFailsReplicaAndStillReleasesReceiver(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root, false)) {
            fixture.chunk(1, 0, new byte[] {7});
            fixture.driveIo();
            fixture.vote(2);
            fixture.io.completeNext();
            // Reject cleanup before the completion turn can continue into snapshotTick.
            fixture.io.shutdown();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            fixture.replica.stopAndDrain().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(1, fixture.store.receiversClosed);
            assertFalse(fixture.replica.snapshotInstalling());
            assertTrue(fixture.store.latest().isEmpty());
        }
    }

    @Test
    void higherTermReplacementClosesTemporaryReceiverOnStorageWorker(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root, false)) {
            fixture.chunk(1, 0, new byte[] {7});
            fixture.driveIo();
            assertEquals(InstallSnapshotResult.Status.CONTINUE, fixture.results().getLast().status());
            fixture.chunk(2, 0, new byte[] {7});
            fixture.driveIo(); // Persist higher term, replace old receiver, accept first new chunk.
            assertEquals(0, fixture.store.offWorkerCloses);
            assertEquals(1, fixture.store.receiversClosed);
            assertTrue(fixture.replica.snapshotInstalling());
            assertEquals(2, fixture.replica.view().currentTerm());
        }
    }

    @Test
    void higherTermVoteCancelsPartialTransferWithoutAnotherSnapshot(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root, false)) {
            fixture.chunk(1, 0, new byte[] {7});
            fixture.driveIo();
            fixture.vote(2);
            fixture.driveIo();
            assertFalse(fixture.replica.snapshotInstalling());
            assertEquals(1, fixture.store.receiversClosed);
            assertEquals(0, fixture.store.offWorkerCloses);
            assertTrue(fixture.store.latest().isEmpty());
            fixture.chunk(1, 1, new byte[] {9});
            fixture.driveIo();
            assertEquals(InstallSnapshotResult.Status.REJECTED, fixture.results().getLast().status());
            assertEquals(0, fixture.log.boundaryIndex());
        }
    }

    @Test
    void failedStagingAndSuccessfulActivationReleaseOnStorageWorker(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root, false)) {
            fixture.chunk(1, 0, new byte[] {7, 8}); // Valid length, wrong digest.
            fixture.driveIo();
            assertEquals(InstallSnapshotResult.Status.RETRY, fixture.results().getLast().status());
            assertEquals(0, fixture.store.offWorkerCloses);
            assertFalse(fixture.replica.snapshotInstalling());
            fixture.chunk(1, 0, PAYLOAD);
            fixture.until(() -> !fixture.replica.snapshotInstalling());
            assertEquals(InstallSnapshotResult.Status.INSTALLED, fixture.results().getLast().status());
            assertEquals(0, fixture.store.offWorkerCloses);
            assertEquals(1, fixture.machine.prepared.getFirst().closes);
            assertTrue(fixture.machine.prepared.getFirst().closedOnWorker);
            assertEquals(2, fixture.apply.view(GROUP).appliedIndex());
        }
    }

    @Test
    void publishedActivationSurvivesHigherTermsDuringFreezeAndRestore(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root, true)) {
            var releaseFreeze = new CountDownLatch(1);
            fixture.releases.add(releaseFreeze);
            var enteredFreeze = new CountDownLatch(1);
            fixture.apply.query(GROUP, () -> {
                enteredFreeze.countDown();
                await(releaseFreeze);
                return null;
            }, System.nanoTime() + TimeUnit.SECONDS.toNanos(20));
            assertTrue(enteredFreeze.await(5, TimeUnit.SECONDS));
            fixture.machine.restoreRelease = new CountDownLatch(1);
            fixture.releases.add(fixture.machine.restoreRelease);
            fixture.chunk(1, 0, PAYLOAD);
            fixture.driveIo();
            assertEquals(JOINT, fixture.store.latest().orElseThrow().membership());
            fixture.vote(2);
            fixture.driveIo();
            assertTrue(fixture.replica.snapshotInstalling());
            assertEquals(0, fixture.log.boundaryIndex());
            releaseFreeze.countDown();
            fixture.until(() -> fixture.machine.restoreEntered.getCount() == 0);
            assertEquals(2, fixture.log.boundaryIndex());
            assertEquals(3, fixture.replica.queryMembership().configurationLogIndex());
            assertInstanceOf(StableMembership.class, fixture.replica.queryMembership().configuration());
            fixture.vote(3);
            fixture.driveIo();
            assertEquals(0, fixture.machine.prepared.getFirst().closes);
            assertTrue(fixture.results().isEmpty());
            fixture.machine.restoreRelease.countDown();
            fixture.until(() -> !fixture.replica.snapshotInstalling());
            var result = fixture.results().getLast();
            assertEquals(InstallSnapshotResult.Status.INSTALLED, result.status());
            assertEquals(3, result.term());
            assertEquals(2, fixture.apply.view(GROUP).appliedIndex());
            assertEquals(ApplyStatus.RUNNING, fixture.apply.view(GROUP).status());
            assertEquals(1, fixture.machine.prepared.getFirst().closes);
        }
    }

    @Test
    void shutdownDuringRestoreWaitsBeforeClosingTheImage(@TempDir Path root) throws Exception {
        try (Fixture fixture = new Fixture(root, false)) {
            fixture.machine.restoreRelease = new CountDownLatch(1);
            fixture.releases.add(fixture.machine.restoreRelease);
            fixture.chunk(1, 0, PAYLOAD);
            fixture.until(() -> fixture.machine.restoreEntered.getCount() == 0);
            var stopped = fixture.replica.stopAndDrain().toCompletableFuture();
            assertFalse(stopped.isDone());
            assertEquals(0, fixture.machine.prepared.getFirst().closes);
            fixture.machine.restoreRelease.countDown();
            stopped.get(5, TimeUnit.SECONDS);
            assertEquals(1, fixture.machine.prepared.getFirst().closes);
            assertTrue(fixture.results().isEmpty());
        }
    }

    @Test
    void shutdownWhilePublishingRecoversJointAndRetainedStableSuffix(@TempDir Path root)
            throws Exception {
        try (Fixture fixture = new Fixture(root, true)) {
            fixture.chunk(1, 0, PAYLOAD);
            var stopped = fixture.replica.stopAndDrain().toCompletableFuture();
            assertFalse(stopped.isDone());
            fixture.io.completeNext();
            stopped.get(5, TimeUnit.SECONDS);
            assertEquals(0, fixture.log.boundaryIndex());
            assertEquals(JOINT, fixture.store.latest().orElseThrow().membership());
            assertEquals(0, fixture.machine.restores);
            assertTrue(fixture.results().isEmpty());
        }
        try (Fixture recovered = new Fixture(root, false)) {
            assertEquals(2, recovered.log.boundaryIndex());
            assertEquals(2, recovered.log.commitIndex());
            assertEquals(2, recovered.apply.view(GROUP).appliedIndex());
            assertEquals(1, recovered.machine.restores);
            assertEquals(3, recovered.replica.queryMembership().configurationLogIndex());
            assertInstanceOf(StableMembership.class, recovered.replica.queryMembership().configuration());
        }
        var log = new FileLogStorage(root, A, GROUP);
        log.truncateSuffix(2);
        assertEquals(JOINT, MembershipLog.recover(log,
                new FileSnapshotStorage(root, A, GROUP), BOOTSTRAP).current());
        try (Fixture recovered = new Fixture(root, false)) {
            assertEquals(JOINT, recovered.replica.queryMembership());
            assertFalse(recovered.replica.queryMembership().hasQuorum(Set.of(A, B)));
            assertTrue(recovered.replica.queryMembership().hasQuorum(Set.of(B, C)));
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS), "controlled State work timed out");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final ManualIo io = new ManualIo();
        private final FileLogStorage log;
        private final TrackingStore store;
        private final Machine machine = new Machine(io);
        private final List<CountDownLatch> releases = new ArrayList<>();
        private final List<PeerMessage> sent = new ArrayList<>();
        private final ExecutorService state = Executors.newSingleThreadExecutor();
        private final ApplyCoordinator apply;
        private final ReplicaRuntime replica;
        private final SnapshotDescriptor descriptor;

        private Fixture(Path root, boolean retainedJoint) throws Exception {
            log = new FileLogStorage(root, A, GROUP);
            var metadata = new FileElectionMetadataStorage(root, A, GROUP);
            if (metadata.load().currentTerm() == 0) {
                metadata.save(new ElectionMetadata(1, null));
            }
            if (retainedJoint) {
                var codec = new ConfigurationCodec();
                log.append(new LogEntry(1, 1, LogEntryKind.CONFIGURATION,
                        codec.encode(JOINT.configuration())));
                log.append(new LogEntry(2, 1, PAYLOAD));
                log.append(new LogEntry(3, 1, LogEntryKind.CONFIGURATION,
                        codec.encode(new StableMembership(((JointMembership) JOINT.configuration()).next()))));
            }
            store = new TrackingStore(new FileSnapshotStorage(root, A, GROUP), io);
            descriptor = new SnapshotDescriptor(new Snapshot(new SnapshotId(
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(PAYLOAD))),
                    GROUP, 2, 1), PAYLOAD.length, retainedJoint ? JOINT : BOOTSTRAP);
            apply = new ApplyCoordinator(Map.of(GROUP, log), Map.of(GROUP, entry -> {}), 1);
            PeerTransport transport = new PeerTransport() {
                @Override
                public void start(PeerInbound inbound, Executor executor) {}

                @Override
                public CompletionStage<Void> send(Endpoint endpoint, PeerMessage message) {
                    sent.add(message);
                    return CompletableFuture.completedFuture(null);
                }

                @Override
                public void close() {}
            };
            replica = new ReplicaRuntime(CLUSTER, GROUP, A, BOOTSTRAP,
                    Map.of(A, new Endpoint("localhost", 9011), B, new Endpoint("localhost", 9012),
                            C, new Endpoint("localhost", 9013)),
                    new ElectionConfig(Duration.ofHours(1), Duration.ofHours(2), Duration.ofSeconds(1)),
                    metadata, log, transport, apply, ReadSettings.defaults(), store, machine);
            replica.start(io);
            apply.start(state);
        }

        private void chunk(long term, long offset, byte[] bytes) {
            var chunk = new InstallSnapshotChunk(term, B, descriptor.snapshot(), PAYLOAD.length,
                    offset, bytes, offset + bytes.length == PAYLOAD.length, descriptor.membership());
            replica.onPeerMessage(new PeerMessage(MessageType.INSTALL_SNAPSHOT, 10 + term,
                    CLUSTER, GROUP, B, SnapshotPeerCodec.encode(chunk)));
            replica.step();
        }

        private void vote(long term) {
            replica.onPeerMessage(new PeerMessage(MessageType.VOTE, 20 + term, CLUSTER, GROUP, C,
                    RaftPeerCodec.encode(new Vote(term, C, 3, 1, VotePhase.ELECTION))));
            replica.step();
        }

        private void driveIo() {
            for (int step = 0; step < 12; step++) {
                if (io.pending != null) {
                    io.completeNext();
                }
                replica.step();
            }
        }

        private void until(BooleanSupplier condition) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
                driveIo();
                Thread.sleep(1);
            }
            assertTrue(replica.running(), () -> "Replica failed: " + replica.view());
            assertTrue(condition.getAsBoolean(), () -> "lifecycle did not progress: " + replica.view());
        }

        private void prepareQueued() throws Exception {
            chunk(1, 0, PAYLOAD);
            io.completeNext(); // Publish, then hand freeze to the State stripe.
            replica.step();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (io.pending == null && System.nanoTime() < deadline) {
                replica.step();
                Thread.sleep(1);
            }
            assertNotNull(io.pending, "prepare must be queued after freeze completes");
            assertEquals(ApplyStatus.INSTALLING, apply.view(GROUP).status());
        }

        private List<InstallSnapshotResult> results() {
            return sent.stream().filter(message -> message.type() == MessageType.INSTALL_SNAPSHOT_RESULT)
                    .map(message -> SnapshotPeerCodec.result(message.payload())).toList();
        }

        @Override
        public void close() throws Exception {
            releases.forEach(CountDownLatch::countDown);
            var stopped = replica.stopAndDrain().toCompletableFuture();
            if (io.pending != null) {
                io.completeNext();
            }
            stopped.get(5, TimeUnit.SECONDS);
            apply.close();
            state.shutdownNow();
            assertTrue(state.awaitTermination(5, TimeUnit.SECONDS));
            io.shutdown();
        }
    }

    private static final class Machine implements SnapshotStateMachine {
        private final ManualIo io;
        private final List<Image> prepared = new ArrayList<>();
        private final CountDownLatch restoreEntered = new CountDownLatch(1);
        private CountDownLatch restoreRelease;
        private int restores;

        private Machine(ManualIo io) {
            this.io = io;
        }

        @Override
        public <R> R apply(Command<R> command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <R> R query(Query<R> query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SnapshotImage capture() {
            throw new UnsupportedOperationException();
        }

        @Override
        public SnapshotImage readSnapshot(InputStream source) throws IOException {
            var image = new Image(source.readAllBytes(), io);
            prepared.add(image);
            return image;
        }

        @Override
        public void restore(SnapshotImage image) {
            restoreEntered.countDown();
            if (restoreRelease != null) {
                await(restoreRelease);
            }
            assertEquals(0, ((Image) image).closes);
            assertArrayEquals(PAYLOAD, ((Image) image).bytes);
            restores++;
        }
    }

    private static final class Image implements SnapshotImage {
        private final byte[] bytes;
        private final ManualIo io;
        private int closes;
        private boolean closedOnWorker;

        private Image(byte[] bytes, ManualIo io) {
            this.bytes = bytes;
            this.io = io;
        }

        @Override
        public void writeTo(OutputStream output) throws IOException {
            output.write(bytes);
        }

        @Override
        public void close() {
            closes++;
            closedOnWorker = io.executing;
        }
    }

    private static final class TrackingStore implements SnapshotStorage {
        private final FileSnapshotStorage delegate;
        private final ManualIo io;
        private int receiversClosed;
        private int offWorkerCloses;
        private boolean failReaderClose;

        private TrackingStore(FileSnapshotStorage delegate, ManualIo io) {
            this.delegate = delegate;
            this.io = io;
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
        public SnapshotReader open(SnapshotDescriptor descriptor) {
            var reader = delegate.open(descriptor);
            return new SnapshotReader() {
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
                    return reader.readChunk(offset, maximum);
                }

                @Override
                public void close() throws IOException {
                    reader.close();
                    if (failReaderClose) {
                        throw new IOException("injected reader close failure after image preparation");
                    }
                }
            };
        }

        @Override
        public IncomingSnapshot beginInstall(SnapshotDescriptor descriptor) {
            var incoming = delegate.beginInstall(descriptor);
            return new IncomingSnapshot() {
                @Override
                public SnapshotDescriptor descriptor() {
                    return incoming.descriptor();
                }

                @Override
                public long expectedOffset() {
                    return incoming.expectedOffset();
                }

                @Override
                public long append(long offset, byte[] bytes) {
                    return incoming.append(offset, bytes);
                }

                @Override
                public SnapshotDescriptor finish() {
                    return incoming.finish();
                }

                @Override
                public void close() {
                    receiversClosed++;
                    if (!io.executing) {
                        offWorkerCloses++;
                    }
                    incoming.close();
                }
            };
        }
    }

    private static final class ManualIo extends AbstractExecutorService {
        private Runnable pending;
        private boolean stopped;
        private boolean executing;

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
            executing = true;
            try {
                work.run();
            } finally {
                executing = false;
            }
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
