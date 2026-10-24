package io.hyperraft.runtime.snapshot;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.observability.metric.SnapshotObservation;
import io.hyperraft.observability.metric.SnapshotObservation.Failure;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotFailure;
import io.hyperraft.storage.snapshot.SnapshotStorage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;

/**
 * Server-composed manual Snapshot admission over shared bounded storage workers.
 *
 * <p>Each local Replica, keyed by GroupId within this Node, owns at most one pending capture. Shutdown stops admission and
 * waits for accepted captures before State stripes and the I/O pool close.
 */
public final class SnapshotService implements AutoCloseable {
    private final ApplyCoordinator apply;
    private final Map<GroupId, SnapshotGroup> groups;
    private final SnapshotObservation observation;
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
        this(apply, machines, stores, logs, bootstrapMemberships, baselines,
                SnapshotObservation.disabled());
    }

    /**
     * Binds capture completion telemetry without changing Snapshot ownership.
     */
    public SnapshotService(ApplyCoordinator apply,
                           Map<GroupId, SnapshotStateMachine> machines,
                           Map<GroupId, SnapshotStorage> stores,
                           Map<GroupId, LogStorage> logs,
                           Map<GroupId, GroupMembership> bootstrapMemberships,
                           Map<GroupId, BiConsumer<GroupMembership, Long>> baselines,
                           SnapshotObservation observation) {
        this.apply = Objects.requireNonNull(apply, "apply");
        this.observation = Objects.requireNonNull(observation, "observation");
        Map<GroupId, SnapshotGroup> assembled = new LinkedHashMap<>();
        for (var entry : machines.entrySet()) {
            GroupId group = entry.getKey();
            assembled.put(group, new SnapshotGroup(group, entry.getValue(),
                    Objects.requireNonNull(stores.get(group), "SnapshotStorage"),
                    Objects.requireNonNull(logs.get(group), "LogStorage"),
                    bootstrapMemberships.get(group), baselines.get(group)));
        }
        groups = assembled;
    }

    /**
     * Registers one recovered, locally hosted Snapshot-capable Group.
     *
     * <p>The caller publishes the Replica for peer traffic only after this
     * registration succeeds. The Group's capture runs on existing State and
     * Snapshot workers and retains the usual one-capture bound.
     */
    public synchronized void register(GroupId groupId, SnapshotStateMachine machine,
                                      SnapshotStorage store, LogStorage log,
                                      GroupMembership bootstrap,
                                      BiConsumer<GroupMembership, Long> baseline) {
        if (closed || io == null || groups.containsKey(groupId)) {
            throw new IllegalStateException("Snapshot Group already present or service stopped");
        }
        groups.put(groupId, new SnapshotGroup(groupId,
                Objects.requireNonNull(machine, "SnapshotStateMachine"),
                Objects.requireNonNull(store, "SnapshotStorage"),
                Objects.requireNonNull(log, "LogStorage"), bootstrap, baseline));
    }

    /**
     * Waits for accepted capture before withdrawing one former local Group.
     */
    public synchronized void unregister(GroupId groupId) {
        SnapshotGroup group = groups.remove(groupId);
        if (group != null) {
            CompletableFuture<SnapshotDescriptor> pending = group.pending();
            if (pending != null) {
                try {
                    pending.join();
                } catch (RuntimeException ignored) {
                    // The capture caller already owns its explicit failure.
                }
            }
        }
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
        long started = System.nanoTime();
        CompletableFuture<SnapshotDescriptor> result = group.capture(apply, worker);
        result.whenComplete((descriptor, error) -> {
            long elapsed = System.nanoTime() - started;
            if (error == null) {
                observation.completed(descriptor.payloadLength(), elapsed);
            } else {
                Throwable cause = error instanceof java.util.concurrent.CompletionException
                        ? error.getCause() : error;
                Failure reason = cause instanceof SnapshotFailure snapshotFailure
                        ? switch (snapshotFailure.reason()) {
                            case IO_FAILURE -> Failure.STORAGE_IO;
                            case CORRUPT_SNAPSHOT, UNSUPPORTED_VERSION -> Failure.CORRUPTION;
                            default -> Failure.INTERNAL;
                        }
                        : Failure.INTERNAL;
                observation.failed(reason, elapsed);
            }
        });
        return result;
    }

    /**
     * Reads the locally durable descriptor without opening Snapshot payload bytes.
     *
     * <p>Callers must run this blocking storage read on a shared Admin or I/O
     * worker, never on a Raft protocol owner.
     */
    public synchronized Optional<SnapshotDescriptor> latest(GroupId groupId) {
        SnapshotGroup group = groups.get(groupId);
        if (group == null) {
            return Optional.empty();
        }
        return group.latest();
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
