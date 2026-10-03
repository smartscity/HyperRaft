package io.hyperraft.server.write;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

/** Leader-local bounded write receipts, observed after the Apply Pipeline advances. */
public final class WriteCompletionTracker {
    private final Map<GroupId, PendingWrites> groups;
    private final Map<GroupId, ReplicaRuntime> replicas;
    private final ApplyCoordinator apply;
    private final BiConsumer<Endpoint, WriteResponse> responses;
    private final long timeoutNanos;
    private volatile boolean accepting = true;

    public WriteCompletionTracker(Map<GroupId, ReplicaRuntime> replicas,
            ApplyCoordinator apply, int maxPendingWrites,
            Duration pendingTimeout,
            BiConsumer<Endpoint, WriteResponse> responses) {
        this.replicas = Map.copyOf(replicas);
        this.apply = Objects.requireNonNull(apply, "apply");
        this.responses = Objects.requireNonNull(responses, "responses");
        if (maxPendingWrites < 1) {
            throw new IllegalArgumentException("maxPendingWrites");
        }
        timeoutNanos = pendingTimeout.toNanos();
        Map<GroupId, PendingWrites> assembled = new HashMap<>();
        for (GroupId groupId : replicas.keySet()) {
            assembled.put(groupId, new PendingWrites(maxPendingWrites));
        }
        groups = Map.copyOf(assembled);
    }

    public synchronized void accept(WriteRequest request) {
        if (!accepting) {
            reply(request, WriteStatus.SERVER_STOPPED);
            return;
        }
        ReplicaRuntime replica = replicas.get(request.groupId());
        if (replica == null) {
            reply(request, WriteStatus.UNKNOWN_GROUP);
            return;
        }
        ReplicaView view = replica.view();
        if (view.role() != ReplicaRole.LEADER || !view.running()) {
            responses.accept(request.replyEndpoint(), WriteResponse.failure(
                    request.requestId(), WriteStatus.NOT_LEADER, view.leaderId()));
            return;
        }
        if (apply.view(request.groupId()).status() == ApplyStatus.APPLY_FAILED) {
            reply(request, WriteStatus.APPLY_FAILED);
            return;
        }
        PendingWrites group = groups.get(request.groupId());
        boolean admitted = group.admit(() -> new WriteReceipt(request, view.currentTerm(),
                System.nanoTime() + timeoutNanos, () -> replica.append(request.commandPayload())));
        if (!admitted) {
            reply(request, WriteStatus.BACKPRESSURE);
        }
    }

    /** Called by the server RPC poller, never by a Raft or State stripe. */
    public void tick() {
        long now = System.nanoTime();
        for (var entry : groups.entrySet()) {
            entry.getValue().poll(replicas.get(entry.getKey()).view(), apply.view(entry.getKey()),
                    now, responses);
        }
    }

    public synchronized void stop() {
        accepting = false;
        groups.values().forEach(group -> group.stop(responses));
    }

    public int pending(GroupId groupId) {
        PendingWrites group = groups.get(groupId);
        return group == null ? 0 : group.size();
    }

    private void reply(WriteRequest request, WriteStatus status) {
        responses.accept(request.replyEndpoint(),
                WriteResponse.failure(request.requestId(), status, null));
    }
}
