package io.hyperraft.runtime.snapshot;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotStorage;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;

/**
 * Server-composed manual Snapshot admission over shared bounded storage workers.
 *
 * <p>Each Group owns at most one pending capture. Shutdown stops admission and
 * waits for accepted captures before State stripes and the I/O pool close.
 */
public final class SnapshotService implements AutoCloseable {
    private final ApplyCoordinator apply;
    private final Map<GroupId, SnapshotGroup> groups;
    private volatile ExecutorService io;
    private volatile boolean closed;

    public SnapshotService(ApplyCoordinator apply,
                           Map<GroupId, SnapshotStateMachine> machines,
                           Map<GroupId, SnapshotStorage> stores,
                           Map<GroupId, LogStorage> logs) {
        this(apply, machines, stores, logs, Map.of());
    }

    /**
     * Assembles capture with the bootstrap configuration for legacy Groups.
     * Persisted Snapshot and log membership supersede this bootstrap value.
     */
    public SnapshotService(ApplyCoordinator apply,
                           Map<GroupId, SnapshotStateMachine> machines,
                           Map<GroupId, SnapshotStorage> stores,
                           Map<GroupId, LogStorage> logs,
                           Map<GroupId, GroupMembership> bootstrapMemberships) {
        this(apply, machines, stores, logs, bootstrapMemberships, Map.of());
    }

    /**
     * Binds each Replica's membership owner before the Snapshot compacts its log.
     */
    public SnapshotService(ApplyCoordinator apply,
                           Map<GroupId, SnapshotStateMachine> machines,
                           Map<GroupId, SnapshotStorage> stores,
                           Map<GroupId, LogStorage> logs,
                           Map<GroupId, GroupMembership> bootstrapMemberships,
                           Map<GroupId, BiConsumer<GroupMembership, Long>> baselines) {
        this.apply = Objects.requireNonNull(apply, "apply");
        Map<GroupId, SnapshotGroup> assembled = new HashMap<>();
        for (var entry : machines.entrySet()) {
            GroupId group = entry.getKey();
            assembled.put(group, new SnapshotGroup(group, entry.getValue(),
                    Objects.requireNonNull(stores.get(group), "SnapshotStorage"),
                    Objects.requireNonNull(logs.get(group), "LogStorage"),
                    bootstrapMemberships.get(group), baselines.get(group)));
        }
        groups = Map.copyOf(assembled);
    }

    public synchronized void start(ExecutorService executor) {
        if (closed || io != null) {
            throw new IllegalStateException("Snapshot service already started or stopped");
        }
        io = Objects.requireNonNull(executor, "executor");
    }

    /**
     * Manually requests a durable Group Snapshot at a complete applied position.
     */
    public synchronized CompletableFuture<SnapshotDescriptor> capture(GroupId groupId) {
        SnapshotGroup group = groups.get(groupId);
        ExecutorService worker = io;
        if (group == null) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("Group has no Snapshot capability"));
        }
        if (closed || worker == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Snapshot service stopped"));
        }
        return group.capture(apply, worker);
    }

    @Override
    public synchronized void close() {
        closed = true;
        for (SnapshotGroup group : groups.values()) {
            CompletableFuture<SnapshotDescriptor> pending = group.pending();
            if (pending != null) {
                try {
                    pending.join();
                } catch (RuntimeException ignored) {
                    // The caller's future retains the typed failure.
                }
            }
        }
    }
}
