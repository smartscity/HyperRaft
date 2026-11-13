package io.hyperraft.server.write;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

/**
 * Serializes admission and terminal retirement for one fixed partition of Groups.
 *
 * <p>Only ready or expired Groups are visited during normal draining. State and
 * protocol producers never acquire this object's monitor; delivery callbacks run
 * outside it on the shared result workers. Each turn has a bounded work budget.
 */
final class WriteResultStripe {
    private static final int GROUPS_PER_TURN = 16;
    private static final int RECEIPTS_PER_GROUP = 64;
    private static final int RECEIPTS_PER_DELIVERY = 8;

    private final Map<GroupId, GroupWrites> groups = new HashMap<>();
    private final ReadyWriteGroups ready;
    private final WriteDeadlines<GroupWrites> deadlines;
    private final WriteResultDispatch dispatch = new WriteResultDispatch(this::drain);
    private final BooleanSupplier serverAccepting;
    private boolean accepting = true;

    WriteResultStripe(int capacity, BooleanSupplier serverAccepting) {
        ready = new ReadyWriteGroups(capacity);
        deadlines = new WriteDeadlines<>(capacity);
        this.serverAccepting = serverAccepting;
    }

    synchronized void register(GroupId id, ReplicaRuntime replica, ApplyCoordinator apply,
                               int capacity, long timeout, ClientObservation observation,
                               IntFunction<QueueSlot> queueObservation) {
        if (!accepting || !serverAccepting.getAsBoolean() || groups.containsKey(id)) {
            throw new IllegalStateException("write Group already present or tracker stopped");
        }
        GroupWrites group = new GroupWrites(id, replica, apply, capacity, timeout,
                queueObservation.apply(capacity), observation, this::signal);
        try {
            ready.register(group);
            groups.put(id, group);
        } catch (RuntimeException failure) {
            group.close();
            throw failure;
        }
    }

    synchronized boolean unregister(GroupId id) {
        GroupWrites group = groups.get(id);
        if (group == null) {
            return false;
        }
        if (group.size() != 0) {
            throw new IllegalStateException("accepted Group writes still pending");
        }
        group.unhost();
        groups.remove(id);
        ready.unregister(group);
        deadlines.remove(group);
        group.close();
        return true;
    }

    synchronized void unhost(GroupId id) {
        GroupWrites group = groups.get(id);
        if (group != null) {
            group.unhost();
        }
    }

    void accept(WriteRequest request, WriteOutcomeSink outcomes, long expectedTerm, long timeout) {
        var rejected = new ArrayList<Runnable>(1);
        synchronized (this) {
            GroupWrites group = groups.get(request.groupId());
            if (!accepting || !serverAccepting.getAsBoolean() || group == null) {
                WriteStatus status = !accepting || !serverAccepting.getAsBoolean()
                        ? WriteStatus.SERVER_STOPPED : WriteStatus.UNKNOWN_GROUP;
                WriteResponse response = WriteResponse.failure(request.requestId(), status, null);
                rejected.add(() -> outcomes.accept(request.replyEndpoint(), response, 0));
            } else {
                group.accept(request, outcomes, expectedTerm, timeout, rejected);
                schedule(group);
            }
        }
        deliver(rejected);
    }

    void start(ExecutorService workers) {
        dispatch.start(workers);
    }

    void wake() {
        dispatch.wake();
    }

    void tick() {
        drain();
    }

    synchronized void stopAdmission() {
        accepting = false;
        groups.values().forEach(GroupWrites::unhost);
    }

    void retire(List<Runnable> deliveries) {
        synchronized (this) {
            groups.values().forEach(group -> {
                group.stop(deliveries);
                ready.unregister(group);
                deadlines.remove(group);
                group.close();
            });
            groups.clear();
        }
    }

    void closeDispatch() {
        dispatch.close();
    }

    synchronized int pending(GroupId id) {
        GroupWrites group = groups.get(id);
        return group == null ? 0 : group.size();
    }

    private void signal(GroupWrites group) {
        if (ready.offer(group)) {
            dispatch.wake();
        }
    }

    private long drain() {
        var deliveries = new ArrayList<Runnable>(RECEIPTS_PER_DELIVERY);
        boolean preferExpired = true;
        for (int handled = 0; handled < GROUPS_PER_TURN; handled++) {
            GroupWrites group;
            synchronized (this) {
                long now = System.nanoTime();
                group = preferExpired && deadlines.nextDeadline() <= now
                        ? deadlines.first() : ready.poll();
                if (group == null && deadlines.nextDeadline() <= now) {
                    group = deadlines.first();
                }
            }
            if (group == null) {
                break;
            }
            preferExpired = !preferExpired;
            retireAndDeliver(group, deliveries);
        }
        synchronized (this) {
            return ready.isEmpty() ? deadlines.nextDeadline() : System.nanoTime();
        }
    }

    /**
     * Retires bounded chunks before delivering outside the admission monitor.
     *
     * <p>Reentrant callbacks may stop or unregister a drained Group. Each next
     * chunk checks its identity again; accepted work still has one terminal owner.
     * The original per-Group and per-turn work bounds remain unchanged.
     */
    private void retireAndDeliver(GroupWrites group, List<Runnable> deliveries) {
        int remaining = RECEIPTS_PER_GROUP;
        while (remaining > 0) {
            int consumed;
            synchronized (this) {
                if (groups.get(group.groupId()) != group) {
                    break;
                }
                consumed = group.drain(System.nanoTime(), deliveries,
                        Math.min(remaining, RECEIPTS_PER_DELIVERY));
                schedule(group);
            }
            deliver(deliveries);
            deliveries.clear();
            if (consumed == 0) {
                break;
            }
            remaining -= consumed;
        }
    }

    private void schedule(GroupWrites group) {
        if (group.size() == 0) {
            deadlines.remove(group);
        } else {
            deadlines.schedule(group, group.nextDeadline());
        }
    }

    static void deliver(List<Runnable> deliveries) {
        for (Runnable delivery : deliveries) {
            try {
                delivery.run();
            } catch (RuntimeException failure) {
                System.getLogger(WriteResultStripe.class.getName()).log(
                        System.Logger.Level.WARNING, "Write response sink failed", failure);
            }
        }
    }
}
