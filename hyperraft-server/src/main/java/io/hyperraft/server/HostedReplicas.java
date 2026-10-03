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

    HostedReplicas(Map<GroupId, ReplicaRuntime> replicas) {
        this.replicas = Collections.unmodifiableMap(new LinkedHashMap<>(replicas));
        dispatcher = new ReplicaDispatcher(this.replicas.values().stream().toList());
    }

    void start(ExecutorService resources) {
        replicas.values().forEach(replica -> replica.start(resources));
    }

    void dispatch(ExecutorService resources) {
        dispatcher.start(resources);
    }

    void quiesce() {
        dispatcher.close();
    }

    void stop() {
        replicas.values().forEach(ReplicaRuntime::stop);
    }

    boolean running() {
        return replicas.values().stream().allMatch(ReplicaRuntime::running);
    }

    Map<GroupId, ReplicaRuntime> view() {
        return replicas;
    }

    ReplicaRuntime find(GroupId groupId) {
        return replicas.get(groupId);
    }

    ReplicaRuntime require(GroupId groupId) {
        ReplicaRuntime replica = find(groupId);
        if (replica == null) {
            throw new IllegalArgumentException("UNKNOWN_GROUP: " + groupId);
        }
        return replica;
    }
}
