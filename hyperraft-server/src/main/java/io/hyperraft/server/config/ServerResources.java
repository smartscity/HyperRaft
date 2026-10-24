package io.hyperraft.server.config;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.observability.metric.ExecutorQueueSource;
import io.hyperraft.observability.metric.ExecutorQueueSource.Lane;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;

import java.util.concurrent.ExecutorService;

/**
 * Composite owner of isolated protocol/I/O and state lanes, shared by every
 * hosted Group.
 */
public final class ServerResources implements AutoCloseable, ExecutorQueueSource {
    private final ManagedExecutor protocol;
    private final ManagedExecutor state;
    private final ManagedExecutor snapshots;
    private final ManagedExecutor administration;

    public ServerResources(NodeId nodeId, int stateStripes) {
        this(nodeId, stateStripes, false);
    }

    /**
     * Keeps the storage lease held until accepted protocol I/O has actually exited.
     */
    public ServerResources(NodeId nodeId, int stateStripes, boolean governed) {
        if (stateStripes < 1) {
            throw new IllegalArgumentException("stateStripes");
        }
        var factory = BoundedExecutorFactory.INSTANCE;
        protocol =
                factory.create(
                        new ExecutorSpec(
                                "hyperraft-" + nodeId.value(),
                                4,
                                4096,
                                governed ? ShutdownPolicy.DRAIN : ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
        state =
                factory.create(
                        new ExecutorSpec(
                                "hyperraft-" + nodeId.value() + "-state",
                                stateStripes,
                                stateStripes,
                                ShutdownPolicy.DRAIN));
        snapshots =
                factory.create(
                        new ExecutorSpec(
                                "hyperraft-" + nodeId.value() + "-snapshot",
                                2,
                                256,
                                ShutdownPolicy.DRAIN));
        administration = factory.create(new ExecutorSpec(
                "hyperraft-" + nodeId.value() + "-admin", 2, 256,
                ShutdownPolicy.DRAIN));
    }

    public ExecutorService executor() {
        return protocol.executor();
    }

    public ExecutorService stateExecutor() {
        return state.executor();
    }

    public ExecutorService snapshotExecutor() {
        return snapshots.executor();
    }

    public ExecutorService administrationExecutor() {
        return administration.executor();
    }

    @Override
    public void sample(Consumer consumer) {
        consumer.accept(Lane.PROTOCOL, protocol.queuedWork(), protocol.queueCapacity(),
                protocol.rejectedWork());
        consumer.accept(Lane.STATE, state.queuedWork(), state.queueCapacity(),
                state.rejectedWork());
        consumer.accept(Lane.SNAPSHOT, snapshots.queuedWork(), snapshots.queueCapacity(),
                snapshots.rejectedWork());
        consumer.accept(Lane.ADMIN, administration.queuedWork(),
                administration.queueCapacity(), administration.rejectedWork());
    }

    @Override
    public void close() {
        try {
            state.close();
        } finally {
            try {
                snapshots.close();
            } finally {
                try {
                    administration.close();
                } finally {
                    protocol.close();
                }
            }
        }
    }
}
