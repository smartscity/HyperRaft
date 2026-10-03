package io.hyperraft.server.write;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * Leader-local bounded write receipts, observed after the Apply Pipeline
 * advances.
 */
public final class WriteCompletionTracker {
    private final Map<GroupId, GroupWrites> groups;
    private final BiConsumer<Endpoint, WriteResponse> responses;
    private volatile boolean accepting = true;

    public WriteCompletionTracker(
            Map<GroupId, ReplicaRuntime> replicas,
            ApplyCoordinator apply,
            int maxPendingWrites,
            Duration pendingTimeout,
            BiConsumer<Endpoint, WriteResponse> responses) {
        Objects.requireNonNull(apply, "apply");
        this.responses = Objects.requireNonNull(responses, "responses");
        if (maxPendingWrites < 1) {
            throw new IllegalArgumentException("maxPendingWrites");
        }
        long timeoutNanos = pendingTimeout.toNanos();
        if (timeoutNanos <= 0) {
            throw new IllegalArgumentException("pendingTimeout");
        }
        Map<GroupId, GroupWrites> assembled = new HashMap<>();
        for (GroupId groupId : replicas.keySet()) {
            assembled.put(
                    groupId,
                    new GroupWrites(replicas.get(groupId), apply, maxPendingWrites, timeoutNanos));
        }
        groups = Map.copyOf(assembled);
    }

    public synchronized void accept(WriteRequest request) {
        if (!accepting) {
            reply(request, WriteStatus.SERVER_STOPPED);
            return;
        }
        GroupWrites group = groups.get(request.groupId());
        if (group == null) {
            reply(request, WriteStatus.UNKNOWN_GROUP);
            return;
        }
        group.accept(request, responses);
    }

    /**
     * Called by the server RPC poller, never by a Raft or State stripe.
     */
    public void tick() {
        long now = System.nanoTime();
        for (var entry : groups.entrySet()) {
            entry.getValue().poll(entry.getKey(), now, responses);
        }
    }

    public synchronized void stop() {
        accepting = false;
        groups.values().forEach(group -> group.stop(responses));
    }

    public int pending(GroupId groupId) {
        GroupWrites group = groups.get(groupId);
        return group == null ? 0 : group.size();
    }

    private void reply(WriteRequest request, WriteStatus status) {
        responses.accept(request.replyEndpoint(),
                WriteResponse.failure(request.requestId(), status, null));
    }
}
