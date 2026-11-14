package io.hyperraft.runtime.replica;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.locks.LockSupport;

/**
 * Owns one execution generation and its non-cancellable exit proof.
 *
 * <p>Restart creates another owner rather than reviving tickets from this one.
 * Closing never waits for a Replica or I/O. Terminal completion requires active
 * duty exit and, in independent mode, actual task exit.
 */
final class ReplicaDispatchGeneration {
    enum Mode {
        INDEPENDENT, DRIVEN
    }
    private enum State {
        RUNNING, STOPPING, TERMINATED
    }
    private enum Task {
        NONE, SUBMITTED, RUNNING, EXITED
    }

    private final Mode mode;
    private final ReplicaSchedule schedule;
    private final Runnable wakeup;
    private final CompletableFuture<Void> exited = new CompletableFuture<>();
    private final CompletionStage<Void> termination = exited.minimalCompletionStage();
    private volatile Thread worker;
    private Thread dutyOwner;
    private State state = State.RUNNING;
    private Task task = Task.NONE;
    private boolean activeDuty;

    ReplicaDispatchGeneration(Mode mode, Runnable wakeup) {
        this.mode = mode;
        this.wakeup = mode == Mode.INDEPENDENT ? this::wakeWorker : wakeup;
        schedule = new ReplicaSchedule(this.wakeup);
    }

    Mode mode() {
        return mode;
    }

    void attach(List<ReplicaRuntime> replicas) {
        try {
            for (ReplicaRuntime replica : replicas) {
                add(replica);
            }
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    void add(ReplicaRuntime replica) {
        ReplicaSchedule.Ticket ticket = schedule.add(replica);
        try {
            replica.bindReady(ticket);
            if (!running()) {
                throw new IllegalStateException("dispatch generation is closing");
            }
            ticket.run();
        } catch (RuntimeException | Error failure) {
            schedule.remove(replica);
            replica.unbindReady(ticket);
            throw failure;
        }
    }

    void remove(ReplicaRuntime replica) {
        ReplicaSchedule.Ticket ticket = schedule.remove(replica);
        if (ticket != null) {
            replica.unbindReady(ticket);
        }
    }

    void start(ExecutorService executor) {
        synchronized (this) {
            if (state != State.RUNNING || task != Task.NONE || mode != Mode.INDEPENDENT) {
                throw new IllegalStateException("dispatch generation cannot start");
            }
            task = Task.SUBMITTED;
        }
        try {
            executor.submit(this::run);
        } catch (RuntimeException | Error failure) {
            synchronized (this) {
                task = Task.EXITED;
            }
            close();
            throw failure;
        }
    }

    int doWork(int maxTurns, long deadlineNanos) {
        if (maxTurns < 1) {
            throw new IllegalArgumentException("positive Replica turn limit required");
        }
        if (!enterDuty()) {
            return 0;
        }
        try {
            int progress = 0;
            for (int count = 0; count < maxTurns && running(); count++) {
                long now = System.nanoTime();
                if (now >= deadlineNanos) {
                    break;
                }
                ReplicaSchedule.Ticket ticket = schedule.claim(now);
                if (ticket == null) {
                    break;
                }
                ReplicaRuntime replica = ticket.replica();
                boolean worked = replica.step();
                long next = replica.nextDeadlineNanos();
                schedule.finish(ticket, worked, next, replica.running());
                if (worked) {
                    progress++;
                }
            }
            return progress;
        } finally {
            synchronized (this) {
                activeDuty = false;
                dutyOwner = null;
            }
            completeExit();
        }
    }

    private synchronized boolean enterDuty() {
        if (state != State.RUNNING) {
            return false;
        }
        if (activeDuty) {
            throw new IllegalStateException("dispatch generation already has a duty caller");
        }
        activeDuty = true;
        dutyOwner = Thread.currentThread();
        return true;
    }

    synchronized boolean onOwnerThread() {
        return worker == Thread.currentThread() || dutyOwner == Thread.currentThread();
    }

    synchronized boolean running() {
        return state == State.RUNNING;
    }

    long nextDeadlineNanos(long now) {
        return running() ? schedule.nextDeadlineNanos(now) : Long.MAX_VALUE;
    }

    CompletionStage<Void> termination() {
        return termination;
    }

    boolean terminated() {
        return exited.isDone();
    }

    void close() {
        synchronized (this) {
            if (state == State.TERMINATED) {
                return;
            }
            state = State.STOPPING;
        }
        for (ReplicaSchedule.Ticket ticket : schedule.close()) {
            ticket.replica().unbindReady(ticket);
        }
        try {
            wakeup.run();
        } finally {
            completeExit();
        }
    }

    private void run() {
        worker = Thread.currentThread();
        synchronized (this) {
            task = Task.RUNNING;
        }
        try {
            while (running() && !Thread.currentThread().isInterrupted()) {
                doWork(16, System.nanoTime() + 250_000L);
                long now = System.nanoTime();
                long next = nextDeadlineNanos(now);
                if (next == Long.MAX_VALUE) {
                    if (running()) {
                        LockSupport.park(this);
                    }
                } else if (next > now && running()) {
                    LockSupport.parkNanos(this, next - now);
                }
            }
        } finally {
            close();
            worker = null;
            synchronized (this) {
                task = Task.EXITED;
            }
            completeExit();
        }
    }

    private void wakeWorker() {
        LockSupport.unpark(worker);
    }

    private void completeExit() {
        boolean complete;
        synchronized (this) {
            complete = state == State.STOPPING && !activeDuty
                    && (task == Task.NONE || task == Task.EXITED);
            if (complete) {
                state = State.TERMINATED;
            }
        }
        if (complete) {
            exited.complete(null);
        }
    }
}
