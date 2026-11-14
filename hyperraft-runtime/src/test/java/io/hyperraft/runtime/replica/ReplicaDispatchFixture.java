package io.hyperraft.runtime.replica;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.observability.metric.ReplicaObservation;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/** Real recovered Replicas with shared, bounded test execution resources. */
final class ReplicaDispatchFixture implements AutoCloseable {
    final ManagedExecutor io = BoundedExecutorFactory.INSTANCE.create(
            new ExecutorSpec("schedule-test-io", 2, 64, ShutdownPolicy.DRAIN));
    final ManagedExecutor state = BoundedExecutorFactory.INSTANCE.create(
            new ExecutorSpec("schedule-test-state", 1, 64, ShutdownPolicy.DRAIN));
    final List<ReplicaRuntime> replicas = new ArrayList<>();
    final List<ApplyCoordinator> applies = new ArrayList<>();
    final List<FileLogStorage> logs = new ArrayList<>();
    private final Path root;

    ReplicaDispatchFixture(Path root) {
        this.root = root;
    }

    ReplicaRuntime add(boolean elect) {
        return add(elect, null);
    }

    ReplicaRuntime add(boolean elect, java.util.UUID authority) {
        var local = new NodeId("local");
        var group = new GroupId("schedule-" + replicas.size());
        var log = new FileLogStorage(root, local, group);
        var apply = new ApplyCoordinator(Map.of(group, log), Map.of(group, entry -> {}), 1);
        var transport = new PeerTransport() {
            @Override
            public void start(PeerInbound inbound, Executor executor) {}
            @Override
            public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
                return CompletableFuture.completedFuture(null);
            }
            @Override
            public void close() {}
        };
        var config = elect
                ? new ElectionConfig(Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofMillis(5))
                : new ElectionConfig(Duration.ofHours(1), Duration.ofHours(2), Duration.ofMinutes(1));
        var replica = new ReplicaRuntime(new ClusterId("schedule"), group, local,
                GroupMembership.bootstrap(new GroupMembershipConfig(Set.of(local),
                        authority == null ? Set.of() : Set.of(new NodeId("learner")))),
                Map.of(local, new Endpoint("localhost", 19001),
                        new NodeId("learner"), new Endpoint("localhost", 19002)), config,
                new FileElectionMetadataStorage(root, local, group), log, transport, apply,
                ReadSettings.defaults(), null, null,
                ReplicaObservation.disabled(), authority);
        applies.add(apply);
        logs.add(log);
        replicas.add(replica);
        apply.start(state.executor());
        replica.start(io.executor());
        return replica;
    }

    static ReplicaAgent agent(ReplicaRuntime replica) throws Exception {
        var field = ReplicaRuntime.class.getDeclaredField("agent");
        field.setAccessible(true);
        return (ReplicaAgent) field.get(replica);
    }

    @Override
    public void close() throws Exception {
        for (ReplicaRuntime replica : replicas) {
            replica.stopAndDrain().toCompletableFuture().get(5, TimeUnit.SECONDS);
        }
        for (ApplyCoordinator apply : applies) {
            apply.close();
        }
        state.close();
        io.close();
        for (FileLogStorage log : logs) {
            log.close();
        }
    }
}
