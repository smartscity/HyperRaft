package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.observability.metric.InboxObservation;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.ReplicaObservation;
import io.hyperraft.observability.metric.ReplicaQueueObservation;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.config.ReplicationWindowSettings;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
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
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Exercises complete ReplicaAgent turns assembled through the production root.
 *
 * <p>Real election metadata and logs, correlated peer messages, the real inbox
 * and a held storage executor expose admission and completion separately. A
 * supplied future origin isolates count accounting from host scheduling speed;
 * an expired origin checks first-round behavior. Neither is a latency benchmark.
 * Normal no-argument turns cover production dispatch and eventual progress.
 */
@Timeout(20)
class ReplicaAgentTurnProgressTest {
    private static final NodeId LOCAL = new NodeId("local");
    private static final NodeId PEER = new NodeId("peer");
    private static final NodeId OTHER = new NodeId("other");
    private static final GroupId GROUP = new GroupId("owner-turn");
    private static final ClusterId CLUSTER = new ClusterId("cluster");

    @Test
    void idleEntryCountsTheFirstAdmissionAndUsesAtMostFourAppendOpportunities(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = new Fixture(directory, AppendSettings.defaults())) {
            List<CompletableFuture<LogEntry>> results = fixture.enqueue(160);

            assertTrue(fixture.agent.step(fixture.availableOrigin));

            assertEquals(128, fixture.appends.drained,
                    "the outer 32-entry batch and three more batches share the four opportunities");
            assertEquals(32, fixture.appends.depth(), "remaining ingress waits for another turn");
            fixture.assertNotDurableOrApplied(results);
            assertEquals(1, fixture.io.submissions,
                    "the idle worker starts once after the bounded submission scope closes");
            assertTrue(fixture.transport.data().stream()
                    .allMatch(message -> RaftPeerCodec.replication(message.payload()).entries().size() <= 32));
        }
    }

    @Test
    void idleStorageCanCompleteBeforeTheFirstTransportHandoffReturns(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = new Fixture(directory, AppendSettings.defaults())) {
            var results = fixture.enqueue(32);
            var startsAtHandoff = new ArrayList<Integer>();
            fixture.transport.beforeDataSend = () -> {
                startsAtHandoff.add(fixture.io.submissions);
                fixture.io.runAll();
            };

            assertTrue(fixture.agent.step(fixture.availableOrigin));

            assertEquals(List.of(1, 1), startsAtHandoff,
                    "idle disk execution must already be submitted before either peer handoff");
            assertEquals(33, fixture.log.lastIndex(),
                    "disk can complete while final network handoff remains in progress");
            assertEquals(0, completed(results), "the worker cannot collect its own owner receipts");
            assertEquals(1, fixture.log.commitIndex(), "local I/O is not a quorum");
            assertEquals(0, fixture.businessApplied.get());
        }
    }

    @Test
    void failedFinalSendDoesNotRollBackCompletedIoOrPublishSuccess(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = new Fixture(directory, AppendSettings.defaults())) {
            var results = fixture.enqueue(32);
            fixture.transport.beforeDataSend = () -> {
                fixture.io.runAll();
                throw new IllegalStateException("final transport handoff failed");
            };

            assertFalse(fixture.agent.step(fixture.availableOrigin));

            assertFalse(fixture.agent.running());
            assertEquals(33, fixture.log.lastIndex(), "already completed durable work is not rolled back");
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(results.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertEquals(0, fixture.businessApplied.get());
        }
    }

    @Test
    void expiredOriginDoesNotTurnPriorAdmissionIntoAnotherRound(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = new Fixture(directory, AppendSettings.defaults())) {
            var results = fixture.enqueue(64);

            assertTrue(fixture.agent.step(expiredOrigin()));

            assertEquals(32, fixture.appends.drained);
            assertEquals(32, fixture.appends.depth());
            fixture.assertNotDurableOrApplied(results);
        }
    }

    @Test
    void existingStorageWorkStillAllowsAnUnusedFirstAppendOpportunity(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = new Fixture(directory, AppendSettings.defaults())) {
            var results = new ArrayList<>(fixture.enqueue(32));
            fixture.agent.step(expiredOrigin());
            results.addAll(fixture.enqueue(64));

            assertTrue(fixture.agent.step(fixture.availableOrigin));

            assertEquals(96, fixture.appends.drained);
            assertEquals(0, fixture.appends.depth());
            fixture.assertNotDurableOrApplied(results);
        }
    }

    @Test
    void readyOuterCompletionsAllowRemainingRoundsButNeverExceedThirtyTwoReceipts(@TempDir Path directory)
            throws Exception {
        var settings = new AppendSettings(256, 64L * 1024 * 1024, 1, 48 * 1024, Duration.ZERO);
        try (Fixture fixture = new Fixture(directory, settings)) {
            var results = fixture.enqueue(40);
            for (int attempt = 0; fixture.appends.depth() > 0 && attempt < 40; attempt++) {
                fixture.agent.step(fixture.availableOrigin);
            }
            assertEquals(40, fixture.appends.drained);
            fixture.io.runAll();
            assertEquals(41, fixture.log.lastIndex());
            assertEquals(0, completed(results), "the disk worker never runs owner continuations");

            assertTrue(fixture.agent.step(fixture.availableOrigin));

            assertEquals(32, completed(results),
                    "eight outer receipts must count as progress, not consume then hide round zero");
            assertEquals(1, fixture.log.commitIndex(), "local durability alone cannot commit");
            assertEquals(1, fixture.apply.view(GROUP).appliedIndex());
            fixture.agent.step(fixture.availableOrigin);
            assertEquals(40, completed(results));
        }
    }

    @Test
    void eligibleAckAndAdmissionProgressDoNotBypassLocalDurability(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = new Fixture(directory, AppendSettings.defaults())) {
            var results = new ArrayList<>(fixture.enqueue(32));
            fixture.agent.step(expiredOrigin());
            PeerMessage first = fixture.transport.latestDataTo(PEER);
            results.addAll(fixture.enqueue(64));
            fixture.ack(first, PEER, 33);

            assertTrue(fixture.agent.step(fixture.availableOrigin));

            assertEquals(96, fixture.appends.drained);
            assertEquals(1, fixture.agent.progress(PEER).matchIndex());
            fixture.assertNotDurableOrApplied(results);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void continuedAdmissionRespectsRemainingEntryAndByteCredits(boolean bytes, @TempDir Path directory)
            throws Exception {
        var settings = new AppendSettings(bytes ? 128 : 40,
                bytes ? 40L * (1024 + 33) : 64L * 1024 * 1024, 32, 48 * 1024, Duration.ZERO);
        try (Fixture fixture = new Fixture(directory, settings)) {
            int payloadBytes = bytes ? 1024 : 1;
            var results = new ArrayList<>(fixture.enqueue(32, payloadBytes));
            fixture.agent.step(expiredOrigin());
            results.addAll(fixture.enqueue(40, payloadBytes));

            assertTrue(fixture.agent.step(fixture.availableOrigin));

            assertEquals(40, fixture.appends.drained, "only eight retained credits remain");
            assertEquals(32, fixture.appends.depth());
            fixture.assertNotDurableOrApplied(results);
        }
    }

    @Test
    void aHigherTermMessageAfterTheFirstBatchBlocksFurtherAdmission(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = new Fixture(directory, AppendSettings.defaults())) {
            var results = fixture.enqueue(64);
            fixture.appends.afterFirstBatch = () -> fixture.agent.receive(new PeerMessage(
                    MessageType.VOTE, 700, CLUSTER, GROUP, PEER,
                    RaftPeerCodec.encode(new io.hyperraft.consensus.election.Vote(
                            2, PEER, 1000, 2, VotePhase.ELECTION))));

            fixture.agent.step(fixture.availableOrigin);

            assertEquals(32, fixture.appends.drained, "append-ahead must stop at the queued term barrier");
            fixture.io.runAll();
            for (int attempt = 0; attempt < 10; attempt++) {
                fixture.agent.step();
                fixture.io.runAll();
            }
            assertEquals(2, fixture.agent.view().currentTerm());
            assertEquals(ReplicaRole.FOLLOWER, fixture.agent.view().role());
            assertEquals(33, fixture.log.lastIndex(), "the queued second batch must not cross the term fence");
            assertTrue(results.subList(32, 64).stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertEquals(1, fixture.log.commitIndex());
        }
    }

    @Test
    void localControlQueuedDuringTheFirstBatchRemainsAnAdmissionBarrier(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = new Fixture(directory, AppendSettings.defaults())) {
            var results = fixture.enqueue(64);
            fixture.appends.afterFirstBatch = () -> fixture.agent.transferLeadership(PEER);

            fixture.agent.step(fixture.availableOrigin);

            assertEquals(32, fixture.appends.drained);
            assertEquals(32, fixture.appends.depth());
            fixture.assertNotDurableOrApplied(results);
        }
    }

    @Test
    void storageRejectionFailsEveryAcceptedAndQueuedRequest(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = new Fixture(directory, AppendSettings.defaults())) {
            var results = fixture.enqueue(160);
            fixture.io.reject = true;

            assertFalse(fixture.agent.step(fixture.availableOrigin));

            assertFalse(fixture.agent.running());
            assertTrue(results.stream().allMatch(CompletableFuture::isCompletedExceptionally));
            assertEquals(1, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex());
            assertTrue(fixture.transport.data().isEmpty(), "rejected disk submission precedes final send");
            assertEquals(0, fixture.businessApplied.get());
        }
    }

    @Test
    void normalClockEntryMakesProgressWithoutRequiringASubMillisecondTestHost(@TempDir Path directory)
            throws Exception {
        try (Fixture fixture = new Fixture(directory, AppendSettings.defaults())) {
            var results = fixture.enqueue(64);
            for (int attempt = 0; completed(results) < 64 && attempt < 64; attempt++) {
                fixture.agent.step();
                fixture.io.runAll();
            }
            assertEquals(64, fixture.appends.drained);
            assertEquals(64, completed(results));
            assertTrue(results.stream().noneMatch(CompletableFuture::isCompletedExceptionally));
            assertEquals(65, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex(), "no business quorum ACK was supplied");
            assertEquals(0, fixture.businessApplied.get());
        }
    }

    private static long expiredOrigin() {
        return System.nanoTime() - TimeUnit.SECONDS.toNanos(1);
    }

    private static long completed(List<CompletableFuture<LogEntry>> results) {
        return results.stream().filter(CompletableFuture::isDone).count();
    }

    /**
     * Composes a real replica, elects through peer ingress and holds only disk execution.
     */
    private static final class Fixture implements AutoCloseable {
        private final HeldStorageExecutor io = new HeldStorageExecutor();
        private final RecordingTransport transport = new RecordingTransport();
        private final AdmissionObservation appends = new AdmissionObservation();
        private final AtomicInteger businessApplied = new AtomicInteger();
        private final ManagedExecutor stateExecutor = BoundedExecutorFactory.INSTANCE.create(
                new ExecutorSpec("turn-test-state", 1, 8, ShutdownPolicy.DRAIN));
        private final FileLogStorage log;
        private final ApplyCoordinator apply;
        private final ReplicaAgent agent;
        private final long availableOrigin;

        private Fixture(Path directory, AppendSettings settings) throws Exception {
            log = new FileLogStorage(directory, LOCAL, GROUP);
            apply = new ApplyCoordinator(Map.of(GROUP, log),
                    Map.of(GROUP, entry -> businessApplied.incrementAndGet()), 1);
            ReplicaObservation disabled = ReplicaObservation.disabled();
            var observation = new ReplicaObservation(disabled.group(), disabled.raft(), disabled.reads(),
                    new ReplicaQueueObservation(new InboxObservation(QueueSlot.DISABLED, appends,
                            QueueSlot.DISABLED, QueueSlot.DISABLED), QueueSlot.DISABLED,
                            QueueSlot.DISABLED, QueueSlot.DISABLED), disabled.recovery(),
                    disabled.replication(), disabled.membership(), disabled.storageIo(),
                    disabled.snapshots(), disabled.agent());
            var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(LOCAL, PEER, OTHER)));
            var topology = new ReplicaTopology(CLUSTER, GROUP, LOCAL, membership,
                    Map.of(LOCAL, new Endpoint("localhost", 9001), PEER,
                            new Endpoint("localhost", 9002), OTHER, new Endpoint("localhost", 9003)));
            agent = ReplicaAssembler.assemble(topology,
                    new ElectionConfig(Duration.ofMillis(120), Duration.ofMillis(190), Duration.ofMillis(35)),
                    new FileElectionMetadataStorage(directory, LOCAL, GROUP), log, transport,
                    apply, ReadSettings.defaults(), null, null, observation, null, -1);
            agent.configureAppends(settings);
            agent.configureReplication(new ReplicationWindowSettings(1, 48 * 1024));
            apply.start(stateExecutor.executor());
            agent.start(io);
            electAndSettle();
            availableOrigin = System.nanoTime() + TimeUnit.HOURS.toNanos(1);
            transport.sent.clear();
            io.submissions = 0;
        }

        private void electAndSettle() throws Exception {
            Thread.sleep(220);
            agent.step();
            grantVote(0, VotePhase.PRE_VOTE);
            agent.step();
            io.runAll();
            agent.step();
            grantVote(1, VotePhase.ELECTION);
            agent.step();
            io.runAll();
            agent.step();
            assertEquals(ReplicaRole.LEADER, agent.view().role());
            for (NodeId peer : List.of(PEER, OTHER)) {
                ack(transport.latestDataTo(peer), peer, 1);
            }
            for (int attempt = 0; attempt < 12; attempt++) {
                agent.step();
                io.runAll();
            }
            assertEquals(1, log.commitIndex());
            apply.query(GROUP, () -> true, Long.MAX_VALUE).get(2, TimeUnit.SECONDS);
            assertEquals(1, apply.view(GROUP).appliedIndex());
            assertEquals(0, businessApplied.get());
        }

        private void grantVote(long term, VotePhase phase) {
            PeerMessage request = transport.sent.stream()
                    .filter(sent -> sent.peer().equals(PEER))
                    .map(Sent::message)
                    .filter(message -> message.type() == MessageType.VOTE)
                    .filter(message -> RaftPeerCodec.vote(message.payload()).phase() == phase)
                    .reduce((first, last) -> last).orElseThrow();
            assertEquals(PeerAdmission.ACCEPTED, agent.receive(new PeerMessage(MessageType.VOTE_RESULT,
                    request.requestId(), CLUSTER, GROUP, PEER, RaftPeerCodec.encode(new VoteResult(term, true)))));
        }

        private void ack(PeerMessage message, NodeId peer, long index) {
            assertEquals(PeerAdmission.ACCEPTED, agent.receive(new PeerMessage(MessageType.REPLICATION_RESULT,
                    message.requestId(), CLUSTER, GROUP, peer,
                    RaftPeerCodec.encode(new ReplicationResult(1, true, index, 0)))));
        }

        private List<CompletableFuture<LogEntry>> enqueue(int count) {
            return enqueue(count, 1);
        }

        private List<CompletableFuture<LogEntry>> enqueue(int count, int payloadBytes) {
            var results = new ArrayList<CompletableFuture<LogEntry>>();
            for (int index = 0; index < count; index++) {
                byte[] payload = new byte[payloadBytes];
                payload[0] = (byte) index;
                var result = agent.append(payload, null, 1);
                assertFalse(result.isDone(), "ingress must retain each request without acknowledging durability");
                results.add(result);
            }
            return results;
        }

        private void assertNotDurableOrApplied(List<CompletableFuture<LogEntry>> results) {
            assertEquals(1, log.lastIndex(), "the test deliberately holds the storage worker");
            assertEquals(1, log.commitIndex());
            assertEquals(1, apply.view(GROUP).appliedIndex());
            assertEquals(0, completed(results));
            assertEquals(0, businessApplied.get());
        }

        @Override
        public void close() {
            agent.stop();
            io.runAll();
            apply.close();
            stateExecutor.close();
            io.shutdownNow();
            log.close();
        }
    }

    /**
     * Records the actual inbox boundary; an optional hook models newly arriving control work.
     */
    private static final class AdmissionObservation implements QueueSlot {
        private int admitted;
        private int drained;
        private Runnable afterFirstBatch;

        @Override
        public void admitted() {
            admitted++;
        }

        @Override
        public void drained() {
            drained++;
            if (drained == 32 && afterFirstBatch != null) {
                afterFirstBatch.run();
            }
        }

        private int depth() {
            return admitted - drained;
        }

        @Override
        public void cleared(long count) {
            drained += (int) count;
        }

        @Override
        public void rejected() {}

        @Override
        public void close() {}
    }

    private record Sent(NodeId peer, PeerMessage message) {}

    private static final class RecordingTransport implements PeerTransport {
        private final List<Sent> sent = new ArrayList<>();
        private Runnable beforeDataSend;

        @Override
        public void start(io.hyperraft.transport.peer.PeerInbound inbound, Executor executor) {}

        @Override
        public CompletionStage<Void> send(Endpoint endpoint, PeerMessage message) {
            if (beforeDataSend != null && message.type() == MessageType.REPLICATION
                    && !RaftPeerCodec.replication(message.payload()).entries().isEmpty()) {
                beforeDataSend.run();
            }
            NodeId target = endpoint.port() == 9002 ? PEER : OTHER;
            sent.add(new Sent(target, message));
            return CompletableFuture.completedFuture(null);
        }

        private List<PeerMessage> data() {
            return sent.stream().map(Sent::message)
                    .filter(message -> message.type() == MessageType.REPLICATION)
                    .filter(message -> !RaftPeerCodec.replication(message.payload()).entries().isEmpty()).toList();
        }

        private PeerMessage latestDataTo(NodeId peer) {
            return sent.stream().filter(value -> value.peer().equals(peer)).map(Sent::message)
                    .filter(message -> message.type() == MessageType.REPLICATION)
                    .filter(message -> !RaftPeerCodec.replication(message.payload()).entries().isEmpty())
                    .reduce((first, last) -> last).orElseThrow();
        }

        @Override
        public void close() {}
    }

    /**
     * Holds the existing serial storage consumer and permits bounded synchronous release.
     */
    private static final class HeldStorageExecutor extends AbstractExecutorService {
        private Runnable pending;
        private boolean stopped;
        private boolean reject;
        private int submissions;

        @Override
        public void execute(Runnable command) {
            if (stopped || reject || pending != null) {
                throw new RejectedExecutionException("held test storage executor");
            }
            submissions++;
            pending = command;
        }

        private void runAll() {
            for (int attempt = 0; pending != null && attempt < 1024; attempt++) {
                Runnable work = pending;
                pending = null;
                work.run();
            }
            assertTrue(pending == null, "storage execution did not quiesce within the fixture bound");
        }

        @Override
        public void shutdown() {
            stopped = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            stopped = true;
            List<Runnable> remaining = pending == null ? List.of() : List.of(pending);
            pending = null;
            return remaining;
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
