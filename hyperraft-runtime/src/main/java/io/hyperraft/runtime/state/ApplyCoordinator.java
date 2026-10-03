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
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.time.Duration;

/** Coalesces commit notifications into at most one queued or active item per Group. */
public final class ApplyCoordinator implements AutoCloseable {
    private final Map<GroupId, ApplyGroup> groups;
    private final List<ArrayBlockingQueue<Object>> queues;
    private final List<Semaphore> queryCredits;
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
        this(logs, appliers, stripeCount, maxEntriesPerDrain, slowApplyThreshold, 256);
    }

    public ApplyCoordinator(Map<GroupId, LogStorage> logs,
                            Map<GroupId, CommittedEntryApplier> appliers,
                            int stripeCount, int maxEntriesPerDrain,
                            Duration slowApplyThreshold, int maxQueuedQueriesPerGroup) {
        Objects.requireNonNull(logs, "logs");
        Objects.requireNonNull(appliers, "appliers");
        Objects.requireNonNull(slowApplyThreshold, "slowApplyThreshold");
        if (logs.isEmpty() || stripeCount < 1 || maxEntriesPerDrain < 1
                || maxQueuedQueriesPerGroup < 1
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
        List<ArrayBlockingQueue<Object>> bounded = new ArrayList<>(stripeCount);
        List<Semaphore> credits = new ArrayList<>(stripeCount);
        for (int stripe = 0; stripe < stripeCount; stripe++) {
            bounded.add(new ArrayBlockingQueue<>(Math.max(1,
                    Math.multiplyExact(counts[stripe], maxQueuedQueriesPerGroup + 1))));
            credits.add(new Semaphore(Math.multiplyExact(counts[stripe],
                    maxQueuedQueriesPerGroup)));
        }
        queues = List.copyOf(bounded);
        queryCredits = List.copyOf(credits);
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

    /** Enqueues a business read on the same Group stripe as committed apply. */
    public <R> CompletableFuture<R> query(GroupId groupId, Callable<R> callback,
                                           long deadlineNanos) {
        ApplyGroup group = groups.get(groupId);
        if (group == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("UNKNOWN_GROUP"));
        }
        if (!accepting || group.status == ApplyStatus.STOPPED) {
            return CompletableFuture.failedFuture(new IllegalStateException("SERVER_STOPPED"));
        }
        if (group.status == ApplyStatus.APPLY_FAILED) {
            return CompletableFuture.failedFuture(new IllegalStateException("APPLY_FAILED"));
        }
        QueryWork<R> work = new QueryWork<>(group, callback, deadlineNanos,
                new CompletableFuture<>());
        ArrayBlockingQueue<Object> queue = queues.get(group.stripe);
        Semaphore credits = queryCredits.get(group.stripe);
        if (!credits.tryAcquire()) {
            return CompletableFuture.failedFuture(new RejectedExecutionException("BACKPRESSURE"));
        }
        if (!queue.offer(work)) {
            credits.release();
            return CompletableFuture.failedFuture(new RejectedExecutionException("BACKPRESSURE"));
        }
        return work.result;
    }

    private void executeStripe(int stripe) {
        ArrayBlockingQueue<Object> queue = queues.get(stripe);
        try {
            while (accepting) {
                Object work = queue.poll(10, TimeUnit.MILLISECONDS);
                if (work == null) {
                    continue;
                }
                if (work instanceof QueryWork<?> query) {
                    queryCredits.get(query.group.stripe).release();
                    executeQuery(query);
                    continue;
                }
                ApplyGroup group = (ApplyGroup) work;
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
        } finally {
            Object work;
            while ((work = queue.poll()) != null) {
                if (work instanceof QueryWork<?> query) {
                    queryCredits.get(query.group.stripe).release();
                    query.result.completeExceptionally(
                            new IllegalStateException("SERVER_STOPPED"));
                } else {
                    ((ApplyGroup) work).pending.set(false);
                    pendingGroups.decrementAndGet();
                }
            }
        }
    }

    private <R> void executeQuery(QueryWork<R> work) {
        if (work.result.isDone()) return;
        if (!accepting || work.group.status == ApplyStatus.STOPPED) {
            work.result.completeExceptionally(new IllegalStateException("SERVER_STOPPED"));
        } else if (work.group.status == ApplyStatus.APPLY_FAILED) {
            work.result.completeExceptionally(new IllegalStateException("APPLY_FAILED"));
        } else if (System.nanoTime() >= work.deadlineNanos) {
            work.result.completeExceptionally(new IllegalStateException("TIMEOUT"));
        } else {
            try {
                R value = stateExecutor.query(work.callback);
                if (System.nanoTime() >= work.deadlineNanos) {
                    work.result.completeExceptionally(new IllegalStateException("TIMEOUT"));
                } else {
                    work.result.complete(value);
                }
            } catch (Exception failure) {
                work.result.completeExceptionally(failure);
            } catch (Error failure) {
                work.result.completeExceptionally(failure);
                throw failure;
            }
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

    private record QueryWork<R>(ApplyGroup group, Callable<R> callback,
                                long deadlineNanos, CompletableFuture<R> result) { }
}
