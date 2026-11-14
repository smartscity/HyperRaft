package io.hyperraft.runtime.replica;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;

/**
 * Owns one deduplicated ready ticket and one indexed timer per Replica lifetime.
 *
 * <p>Producer signals and the sole consumer share only short state transitions.
 * No Replica method, external wake callback or owner lock is entered under this
 * monitor. Timer removal is logarithmic; idle Replicas are never scanned.
 */
final class ReplicaSchedule {
    private final IdentityHashMap<ReplicaRuntime, Ticket> tickets = new IdentityHashMap<>();
    private final ArrayList<Ticket> timers = new ArrayList<>();
    private final Runnable wakeup;
    private Ticket first;
    private Ticket last;
    private boolean closed;

    ReplicaSchedule(Runnable wakeup) {
        this.wakeup = Objects.requireNonNull(wakeup, "wakeup");
    }

    synchronized Ticket add(ReplicaRuntime replica) {
        if (closed || tickets.containsKey(replica)) {
            throw new IllegalStateException("Replica cannot join schedule");
        }
        Ticket ticket = new Ticket(this, replica);
        tickets.put(replica, ticket);
        enqueue(ticket);
        return ticket;
    }

    synchronized Ticket remove(ReplicaRuntime replica) {
        Ticket ticket = tickets.remove(replica);
        if (ticket != null) {
            detach(ticket);
        }
        return ticket;
    }

    synchronized List<Ticket> close() {
        closed = true;
        List<Ticket> detached = List.copyOf(tickets.values());
        detached.forEach(this::detach);
        tickets.clear();
        return detached;
    }

    void signal(Ticket ticket) {
        synchronized (this) {
            switch (ticket.state) {
                case IDLE -> {
                    removeTimer(ticket);
                    enqueue(ticket);
                }
                case RUNNING -> ticket.state = State.RESIGNALLED;
                case QUEUED, RESIGNALLED -> { }
                case STOPPED -> {
                    return;
                }
            }
        }
        wakeup.run();
    }

    synchronized Ticket claim(long now) {
        if (!timers.isEmpty() && timers.getFirst().due <= now) {
            Ticket due = timers.getFirst();
            removeTimer(due);
            enqueue(due);
        }
        Ticket ticket = first;
        if (ticket != null) {
            dequeue(ticket);
            ticket.state = State.RUNNING;
        }
        return ticket;
    }

    synchronized void finish(Ticket ticket, boolean worked, long deadline, boolean alive) {
        if (ticket.state == State.STOPPED) {
            return;
        }
        if (!alive) {
            tickets.remove(ticket.replica);
            detach(ticket);
        } else if (ticket.state == State.RESIGNALLED || worked) {
            enqueue(ticket);
        } else {
            ticket.state = State.IDLE;
            ticket.due = deadline;
            if (deadline != Long.MAX_VALUE) {
                ticket.timerIndex = timers.size();
                timers.add(ticket);
                rise(ticket.timerIndex);
            }
        }
    }

    synchronized long nextDeadlineNanos(long now) {
        if (first != null) {
            return now;
        }
        return timers.isEmpty() ? Long.MAX_VALUE : Math.max(now, timers.getFirst().due);
    }

    private void enqueue(Ticket ticket) {
        ticket.state = State.QUEUED;
        ticket.previous = last;
        ticket.next = null;
        if (last == null) {
            first = ticket;
        } else {
            last.next = ticket;
        }
        last = ticket;
    }

    private void dequeue(Ticket ticket) {
        if (ticket.previous == null) {
            first = ticket.next;
        } else {
            ticket.previous.next = ticket.next;
        }
        if (ticket.next == null) {
            last = ticket.previous;
        } else {
            ticket.next.previous = ticket.previous;
        }
        ticket.previous = null;
        ticket.next = null;
    }

    private void detach(Ticket ticket) {
        if (ticket.state == State.QUEUED) {
            dequeue(ticket);
        }
        removeTimer(ticket);
        ticket.state = State.STOPPED;
    }

    private void removeTimer(Ticket ticket) {
        int index = ticket.timerIndex;
        if (index < 0) {
            return;
        }
        Ticket tail = timers.removeLast();
        ticket.timerIndex = -1;
        if (index < timers.size()) {
            timers.set(index, tail);
            tail.timerIndex = index;
            int raised = rise(index);
            sink(raised);
        }
    }

    private int rise(int index) {
        while (index > 0) {
            int parent = (index - 1) >>> 1;
            if (timers.get(parent).due <= timers.get(index).due) {
                break;
            }
            swap(index, parent);
            index = parent;
        }
        return index;
    }

    private void sink(int index) {
        while (index * 2 + 1 < timers.size()) {
            int child = index * 2 + 1;
            if (child + 1 < timers.size() && timers.get(child + 1).due < timers.get(child).due) {
                child++;
            }
            if (timers.get(index).due <= timers.get(child).due) {
                return;
            }
            swap(index, child);
            index = child;
        }
    }

    private void swap(int left, int right) {
        Ticket before = timers.get(left);
        Ticket after = timers.get(right);
        timers.set(left, after);
        timers.set(right, before);
        after.timerIndex = left;
        before.timerIndex = right;
    }

    private enum State {
        IDLE, QUEUED, RUNNING, RESIGNALLED, STOPPED
    }

    /**
     * Reusable identity whose late signals cannot target another registration.
     */
    static final class Ticket implements Runnable {
        private final ReplicaSchedule schedule;
        private final ReplicaRuntime replica;
        private State state = State.IDLE;
        private Ticket previous;
        private Ticket next;
        private int timerIndex = -1;
        private long due = Long.MAX_VALUE;

        private Ticket(ReplicaSchedule schedule, ReplicaRuntime replica) {
            this.schedule = schedule;
            this.replica = Objects.requireNonNull(replica, "replica");
        }

        ReplicaRuntime replica() {
            return replica;
        }

        @Override
        public void run() {
            schedule.signal(this);
        }
    }
}
