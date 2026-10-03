package io.hyperraft.runtime.state;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.storage.log.LogStorage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * Facade for Group apply commands and their shared serial execution stripes.
 */
public final class ApplyCoordinator implements AutoCloseable {
    private final Map<GroupId, CommittedApply> groups;
    private final List<StateStripe> stripes;
    private boolean started;

    public ApplyCoordinator(
            Map<GroupId, LogStorage> logs,
            Map<GroupId, CommittedEntryApplier> appliers,
            int stripeCount) {
        this(logs, appliers, stripeCount, 64, 256);
    }

    public ApplyCoordinator(
            Map<GroupId, LogStorage> logs,
            Map<GroupId, CommittedEntryApplier> appliers,
            int stripeCount,
            int maxEntriesPerDrain) {
        this(logs, appliers, stripeCount, maxEntriesPerDrain, 256);
    }

    public ApplyCoordinator(
            Map<GroupId, LogStorage> logs,
            Map<GroupId, CommittedEntryApplier> appliers,
            int stripeCount,
            int maxEntriesPerDrain,
            int maxQueuedQueriesPerGroup) {
        Objects.requireNonNull(logs, "logs");
        Objects.requireNonNull(appliers, "appliers");
        if (logs.isEmpty()
                || stripeCount < 1
                || maxEntriesPerDrain < 1
                || maxQueuedQueriesPerGroup < 1
                || !logs.keySet().equals(appliers.keySet())) {
            throw new IllegalArgumentException("Group logs/appliers or stripe count invalid");
        }
        List<List<ApplyGroup>> assigned = new ArrayList<>(stripeCount);
        for (int stripe = 0; stripe < stripeCount; stripe++) {
            assigned.add(new ArrayList<>());
        }
        for (var entry : logs.entrySet()) {
            int stripe = Math.floorMod(entry.getKey().hashCode(), stripeCount);
            assigned.get(stripe)
                    .add(
                            new ApplyGroup(
                                    entry.getKey(),
                                    entry.getValue(),
                                    appliers.get(entry.getKey()),
                                    stripe));
        }
        List<StateStripe> assembledStripes = new ArrayList<>();
        Map<GroupId, CommittedApply> assembledGroups = new HashMap<>();
        for (List<ApplyGroup> stripeGroups : assigned) {
            StateStripe stripe =
                    new StateStripe(
                            assembledStripes.size(),
                            stripeGroups.size(),
                            maxQueuedQueriesPerGroup,
                            failure -> stripeGroups.forEach(group -> group.failExecutor(failure)));
            assembledStripes.add(stripe);
            for (ApplyGroup group : stripeGroups) {
                assembledGroups.put(
                        group.groupId(), new CommittedApply(group, stripe, maxEntriesPerDrain));
            }
        }
        groups = Map.copyOf(assembledGroups);
        stripes = List.copyOf(assembledStripes);
    }

    public synchronized void start(ExecutorService executionPool) {
        if (started) {
            throw new IllegalStateException("ApplyCoordinator already started");
        }
        Objects.requireNonNull(executionPool, "executionPool");
        started = true;
        try {
            for (StateStripe stripe : stripes) {
                stripe.start(executionPool);
            }
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    public void request(GroupId groupId) {
        require(groupId).request();
    }

    /**
     * Captures one complete applied state on the Group's serial State stripe.
     */
    public CompletableFuture<SnapshotCapture> capture(
            GroupId groupId, SnapshotStateMachine machine) {
        return require(groupId).capture(Objects.requireNonNull(machine, "SnapshotStateMachine"));
    }

    /**
     * Freezes apply and rejects local queries before installing a new Snapshot.
     */
    public CompletableFuture<Boolean> beginInstall(GroupId groupId, long snapshotIndex) {
        return require(groupId).beginInstall(snapshotIndex);
    }

    /**
     * Installs prepared business state, then schedules any committed tail apply.
     */
    public CompletableFuture<Void> completeInstall(
            GroupId groupId, SnapshotStateMachine machine,
            SnapshotImage image, long index) {
        return require(groupId).completeInstall(machine, image, index);
    }

    /**
     * Returns the Group's business apply adapter for serial startup replay.
     *
     * <p>Call before {@link #start(ExecutorService)} so replay cannot race with
     * normal apply or query execution.
     */
    public synchronized CommittedEntryApplier recoveryApplier(GroupId groupId) {
        if (started) {
            throw new IllegalStateException("recovery after State stripes started");
        }
        return require(groupId).applier();
    }

    /**
     * Hands the actually replayed index to its Group owner before scheduling.
     */
    public synchronized void restore(GroupId groupId, long replayedIndex) {
        if (started) {
            throw new IllegalStateException("recovery after State stripes started");
        }
        require(groupId).restore(replayedIndex);
    }

    public <R> CompletableFuture<R> query(
            GroupId groupId, Callable<R> callback, long deadlineNanos) {
        CommittedApply apply = groups.get(groupId);
        if (apply == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("UNKNOWN_GROUP"));
        }
        return apply.query(callback, deadlineNanos);
    }

    public ApplyView view(GroupId groupId) {
        return require(groupId).view();
    }

    public int stripeCount() {
        return stripes.size();
    }

    private CommittedApply require(GroupId groupId) {
        CommittedApply group = groups.get(groupId);
        if (group == null) {
            throw new IllegalArgumentException("UNKNOWN_GROUP: " + groupId);
        }
        return group;
    }

    @Override
    public synchronized void close() {
        stripes.forEach(StateStripe::quiesce);
        stripes.forEach(StateStripe::awaitStopped);
        groups.values().forEach(CommittedApply::stop);
    }
}
