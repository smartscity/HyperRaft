package io.hyperraft.runtime.state;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Owns one bounded serial queue on the Server's shared State execution pool. */
final class StateStripe {
    private enum Lifecycle {
        NEW, RUNNING, STOPPING, STOPPED, FAILED
    }

    private final ArrayBlockingQueue<StateWork> queue;
    private final Semaphore queryCredits;
    private final Consumer<Throwable> onFailure;
    private volatile Lifecycle lifecycle = Lifecycle.NEW;
    private Future<?> worker;

    StateStripe(int groupCount, int maxQueriesPerGroup, Consumer<Throwable> onFailure) {
        int queries = Math.multiplyExact(groupCount, maxQueriesPerGroup);
        queue = new ArrayBlockingQueue<>(Math.max(1, Math.addExact(groupCount, queries)));
        queryCredits = new Semaphore(queries);
        this.onFailure = onFailure;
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
            discardQueued();
            throw failure;
        }
    }

    synchronized boolean offer(StateWork work) {
        return running() && queue.offer(work);
    }

    synchronized <R> CompletableFuture<R> query(StateQuery<R> query) {
        if (!running()) {
            query.discard();
            return query.result();
        }
        if (!query.ready()) {
            return query.result();
        }
        if (!queryCredits.tryAcquire()) {
            query.reject();
        } else {
            query.queued();
            if (!queue.offer(query)) {
                query.discard();
                throw new IllegalStateException("bounded State query queue invariant violated");
            }
        }
        return query.result();
    }

    void releaseQueryCredit() {
        queryCredits.release();
    }

    boolean running() {
        return lifecycle == Lifecycle.RUNNING;
    }

    private void run() {
        try {
            while (running()) {
                StateWork work = queue.poll(10, TimeUnit.MILLISECONDS);
                if (work != null) {
                    work.execute();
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
            synchronized (this) {
                if (lifecycle != Lifecycle.FAILED) {
                    lifecycle = Lifecycle.STOPPED;
                }
                discardQueued();
            }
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
        if (worker == null) {
            discardQueued();
            lifecycle = Lifecycle.STOPPED;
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
        StateWork work;
        while ((work = queue.poll()) != null) {
            work.discard();
        }
    }
}
