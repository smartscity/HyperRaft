package io.hyperraft.control.observation;

import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;

/**
 * Owns disposable inventory samples and one coalesced background refresh.
 *
 * <p>The fixed inventory bounds retained entries to 10,000 Groups. HTTP callers
 * only copy published values; one managed worker refreshes stale Groups without
 * blocking HTTP or mutation workers. Closing stops admission and publication.
 */
public final class ControlReadModel implements AutoCloseable {
    public static final Duration MAX_AGE = Duration.ofSeconds(30);
    private final ControlInventory inventory;
    private final InventorySource source;
    private final Clock clock;
    private final ManagedExecutor worker;
    private final Map<GroupId, ObservedGroup> samples = new HashMap<>();
    private RefreshState state = RefreshState.IDLE;

    private enum RefreshState {
        IDLE,
        REFRESHING,
        CLOSED
    }

    public ControlReadModel(ControlInventory inventory, InventorySource source) {
        this(inventory, source, Clock.systemUTC());
    }

    public ControlReadModel(ControlInventory inventory, InventorySource source, Clock clock) {
        this.inventory = Objects.requireNonNull(inventory, "inventory");
        this.source = Objects.requireNonNull(source, "source");
        this.clock = Objects.requireNonNull(clock, "clock");
        worker = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "hyperraft-control-observation", 1, 1,
                ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
    }

    /**
     * Returns current samples and coalesces a refresh when entries are older than five seconds.
     */
    public synchronized InventorySnapshot snapshot() {
        if (state == RefreshState.CLOSED) {
            throw new ControlFailure(ControlFailure.Code.STOPPED);
        }
        if (state == RefreshState.IDLE && inventory.groups().stream().anyMatch(this::needsRefresh)) {
            state = RefreshState.REFRESHING;
            try {
                worker.executor().execute(this::refresh);
            } catch (RejectedExecutionException rejected) {
                state = RefreshState.IDLE;
                throw new ControlFailure(ControlFailure.Code.BACKPRESSURE);
            }
        }
        return new InventorySnapshot(inventory, Map.copyOf(samples), clock.instant(), state == RefreshState.REFRESHING);
    }

    /**
     * Checks the configured Node inventory without scheduling observation work.
     */
    public boolean containsNode(NodeId nodeId) {
        return inventory.nodes().contains(nodeId);
    }

    private boolean needsRefresh(GroupId groupId) {
        ObservedGroup sample = samples.get(groupId);
        if (sample == null) {
            return true;
        }
        Duration age = Duration.between(sample.observedAt(), clock.instant());
        return age.isNegative() || age.compareTo(Duration.ofSeconds(5)) >= 0;
    }

    private void refresh() {
        try {
            for (GroupId group : inventory.groups()) {
                synchronized (this) {
                    if (state == RefreshState.CLOSED || Thread.currentThread().isInterrupted()) {
                        return;
                    }
                    if (!needsRefresh(group)) {
                        continue;
                    }
                }
                ObservedGroup value;
                try {
                    value = source.observe(group);
                    if (!group.equals(value.groupId())) {
                        throw new IllegalArgumentException("Group identity mismatch");
                    }
                } catch (RuntimeException unavailable) {
                    value = ObservedGroup.from(group, clock.instant(), inventory.nodes(), Map.of());
                }
                synchronized (this) {
                    if (state != RefreshState.CLOSED) {
                        samples.put(group, value);
                    }
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (this) {
                if (state != RefreshState.CLOSED) {
                    state = RefreshState.IDLE;
                }
            }
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            state = RefreshState.CLOSED;
        }
        worker.close();
        synchronized (this) {
            samples.clear();
        }
    }
}
