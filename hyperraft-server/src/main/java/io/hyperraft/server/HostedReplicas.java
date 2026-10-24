package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.replica.ReplicaDispatcher;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * Composite of locally hosted replicas, preserving one shared serial
 * dispatcher.
 */
final class HostedReplicas {
    private final Map<GroupId, ReplicaRuntime> replicas;
    private final ReplicaDispatcher dispatcher;
    private ExecutorService resources;

    HostedReplicas(Map<GroupId, ReplicaRuntime> replicas) {
        this.replicas = new LinkedHashMap<>(replicas);
        dispatcher = new ReplicaDispatcher(this.replicas.values().stream().toList());
    }

    synchronized void start(ExecutorService resources) {
        if (this.resources != null) {
            throw new IllegalStateException("hosted Replicas already started");
        }
        this.resources = resources;
        replicas.values().forEach(replica -> replica.start(resources));
    }

    void dispatch(ExecutorService resources) {
        dispatcher.start(resources);
    }

    void quiesce() {
        dispatcher.close();
    }

    synchronized void stop() {
        replicas.values().forEach(ReplicaRuntime::stop);
        resources = null;
    }

    synchronized boolean running() {
        return replicas.values().stream().allMatch(ReplicaRuntime::running);
    }

    synchronized Map<GroupId, ReplicaRuntime> view() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(replicas));
    }

    synchronized ReplicaRuntime find(GroupId groupId) {
        return replicas.get(groupId);
    }

    /**
     * Starts and publishes one assembled Group Replica exactly once.
     *
     * <p>The caller must have registered apply and Snapshot state and made
     * restart recovery durable before invoking this method.
     */
    synchronized void host(GroupId groupId, ReplicaRuntime replica) {
        if (resources == null || replicas.containsKey(groupId)) {
            throw new IllegalStateException("Replica host unavailable or already present");
        }
        replica.start(resources);
        try {
            dispatcher.add(replica);
            replicas.put(groupId, replica);
        } catch (RuntimeException failure) {
            replica.stop();
            throw failure;
        }
    }

    /**
     * Withdraws peer admission before serially stopping a former member.
     */
    synchronized void unhost(GroupId groupId) {
        ReplicaRuntime replica = replicas.remove(groupId);
        if (replica != null) {
            dispatcher.remove(replica);
            replica.stopAndDrain().toCompletableFuture().join();
        }
    }

    ReplicaRuntime require(GroupId groupId) {
        ReplicaRuntime replica = find(groupId);
        if (replica == null) {
            throw new IllegalArgumentException("UNKNOWN_GROUP: " + groupId);
        }
        return replica;
    }
}
