package io.hyperraft.runtime.state;

import io.hyperraft.tools.concurrent.mailbox.BatchMailbox;
import io.hyperraft.tools.concurrent.mailbox.DisruptorMailboxFactory;
import io.hyperraft.tools.concurrent.mailbox.MailboxSpec;
import io.hyperraft.observability.metric.StateObservation;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Executes a bounded batch of state work on one server-owned serial stripe.
 *
 * <p>Apply and query commands share ordering through a Disruptor mailbox.
 * The mailbox owns publication bounds; this stripe owns query credits, worker
 * lifecycle, and terminal rejection of work remaining at shutdown.
 */
final class StateStripe {
    private enum Lifecycle {
        NEW,
        RUNNING,
        STOPPING,
        STOPPED,
        FAILED
    }

    private final BatchMailbox<StateWork> queue;
    private final Semaphore queryCredits;
    private final Semaphore auxiliaryCredits;
    private final StateObservation observation;
    private final int maxGroups;
    private final int maxQueriesPerGroup;
    private final Consumer<Throwable> onFailure;
    private final AtomicLong rejectedWork = new AtomicLong();
    private final StateWorkSignal signal = new StateWorkSignal();
    private final CompletableFuture<Void> stopped = new CompletableFuture<>();
    private int registeredGroups;
    private volatile Lifecycle lifecycle = Lifecycle.NEW;
    private Future<?> worker;

    StateStripe(
            int stripeId, int groupCount, int maxQueriesPerGroup, Consumer<Throwable> onFailure) {
        this(stripeId, groupCount, maxQueriesPerGroup, groupCount, onFailure);
    }

    StateStripe(int stripeId, int groupCount, int maxQueriesPerGroup,
                int maxGroups, Consumer<Throwable> onFailure) {
        this(stripeId, groupCount, maxQueriesPerGroup, maxGroups, onFailure,
                StateObservation.disabled());
    }

    StateStripe(int stripeId, int groupCount, int maxQueriesPerGroup,
                int maxGroups, Consumer<Throwable> onFailure, StateObservation observation) {
        if (groupCount < 0 || maxGroups < Math.max(1, groupCount)
                || maxQueriesPerGroup < 1) {
            throw new IllegalArgumentException("invalid State stripe Group capacity");
        }
        int queries = Math.multiplyExact(groupCount, maxQueriesPerGroup);
        int auxiliaryCapacity = Math.multiplyExact(maxGroups, 2);
        queue =
                DisruptorMailboxFactory.INSTANCE.create(
                        new MailboxSpec(
                                "state-stripe-" + stripeId,
                                Math.addExact(Math.addExact(Math.multiplyExact(maxGroups, 2), auxiliaryCapacity),
                                        Math.multiplyExact(maxGroups, maxQueriesPerGroup)),
                                64));
        queryCredits = new Semaphore(queries);
        auxiliaryCredits = new Semaphore(auxiliaryCapacity);
        this.maxGroups = maxGroups;
        this.maxQueriesPerGroup = maxQueriesPerGroup;
        registeredGroups = groupCount;
        this.onFailure = onFailure;
        this.observation = observation;
    }

    /**
     * Reserves one bounded Group slot and its query credits before publication.
     *
     * <p>Slots remain reserved until Server restart so an accepted work item
     * cannot lose its mailbox capacity guarantee during Group removal.
     */
    synchronized void registerGroup() {
        if (!running() || registeredGroups >= maxGroups) {
            throw new IllegalStateException("State stripe Group capacity exhausted or stopped");
        }
        registeredGroups++;
        queryCredits.release(maxQueriesPerGroup);
    }

    synchronized void start(ExecutorService pool) {
        if (lifecycle != Lifecycle.NEW) {
            throw new IllegalStateException("State stripe already started or stopped");
        }
        lifecycle = Lifecycle.RUNNING;
        try {
            worker = pool.submit(this::run);
        } catch (RuntimeException failure) {
            lifecycle = Lifecycle.FAILED;
            queue.close();
            discardQueued();
            stopped.complete(null);
            throw failure;
        }
    }

    boolean offer(StateWork work) {
        if (!running() || !auxiliaryCredits.tryAcquire()) {
            rejectedWork.incrementAndGet();
            return false;
        }
        if (!queue.tryPublish(new AuxiliaryStateWork(work, auxiliaryCredits,
                observation, observation.queuedAt()))) {
            auxiliaryCredits.release();
            rejectedWork.incrementAndGet();
            return false;
        }
        signal.signal();
        return true;
    }

    /**
     * Uses the reserved slot of one Group's coalesced apply command.
     *
     * <p>Auxiliary work and queries have separate credits and cannot consume
     * these slots. CommittedApply owns the at-most-one pending invariant.
     */
    boolean offerApply(CommittedApply work) {
        boolean admitted = running() && queue.tryPublish(work);
        if (!admitted) {
            rejectedWork.incrementAndGet();
        } else {
            signal.signal();
        }
        return admitted;
    }

    <R> CompletableFuture<R> query(StateQuery<R> query) {
        if (!running()) {
            query.discard();
            return query.result();
        }
        if (!query.ready()) {
            return query.result();
        }
        if (!queryCredits.tryAcquire()) {
            rejectedWork.incrementAndGet();
            query.reject();
        } else {
            query.queued();
            if (!queue.tryPublish(query)) {
                rejectedWork.incrementAndGet();
                query.discard();
                if (running()) {
                    throw new IllegalStateException("bounded State query queue invariant violated");
                }
            } else {
                signal.signal();
            }
        }
        return query.result();
    }

    /**
     * Publishes one retirement barrier from a stopped Group's lifetime.
     *
     * <p>Each registered Group has a reserved slot independent of Apply, query
     * and auxiliary work. If shutdown has closed publication, callers wait for
     * the worker's terminal completion instead of treating rejection as drainage.
     */
    CompletableFuture<Void> retire(StateRetirement retirement) {
        if (!running()) {
            return stopped;
        }
        if (queue.tryPublish(retirement)) {
            signal.signal();
            return retirement.completion();
        }
        if (running()) {
            throw new IllegalStateException("bounded State retirement queue invariant violated");
        }
        return stopped;
    }

    void releaseQueryCredit() {
        queryCredits.release();
    }

    long queuedAt() {
        return observation.queuedAt();
    }

    void dequeued(long queuedAt) {
        observation.dequeued(queuedAt);
    }

    boolean running() {
        return lifecycle == Lifecycle.RUNNING;
    }

    /**
     * Returns reserved or published mailbox work without advancing the owner.
     */
    int pendingWork() {
        return queue.pending();
    }

    /**
     * Returns the fixed mailbox capacity for this State stripe.
     */
    int workCapacity() {
        return queue.specification().capacity();
    }

    /**
     * Returns lifetime mailbox and query credit admission rejections.
     */
    long rejectedWork() {
        return rejectedWork.get();
    }

    private void run() {
        signal.bind();
        try {
            while (running()) {
                if (Thread.interrupted()) {
                    throw new InterruptedException("State stripe interrupted");
                }
                if (queue.drain(this::execute) == 0) {
                    if (running()) {
                        signal.awaitWork();
                    }
                }
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            if (running()) {
                fail(failure);
            }
        } catch (Throwable failure) {
            fail(failure);
        } finally {
            try {
                synchronized (this) {
                    if (lifecycle != Lifecycle.FAILED) {
                        lifecycle = Lifecycle.STOPPED;
                    }
                    queue.close();
                    discardQueued();
                }
            } finally {
                signal.clear();
                stopped.complete(null);
            }
        }
    }

    private void execute(StateWork work) {
        if (!running()) {
            work.discard();
        } else if (Thread.currentThread().isInterrupted()) {
            work.discard();
            fail(new InterruptedException("State stripe interrupted"));
        } else {
            work.execute();
        }
    }

    private synchronized void fail(Throwable failure) {
        lifecycle = Lifecycle.FAILED;
        onFailure.accept(failure);
    }

    synchronized void quiesce() {
        if (lifecycle != Lifecycle.FAILED && lifecycle != Lifecycle.STOPPED) {
            lifecycle = Lifecycle.STOPPING;
        }
        queue.close();
        signal.signal();
        if (worker == null) {
            discardQueued();
            lifecycle = Lifecycle.STOPPED;
            stopped.complete(null);
        }
    }

    void awaitStopped() {
        if (worker == null) {
            return;
        }
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    worker.get();
                    return;
                } catch (InterruptedException failure) {
                    interrupted = true;
                } catch (ExecutionException failure) {
                    return;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void discardQueued() {
        while (queue.drain(StateWork::discard) != 0) {
            // Drain accepted work after publication has quiesced.
        }
    }
}
