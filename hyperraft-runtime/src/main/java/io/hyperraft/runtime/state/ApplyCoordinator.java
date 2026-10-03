package io.hyperraft.runtime.state;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.storage.log.LogStorage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.time.Duration;

/** Coalesces commit notifications into at most one queued or active item per Group. */
public final class ApplyCoordinator implements AutoCloseable {
    private final Map<GroupId, ApplyGroup> groups;
    private final List<ArrayBlockingQueue<ApplyGroup>> queues;
    private final StateExecutor stateExecutor = new StateExecutor();
    private final int maxEntriesPerDrain;
    private final long slowApplyThresholdNanos;
    private final List<Future<?>> workers = new ArrayList<>();
    private final AtomicInteger pendingGroups = new AtomicInteger();
    private final AtomicInteger maxPendingGroups = new AtomicInteger();
    private final AtomicLong enqueuedGroups = new AtomicLong();
    private volatile boolean accepting;
    private boolean started;

    public ApplyCoordinator(Map<GroupId, LogStorage> logs,
                            Map<GroupId, CommittedEntryApplier> appliers,
                            int stripeCount) {
        this(logs, appliers, stripeCount, 64, Duration.ofMillis(100));
    }

    public ApplyCoordinator(Map<GroupId, LogStorage> logs,
                            Map<GroupId, CommittedEntryApplier> appliers,
                            int stripeCount, int maxEntriesPerDrain,
                            Duration slowApplyThreshold) {
        Objects.requireNonNull(logs, "logs");
        Objects.requireNonNull(appliers, "appliers");
        Objects.requireNonNull(slowApplyThreshold, "slowApplyThreshold");
        if (logs.isEmpty() || stripeCount < 1 || maxEntriesPerDrain < 1
                || slowApplyThreshold.isZero() || slowApplyThreshold.isNegative()
                || !logs.keySet().equals(appliers.keySet())) {
            throw new IllegalArgumentException("Group logs/appliers or stripe count invalid");
        }
        this.maxEntriesPerDrain = maxEntriesPerDrain;
        this.slowApplyThresholdNanos = slowApplyThreshold.toNanos();
        Map<GroupId, ApplyGroup> assembled = new HashMap<>();
        int[] counts = new int[stripeCount];
        for (var entry : logs.entrySet()) {
            int stripe = Math.floorMod(entry.getKey().hashCode(), stripeCount);
            assembled.put(entry.getKey(), new ApplyGroup(entry.getKey(), entry.getValue(),
                    appliers.get(entry.getKey()), stripe));
            counts[stripe]++;
        }
        groups = Map.copyOf(assembled);
        List<ArrayBlockingQueue<ApplyGroup>> bounded = new ArrayList<>(stripeCount);
        for (int stripe = 0; stripe < stripeCount; stripe++) {
            bounded.add(new ArrayBlockingQueue<>(Math.max(1, counts[stripe])));
        }
        queues = List.copyOf(bounded);
    }

    public synchronized void start(ExecutorService executionPool) {
        if (started) {
            throw new IllegalStateException("ApplyCoordinator already started");
        }
        Objects.requireNonNull(executionPool, "executionPool");
        started = true;
        accepting = true;
        try {
            for (int stripe = 0; stripe < queues.size(); stripe++) {
                int selected = stripe;
                workers.add(executionPool.submit(() -> executeStripe(selected)));
            }
        } catch (RuntimeException exception) {
            accepting = false;
            throw exception;
        }
    }

    public void request(GroupId groupId) {
        ApplyGroup group = groups.get(groupId);
        if (group == null) {
            throw new IllegalArgumentException("UNKNOWN_GROUP: " + groupId);
        }
        if (!accepting || group.status != ApplyStatus.RUNNING
                || group.log.commitIndex() <= group.appliedIndex
                || !group.pending.compareAndSet(false, true)) {
            return;
        }
        int count = pendingGroups.incrementAndGet();
        maxPendingGroups.accumulateAndGet(count, Math::max);
        if (!queues.get(group.stripe).offer(group)) {
            pendingGroups.decrementAndGet();
            group.pending.set(false);
            throw new IllegalStateException("bounded apply queue invariant violated");
        }
        enqueuedGroups.incrementAndGet();
    }

    private void executeStripe(int stripe) {
        ArrayBlockingQueue<ApplyGroup> queue = queues.get(stripe);
        try {
            while (accepting) {
                ApplyGroup group = queue.poll(10, TimeUnit.MILLISECONDS);
                if (group == null) {
                    continue;
                }
                stateExecutor.applyCommitted(group, () -> accepting,
                        maxEntriesPerDrain, slowApplyThresholdNanos);
                group.pending.set(false);
                pendingGroups.decrementAndGet();
                if (accepting && group.status == ApplyStatus.RUNNING
                        && group.log.commitIndex() > group.appliedIndex) {
                    request(group.groupId);
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            if (accepting) {
                failStripe(stripe, exception);
            }
        } catch (Throwable exception) {
            failStripe(stripe, exception);
        }
    }

    private void failStripe(int stripe, Throwable cause) {
        for (ApplyGroup group : groups.values()) {
            if (group.stripe == stripe && group.status == ApplyStatus.RUNNING) {
                group.fail(group.appliedIndex + 1, "STATE_EXECUTOR_FAILURE", cause);
            }
        }
    }

    public ApplyView view(GroupId groupId) {
        ApplyGroup group = groups.get(groupId);
        if (group == null) {
            throw new IllegalArgumentException("UNKNOWN_GROUP: " + groupId);
        }
        return group.view();
    }

    public int stripeCount() {
        return queues.size();
    }

    public int maxPendingGroups() {
        return maxPendingGroups.get();
    }

    public int pendingGroups() {
        return pendingGroups.get();
    }

    public long enqueuedGroups() {
        return enqueuedGroups.get();
    }

    @Override
    public synchronized void close() {
        accepting = false;
        boolean interrupted = false;
        for (Future<?> worker : workers) {
            while (true) {
                try {
                    worker.get();
                    break;
                } catch (InterruptedException exception) {
                    interrupted = true;
                } catch (ExecutionException exception) {
                    break;
                }
            }
        }
        for (ApplyGroup group : groups.values()) {
            group.stop();
        }
        pendingGroups.set(0);
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
