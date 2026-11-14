package io.hyperraft.server.write;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.replica.ReplicaDispatcher;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.runtime.state.TypedStateMachineApplier;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteStatus;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class WriteResultStripeTest {
    @Test
    void hotGroupYieldsAfter64AndReadyTailSurvivesTheSixteenSelectionTurn(@TempDir Path directory)
            throws Exception {
        try (var fixture = new Fixture(directory, 2, 1300)) {
            var hot = new AtomicInteger();
            var hotAtQuiet = new AtomicInteger(-1);
            for (int index = 0; index < 1300; index++) {
                fixture.submit(0, status -> {
                    assertEquals(WriteStatus.SUCCESS, status);
                    hot.incrementAndGet();
                });
            }
            fixture.submit(1, status -> {
                assertEquals(WriteStatus.SUCCESS, status);
                hotAtQuiet.set(hot.get());
            });
            fixture.makeReady();
            fixture.stripe.tick();
            assertEquals(64, hotAtQuiet.get(), "a ready quiet Group follows the first bounded hot turn");
            assertEquals(15 * 64, hot.get(), "one quiet selection leaves fifteen hot selections");
            assertEquals(340, fixture.pending(0));
            fixture.stripe.tick();
            assertEquals(1300, hot.get(), "ready-tail resignal must survive a whole dispatcher turn");
            assertEquals(0, fixture.pending(0));
        }
    }

    @Test
    void aTurnSelectsAtMostSixteenDistinctReadyGroups(@TempDir Path directory) throws Exception {
        try (var fixture = new Fixture(directory, 17, 1)) {
            var delivered = new ArrayList<Integer>();
            for (int index = 0; index < 17; index++) {
                int group = index;
                fixture.submit(group, status -> {
                    assertEquals(WriteStatus.SUCCESS, status);
                    delivered.add(group);
                });
            }
            fixture.makeReady();
            fixture.stripe.tick();
            assertEquals(16, delivered.size());
            assertEquals(1, fixture.pending(16));
            fixture.stripe.tick();
            assertEquals(17, delivered.size());
            assertEquals(17, new java.util.HashSet<>(delivered).size());
        }
    }

    @Test
    void callbackRunsOutsideMonitorAndCanReuseReturnedAdmissionCredit(@TempDir Path directory)
            throws Exception {
        try (var fixture = new Fixture(directory, 1, 2)) {
            var delivered = new ArrayList<WriteStatus>();
            fixture.submit(0, status -> {
                assertFalse(Thread.holdsLock(fixture.stripe));
                assertEquals(1, fixture.pending(0));
                delivered.add(status);
                fixture.submit(0, delivered::add);
            });
            fixture.submit(0, delivered::add);
            fixture.makeReady();
            fixture.stripe.tick();
            assertEquals(List.of(WriteStatus.SUCCESS, WriteStatus.SUCCESS), delivered);
            assertEquals(1, fixture.pending(0));
            fixture.makeReady();
            fixture.stripe.tick();
            assertEquals(List.of(WriteStatus.SUCCESS, WriteStatus.SUCCESS, WriteStatus.SUCCESS), delivered);
            assertEquals(0, fixture.pending(0));
        }
    }

    @Test
    void throwingCallbackDoesNotPreventTheFollowingDelivery(@TempDir Path directory) throws Exception {
        try (var fixture = new Fixture(directory, 1, 2)) {
            var delivered = new AtomicInteger();
            fixture.submit(0, status -> {
                assertFalse(Thread.holdsLock(fixture.stripe));
                assertEquals(WriteStatus.SUCCESS, status);
                delivered.incrementAndGet();
                throw new IllegalStateException("injected result sink failure");
            });
            fixture.submit(0, status -> {
                assertEquals(WriteStatus.SUCCESS, status);
                delivered.incrementAndGet();
            });
            fixture.makeReady();
            fixture.stripe.tick();
            assertEquals(2, delivered.get());
            assertEquals(0, fixture.pending(0));
        }
    }

    @Test
    void callbackMayUnregisterAndReplaceTheDrainedGroup(@TempDir Path directory) throws Exception {
        try (var fixture = new Fixture(directory, 1, 1)) {
            var delivered = new ArrayList<WriteStatus>();
            fixture.submit(0, status -> {
                assertFalse(Thread.holdsLock(fixture.stripe));
                delivered.add(status);
                assertTrue(fixture.stripe.unregister(fixture.groups.getFirst()));
                fixture.register(0);
                fixture.submit(0, delivered::add);
            });
            fixture.makeReady();
            fixture.stripe.tick();
            assertEquals(List.of(WriteStatus.SUCCESS), delivered);
            assertEquals(1, fixture.pending(0));
            fixture.makeReady();
            fixture.stripe.tick();
            assertEquals(List.of(WriteStatus.SUCCESS, WriteStatus.SUCCESS), delivered);
            assertEquals(0, fixture.pending(0));
        }
    }

    @Test
    void callbackStopRetiresLaterUndecidedReceiptsUnknownExactlyOnce(@TempDir Path directory)
            throws Exception {
        try (var fixture = new Fixture(directory, 1, 3)) {
            var delivered = new ArrayList<WriteStatus>();
            fixture.submit(0, status -> {
                assertFalse(Thread.holdsLock(fixture.stripe));
                delivered.add(status);
                fixture.stopResults();
            });
            fixture.submit(0, delivered::add);
            fixture.submit(0, delivered::add);
            fixture.makeReady();
            fixture.stripe.tick();
            assertEquals(List.of(WriteStatus.SUCCESS, WriteStatus.UNKNOWN_OUTCOME,
                    WriteStatus.UNKNOWN_OUTCOME), delivered);
            assertEquals(0, fixture.pending(0));
            fixture.stripe.tick();
            assertEquals(3, delivered.size());
            assertEquals(4, fixture.apply.view(fixture.groups.getFirst()).appliedIndex());
        }
    }

    public record Add(long delta) implements Command<Long> {
    }

    /**
     * Drives real single-voter replicas and committed Apply while explicitly
     * ticking only the Server result owner under test. No request deadline is due.
     */
    private static final class Fixture implements AutoCloseable {
        private static final NodeId NODE = new NodeId("local");
        private static final ClusterId CLUSTER = new ClusterId("test");
        private final List<GroupId> groups = new ArrayList<>();
        private final Map<GroupId, LogStorage> logs = new LinkedHashMap<>();
        private final List<ReplicaRuntime> replicas = new ArrayList<>();
        private final ManagedExecutor storage = BoundedExecutorFactory.INSTANCE.create(
                new ExecutorSpec("stripe-test-storage", 1, 4096, ShutdownPolicy.DRAIN));
        private final ManagedExecutor state = BoundedExecutorFactory.INSTANCE.create(
                new ExecutorSpec("stripe-test-state", 1, 32, ShutdownPolicy.DRAIN));
        private final DefaultCommandCodec codec = new DefaultCommandCodec();
        private final ApplyCoordinator apply;
        private final ReplicaDispatcher dispatcher;
        private final WriteResultStripe stripe;
        private final int capacity;
        private final int[] submitted;
        private long requestId;

        private Fixture(Path directory, int groupCount, int capacity) throws Exception {
            this.capacity = capacity;
            submitted = new int[groupCount];
            Map<GroupId, CommittedEntryApplier> appliers = new LinkedHashMap<>();
            for (int index = 0; index < groupCount; index++) {
                var group = new GroupId("result-stripe-" + index);
                groups.add(group);
                logs.put(group, new FileLogStorage(directory, NODE, group));
                appliers.put(group, new TypedStateMachineApplier(new Counter(), codec));
            }
            apply = new ApplyCoordinator(logs, appliers, 1);
            var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(NODE)));
            for (var group : groups) {
                var replica = new ReplicaRuntime(CLUSTER, group, NODE, membership,
                        Map.of(NODE, new Endpoint("localhost", 23121)),
                        new ElectionConfig(Duration.ofMillis(30), Duration.ofMillis(60), Duration.ofMillis(10)),
                        new FileElectionMetadataStorage(directory, NODE, group), logs.get(group),
                        new UnusedTransport(), apply);
                replicas.add(replica);
            }
            apply.start(state.executor());
            for (var replica : replicas) {
                replica.start(storage.executor());
            }
            dispatcher = new ReplicaDispatcher(replicas);
            dispatcher.open(() -> {});
            drive(() -> replicas.stream().allMatch(replica -> replica.role() == ReplicaRole.LEADER)
                    && groups.stream().allMatch(group -> apply.view(group).appliedIndex() >= 1));
            stripe = new WriteResultStripe(groupCount, () -> true);
            for (int index = 0; index < groupCount; index++) {
                register(index);
            }
        }

        private void register(int index) {
            stripe.register(groups.get(index), replicas.get(index), apply, capacity,
                    TimeUnit.MINUTES.toNanos(2), ClientObservation.disabled(), ignored -> QueueSlot.DISABLED);
        }

        private void submit(int group, Consumer<WriteStatus> response) {
            var id = groups.get(group);
            var request = new WriteRequest(++requestId, CLUSTER, id,
                    new Endpoint("localhost", 23121), codec.encode(new Add(1)));
            stripe.accept(request, (endpoint, value, elapsed) -> response.accept(value.status()),
                    replicas.get(group).view().currentTerm(), TimeUnit.MINUTES.toNanos(2));
            submitted[group]++;
        }

        private int pending(int group) {
            return stripe.pending(groups.get(group));
        }

        private void makeReady() throws Exception {
            drive(() -> {
                for (int index = 0; index < groups.size(); index++) {
                    if (apply.view(groups.get(index)).appliedIndex() < submitted[index] + 1) {
                        return false;
                    }
                }
                return true;
            });
            for (var group : groups) {
                apply.query(group, () -> true, Long.MAX_VALUE).get(5, TimeUnit.SECONDS);
            }
        }

        private void drive(BooleanSupplier complete) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!complete.getAsBoolean() && System.nanoTime() < deadline) {
                dispatcher.doWork(64, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(20));
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
            }
            assertTrue(complete.getAsBoolean(), "real protocol/Apply fixture did not advance");
        }

        private void stopResults() {
            stripe.stopAdmission();
            var stopped = new ArrayList<Runnable>();
            stripe.retire(stopped);
            WriteResultStripe.deliver(stopped);
            stripe.closeDispatch();
        }

        @Override
        public void close() throws Exception {
            stopResults();
            dispatcher.close();
            for (var replica : replicas) {
                replica.stopAndDrain().toCompletableFuture().get(5, TimeUnit.SECONDS);
            }
            apply.close();
            state.close();
            storage.close();
            logs.values().forEach(LogStorage::close);
        }
    }

    private static final class Counter implements StateMachine {
        private long value;

        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            value += ((Add) command).delta();
            return (R) Long.valueOf(value);
        }

        @Override
        public <R> R query(Query<R> query) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class UnusedTransport implements PeerTransport {
        @Override
        public void start(PeerInbound inbound, Executor executor) {
        }

        @Override
        public CompletableFuture<Void> send(Endpoint target, PeerMessage message) {
            throw new AssertionError("single-voter fixture has no remote peer");
        }

        @Override
        public void close() {
        }
    }
}
