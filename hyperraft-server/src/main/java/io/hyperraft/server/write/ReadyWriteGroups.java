package io.hyperraft.server.write;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Coalesces result work to at most one ready reference per registered Group.
 *
 * <p>State and protocol publishers only enter this short mailbox monitor. They
 * never acquire the result stripe's admission monitor or run user callbacks.
 */
final class ReadyWriteGroups {
    private final int capacity;
    private final Set<GroupWrites> registered = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<GroupWrites> queued = Collections.newSetFromMap(new IdentityHashMap<>());
    private final ArrayDeque<GroupWrites> ready = new ArrayDeque<>();

    ReadyWriteGroups(int capacity) {
        this.capacity = capacity;
    }

    synchronized void register(GroupWrites group) {
        if (registered.size() == capacity || !registered.add(group)) {
            throw new IllegalStateException("result Group capacity exceeded or duplicate");
        }
    }

    synchronized boolean offer(GroupWrites group) {
        if (registered.contains(group) && queued.add(group)) {
            ready.addLast(group);
            return true;
        }
        return false;
    }

    synchronized GroupWrites poll() {
        GroupWrites group = ready.pollFirst();
        if (group != null) {
            queued.remove(group);
        }
        return group;
    }

    synchronized boolean isEmpty() {
        return ready.isEmpty();
    }

    synchronized void unregister(GroupWrites group) {
        registered.remove(group);
        if (queued.remove(group)) {
            ready.remove(group);
        }
    }
}
