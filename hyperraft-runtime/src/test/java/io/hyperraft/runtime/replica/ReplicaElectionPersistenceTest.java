package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Member;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.MembershipRole;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Drives the real dispatcher step while controlling each storage completion. */
class ReplicaElectionPersistenceTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final GroupId GROUP = new GroupId("group");
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");

    @Test
    void formalGrantWaitsForTermAndVotePersistence(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.requestVote();
            assertTrue(fixture.replica.step());
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(new ElectionMetadata(0, null), fixture.metadata.durable);

            fixture.executor.completeNext();
            assertTrue(fixture.replica.step());
            assertEquals(new ElectionMetadata(1, null), fixture.metadata.durable);
            assertTrue(fixture.transport.sent.isEmpty());

            fixture.executor.completeNext();
            assertTrue(fixture.replica.step());
            assertEquals(new ElectionMetadata(1, B), fixture.metadata.durable);
            assertEquals(1, fixture.transport.sent.size());
            PeerMessage reply = fixture.transport.sent.getFirst();
            assertEquals(42, reply.requestId());
            assertEquals(new VoteResult(1, true), RaftPeerCodec.voteResult(reply.payload()));
        }
    }

    @Test
    void failedVotePersistenceNeverGrantsAndFailsAcceptedWork(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.requestVote();
            fixture.replica.step();
            fixture.executor.completeNext();
            fixture.replica.step();
            var append = fixture.replica.append(new byte[] {1});
            fixture.metadata.failSave = true;
            fixture.executor.completeNext();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(new ElectionMetadata(1, null), fixture.metadata.durable);
            assertTrue(append.isCompletedExceptionally());
            assertTrue(fixture.replica.view().failure().contains("injected metadata failure"));
        }
    }

    @Test
    void rejectedStorageSubmissionStopsReplicaWithoutGrant(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.executor.shutdown();
            fixture.requestVote();
            fixture.replica.step();
            assertFalse(fixture.replica.running());
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(new ElectionMetadata(0, null), fixture.metadata.durable);
        }
    }

    @Test
    void shutdownPreventsGrantEvenIfPendingVoteBecomesDurable(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.requestVote();
            fixture.replica.step();
            fixture.executor.completeNext();
            fixture.replica.step();
            var append = fixture.replica.append(new byte[] {1});
            fixture.replica.stop();
            fixture.executor.completeNext();
            assertFalse(fixture.replica.step());
            assertEquals(new ElectionMetadata(1, B), fixture.metadata.durable);
            assertTrue(fixture.transport.sent.isEmpty());
            assertTrue(append.isCompletedExceptionally());
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final ManualStorageExecutor executor = new ManualStorageExecutor();
        private final ControlledMetadata metadata = new ControlledMetadata();
        private final RecordingTransport transport = new RecordingTransport();
        private final ApplyCoordinator apply;
        private final ReplicaRuntime replica;

        private Fixture(Path directory) {
            var log = new FileLogStorage(directory, A, GROUP);
            apply = new ApplyCoordinator(Map.of(GROUP, log), Map.of(GROUP, entry -> { }), 1);
            Membership membership = Membership.stable(0, Set.of(
                    new Member(A, MembershipRole.VOTER), new Member(B, MembershipRole.VOTER),
                    new Member(C, MembershipRole.VOTER)));
            replica = new ReplicaRuntime(CLUSTER, GROUP, A, membership, Map.of(
                    A, new Endpoint("localhost", 9001), B, new Endpoint("localhost", 9002),
                    C, new Endpoint("localhost", 9003)), new ElectionConfig(
                    Duration.ofHours(1), Duration.ofHours(2), Duration.ofSeconds(1)),
                    metadata, log, transport, apply);
            replica.start(executor);
        }

        private void requestVote() {
            replica.onPeerMessage(new PeerMessage(MessageType.VOTE, 42, CLUSTER, GROUP, B,
                    RaftPeerCodec.encode(new Vote(1, B, 0, 0, VotePhase.ELECTION))));
        }

        @Override
        public void close() {
            replica.close();
            apply.close();
            executor.shutdownNow();
        }
    }

    private static final class ControlledMetadata implements ElectionMetadataStorage {
        private ElectionMetadata durable = new ElectionMetadata(0, null);
        private boolean failSave;

        @Override
        public ElectionMetadata load() { return durable; }

        @Override
        public void save(ElectionMetadata metadata) {
            if (failSave) throw new IllegalStateException("injected metadata failure");
            durable = metadata;
        }
    }

    private static final class RecordingTransport implements PeerTransport {
        private final List<PeerMessage> sent = new ArrayList<>();

        @Override
        public void start(Consumer<PeerMessage> inbound, Executor executor) { }

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            sent.add(message);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() { }
    }

    private static final class ManualStorageExecutor extends AbstractExecutorService {
        private Runnable pending;
        private boolean stopped;

        @Override
        public void execute(Runnable command) {
            if (stopped || pending != null) throw new RejectedExecutionException();
            pending = command;
        }

        private void completeNext() {
            Runnable work = pending;
            pending = null;
            work.run();
        }

        @Override
        public void shutdown() { stopped = true; }

        @Override
        public List<Runnable> shutdownNow() {
            stopped = true;
            List<Runnable> remaining = pending == null ? List.of() : List.of(pending);
            pending = null;
            return remaining;
        }

        @Override
        public boolean isShutdown() { return stopped; }

        @Override
        public boolean isTerminated() { return stopped && pending == null; }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) { return isTerminated(); }
    }
}
