package io.hyperraft.server.write;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.replica.ReplicaDispatcher;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.WriteApplication;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.rpc.WriteStatus;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class GroupWritesTest {
    @Test
    void postAppendRuntimeRejectionIsUnknownAndDeliveredOutsideAdmission(@TempDir Path directory)
            throws Exception {
        try (var fixture = new LeaderFixture(directory)) {
            var cause = new RuntimeFailure(RuntimeFailure.Reason.BACKPRESSURE);
            var observation = new AdmissionFailure(() -> { throw cause; });
            try (var group = fixture.group(observation)) {
                var replies = new ArrayList<WriteStatus>();
                var deliveries = new ArrayList<Runnable>();
                group.accept(WriteReceiptFixture.request(),
                        (endpoint, response, elapsed) -> replies.add(response.status()), deliveries);
                assertTrue(replies.isEmpty());
                assertEquals(0, group.size());
                assertEquals(1, observation.drained);
                WriteResultStripe.deliver(deliveries);
                assertEquals(List.of(WriteStatus.UNKNOWN_OUTCOME), replies);
                fixture.drive(() -> fixture.replica.view().lastLogIndex() >= 2);
                assertTrue(fixture.replica.entry(2).isPresent(),
                        "local result registration failure must not cancel the accepted append");
            }
        }
    }

    @Test
    void replicaStopDuringRegistrationKeepsAppendFailureWithoutInlineDelivery(@TempDir Path directory)
            throws Exception {
        try (var fixture = new LeaderFixture(directory)) {
            var observation = new AdmissionFailure(fixture.replica::stop);
            try (var group = fixture.group(observation)) {
                var replies = new ArrayList<WriteStatus>();
                var deliveries = new ArrayList<Runnable>();
                group.accept(WriteReceiptFixture.request(),
                        (endpoint, response, elapsed) -> replies.add(response.status()), deliveries);
                assertTrue(replies.isEmpty());
                assertEquals(1, group.size());
                assertEquals(1, group.drain(System.nanoTime(), deliveries, 64));
                assertEquals(0, group.size());
                assertEquals(1, observation.drained);
                WriteResultStripe.deliver(deliveries);
                assertEquals(List.of(WriteStatus.SERVER_STOPPED), replies,
                        "append failure keeps priority over the later lifecycle fence");
            }
        }
    }

    @Test
    void preAppendResultCapacityFailureRemainsBackpressure(@TempDir Path directory) throws Exception {
        try (var fixture = new LeaderFixture(directory);
             var group = fixture.group(QueueSlot.DISABLED)) {
            var reserved = new ArrayList<WriteApplication>();
            try {
                for (int index = 0; index < 4096; index++) {
                    reserved.add(fixture.application.reserve());
                }
                var replies = new ArrayList<WriteStatus>();
                var deliveries = new ArrayList<Runnable>();
                group.accept(WriteReceiptFixture.request(),
                        (endpoint, response, elapsed) -> replies.add(response.status()), deliveries);
                WriteResultStripe.deliver(deliveries);
                assertEquals(List.of(WriteStatus.BACKPRESSURE), replies);
                assertEquals(0, group.size());
                assertEquals(1, fixture.replica.view().lastLogIndex());
            } finally {
                reserved.forEach(WriteApplication::close);
            }
        }
    }

    private static final class LeaderFixture implements AutoCloseable {
        private final WriteReceiptFixture application;
        private final ManagedExecutor storage;
        private final ReplicaRuntime replica;
        private final ReplicaDispatcher dispatcher;

        private LeaderFixture(Path directory) throws Exception {
            application = new WriteReceiptFixture(directory);
            storage = BoundedExecutorFactory.INSTANCE.create(
                    new ExecutorSpec("registration-test-storage", 1, 16, ShutdownPolicy.DRAIN));
            var membership = GroupMembership.bootstrap(
                    GroupMembershipConfig.voters(Set.of(WriteReceiptFixture.NODE)));
            replica = new ReplicaRuntime(new ClusterId("test"), WriteReceiptFixture.GROUP,
                    WriteReceiptFixture.NODE, membership,
                    Map.of(WriteReceiptFixture.NODE, new Endpoint("localhost", 23111)),
                    new ElectionConfig(Duration.ofMillis(30), Duration.ofMillis(60), Duration.ofMillis(10)),
                    new FileElectionMetadataStorage(directory, WriteReceiptFixture.NODE, WriteReceiptFixture.GROUP),
                    application.log, new UnusedTransport(), application.apply);
            replica.start(storage.executor());
            dispatcher = new ReplicaDispatcher(List.of(replica));
            dispatcher.open(() -> {});
            drive(() -> replica.role() == ReplicaRole.LEADER && replica.view().commitIndex() >= 1);
        }

        private GroupWrites group(QueueSlot observation) {
            return new GroupWrites(WriteReceiptFixture.GROUP, replica, application.apply, 1,
                    TimeUnit.SECONDS.toNanos(10), observation, ClientObservation.disabled(), ignored -> {});
        }

        private void drive(java.util.function.BooleanSupplier complete) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!complete.getAsBoolean() && System.nanoTime() < deadline) {
                dispatcher.doWork(64, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(20));
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
            }
            assertTrue(complete.getAsBoolean(), "real single-node protocol failed to advance");
        }

        @Override
        public void close() throws Exception {
            dispatcher.close();
            replica.stopAndDrain().toCompletableFuture().get(5, TimeUnit.SECONDS);
            application.close();
            storage.close();
        }
    }

    private static final class AdmissionFailure implements QueueSlot {
        private final Runnable afterAppend;
        private int drained;

        private AdmissionFailure(Runnable afterAppend) {
            this.afterAppend = afterAppend;
        }

        @Override
        public void admitted() {
            afterAppend.run();
        }

        @Override
        public void drained() {
            drained++;
        }

        @Override
        public void cleared(long count) {
        }

        @Override
        public void rejected() {
        }

        @Override
        public void close() {
        }
    }

    private static final class UnusedTransport implements PeerTransport {
        @Override
        public void start(PeerInbound inbound, Executor executor) {
        }

        @Override
        public CompletableFuture<Void> send(Endpoint target, PeerMessage message) {
            throw new AssertionError("single-node fixture must not send to a peer");
        }

        @Override
        public void close() {
        }
    }
}
