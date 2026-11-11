package io.hyperraft.runtime.state;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.observability.metric.StateObservation;

import java.util.ArrayList;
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
    private final ApplyGroupRoster roster;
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
        this(logs, appliers, stripeCount, maxEntriesPerDrain,
                maxQueuedQueriesPerGroup, logs.size());
    }

    /**
     * Reserves fixed mailbox capacity for runtime Group attachment.
     *
     * <p>The bound includes initially hosted Groups and every distinct Group
     * attached during this Server lifetime. No new State worker is created.
     */
    public ApplyCoordinator(
            Map<GroupId, LogStorage> logs,
            Map<GroupId, CommittedEntryApplier> appliers,
            int stripeCount,
            int maxEntriesPerDrain,
            int maxQueuedQueriesPerGroup,
            int maxHostedGroups) {
        this(logs, appliers, stripeCount, maxEntriesPerDrain,
                maxQueuedQueriesPerGroup, maxHostedGroups, StateObservation.disabled());
    }

    /**
     * Binds a non-authoritative batch observer to all initial and future Groups.
     */
    public ApplyCoordinator(
            Map<GroupId, LogStorage> logs,
            Map<GroupId, CommittedEntryApplier> appliers,
            int stripeCount,
            int maxEntriesPerDrain,
            int maxQueuedQueriesPerGroup,
            int maxHostedGroups,
            StateObservation observation) {
        Objects.requireNonNull(logs, "logs");
        Objects.requireNonNull(appliers, "appliers");
        if (stripeCount < 1
                || maxEntriesPerDrain < 1
                || maxQueuedQueriesPerGroup < 1
                || maxHostedGroups < 1
                || maxHostedGroups < logs.size()
                || !logs.keySet().equals(appliers.keySet())) {
            throw new IllegalArgumentException("Group logs/appliers or stripe count invalid");
        }
        roster = new ApplyGroupRoster(logs, appliers, stripeCount, maxEntriesPerDrain,
                observation);
        List<StateStripe> assembledStripes = new ArrayList<>();
        for (int index = 0; index < stripeCount; index++) {
            List<ApplyGroup> stripeGroups = roster.assigned(index);
            StateStripe stripe =
                    new StateStripe(
                            index,
                            stripeGroups.size(),
                            maxQueuedQueriesPerGroup,
                            Math.max(stripeGroups.size(), maxHostedGroups),
                            failure -> stripeGroups.forEach(group -> group.failExecutor(failure)),
                            observation);
            assembledStripes.add(stripe);
            roster.attach(index, stripe);
        }
        stripes = List.copyOf(assembledStripes);
    }

    /**
     * Attaches a new, initially unexposed Group to its existing State stripe.
     *
     * <p>The caller must complete recovery through {@link #restore(GroupId, long)}
     * before publishing a Replica or typed client route for this Group.
     */
    public synchronized void register(GroupId groupId, LogStorage log,
                                      CommittedEntryApplier applier) {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(log, "log");
        Objects.requireNonNull(applier, "applier");
        if (!started) {
            throw new IllegalStateException("State Groups are not started");
        }
        roster.register(groupId, log, applier,
                stripes.get(roster.stripeId(groupId)));
    }

    /**
     * Stops admission to one former Group; queued work observes STOPPED.
     */
    public synchronized void unregister(GroupId groupId) {
        roster.unregister(groupId);
    }

    /**
     * Withdraws a Group and waits asynchronously for earlier State work to retire.
     *
     * <p>The Server resource owner awaits this off State/protocol workers before
     * closing a persistent log. Replica storage work must be drained separately.
     * Group removal does not reclaim its lifetime mailbox reservation.
     */
    public synchronized java.util.concurrent.CompletionStage<Void> unregisterAndDrain(GroupId groupId) {
        return roster.unregister(groupId).minimalCompletionStage();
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
        roster.active(groupId).request();
    }

    /**
     * Captures one complete applied state on the Group's serial State stripe.
     */
    public CompletableFuture<SnapshotCapture> capture(
            GroupId groupId, SnapshotStateMachine machine) {
        return roster.active(groupId).capture(
                Objects.requireNonNull(machine, "SnapshotStateMachine"));
    }

    /**
     * Freezes apply and rejects local queries before installing a new Snapshot.
     */
    public CompletableFuture<Boolean> beginInstall(GroupId groupId, long snapshotIndex) {
        return roster.active(groupId).beginInstall(snapshotIndex);
    }

    /**
     * Installs prepared business state, then schedules any committed tail apply.
     */
    public CompletableFuture<Void> completeInstall(
            GroupId groupId, SnapshotStateMachine machine,
            SnapshotImage image, long index) {
        return roster.active(groupId).completeInstall(machine, image, index);
    }

    /**
     * Returns the Group's business apply adapter for serial startup replay.
     *
     * <p>Call before {@link #start(ExecutorService)} so replay cannot race with
     * normal apply or query execution.
     */
    public synchronized CommittedEntryApplier recoveryApplier(GroupId groupId) {
        if (started && !roster.recovering(groupId)) {
            throw new IllegalStateException("recovery after State stripes started");
        }
        return roster.require(groupId).applier();
    }

    /**
     * Hands the actually replayed index to its Group owner before scheduling.
     */
    public synchronized void restore(GroupId groupId, long replayedIndex) {
        if (started && !roster.recovering(groupId)) {
            throw new IllegalStateException("recovery after State stripes started");
        }
        roster.require(groupId).restore(replayedIndex);
        roster.restored(groupId);
    }

    public <R> CompletableFuture<R> query(
            GroupId groupId, Callable<R> callback, long deadlineNanos) {
        CommittedApply apply;
        try {
            apply = roster.active(groupId);
        } catch (IllegalArgumentException unavailable) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("UNKNOWN_GROUP"));
        }
        return apply.query(callback, deadlineNanos);
    }

    /**
     * Reserves local bounded result delivery before submitting the append.
     */
    public WriteApplication reserveWrite(GroupId group, long deadline,
                                         java.util.function.BooleanSupplier eligible) {
        return roster.require(group).reserveWrite(deadline, eligible);
    }

    /**
     * Signals local result owners after a Replica role, term or lifecycle change.
     * No committed Apply is cancelled and no client callback runs here.
     */
    public void invalidateWrites(GroupId groupId) {
        roster.require(groupId).invalidateWrites();
    }

    public ApplyView view(GroupId groupId) {
        return roster.active(groupId).view();
    }

    /**
     * Returns the last immutable progress published by this Group's State owner.
     */
    public io.hyperraft.transport.rpc.AdminReplicaState.Apply progress(GroupId groupId) {
        return roster.require(groupId).progress();
    }

    public int stripeCount() {
        return stripes.size();
    }

    /**
     * Returns bounded State mailbox reservations across the shared stripes.
     *
     * <p>Point-in-time observations may include an unpublished producer claim.
     */
    public int pendingStateWork() {
        return stripes.stream().mapToInt(StateStripe::pendingWork).sum();
    }

    public int stateWorkCapacity() {
        return stripes.stream().mapToInt(StateStripe::workCapacity).sum();
    }

    /**
     * Returns lifetime State mailbox and query credit admission rejections.
     */
    public long stateWorkRejections() {
        return stripes.stream().mapToLong(StateStripe::rejectedWork).sum();
    }

    @Override
    public synchronized void close() {
        stripes.forEach(StateStripe::quiesce);
        stripes.forEach(StateStripe::awaitStopped);
        roster.stop();
    }
}
