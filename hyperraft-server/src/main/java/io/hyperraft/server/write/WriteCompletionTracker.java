package io.hyperraft.server.write;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

/** Leader-local bounded write receipts, observed after the Apply Pipeline advances. */
public final class WriteCompletionTracker {
    private final Map<GroupId, GroupWrites> groups;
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
        if (maxPendingWrites < 1) throw new IllegalArgumentException("maxPendingWrites");
        timeoutNanos = pendingTimeout.toNanos();
        Map<GroupId, GroupWrites> assembled = new HashMap<>();
        for (GroupId groupId : replicas.keySet()) {
            assembled.put(groupId, new GroupWrites(maxPendingWrites));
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
        GroupWrites group = groups.get(request.groupId());
        if (!group.credits.tryAcquire()) {
            reply(request, WriteStatus.BACKPRESSURE);
            return;
        }
        PendingWrite pending = new PendingWrite(request.requestId(),
                request.replyEndpoint(), view.currentTerm(),
                System.nanoTime() + timeoutNanos);
        group.pending.add(pending);
        group.accepted.incrementAndGet();
        try {
            replica.append(request.commandPayload()).whenComplete((entry, failure) -> {
                if (failure == null) pending.entry = entry;
                else pending.appendFailure = failure;
            });
        } catch (RuntimeException failure) {
            pending.appendFailure = failure;
        }
    }

    /** Called by the server RPC poller, never by a Raft or State stripe. */
    public void tick() {
        long now = System.nanoTime();
        for (var item : groups.entrySet()) {
            GroupId groupId = item.getKey();
            GroupWrites group = item.getValue();
            if (group.pending.isEmpty()) continue;
            ReplicaView replica = replicas.get(groupId).view();
            ApplyView state = apply.view(groupId);
            for (PendingWrite pending : group.pending) {
                WriteResponse response = outcome(pending, replica, state, now);
                if (response != null && group.pending.remove(pending)) {
                    group.credits.release();
                    responses.accept(pending.replyEndpoint, response);
                }
            }
        }
    }

    private WriteResponse outcome(PendingWrite pending, ReplicaView replica,
                                  ApplyView state, long now) {
        Throwable failure = pending.appendFailure;
        if (failure != null) {
            WriteStatus status = switch (String.valueOf(failure.getMessage())) {
                case "NOT_LEADER" -> WriteStatus.NOT_LEADER;
                case "APPLY_FAILED" -> WriteStatus.APPLY_FAILED;
                case "BACKPRESSURE" -> WriteStatus.BACKPRESSURE;
                case "SERVER_STOPPED" -> WriteStatus.SERVER_STOPPED;
                default -> WriteStatus.UNKNOWN_OUTCOME;
            };
            return WriteResponse.failure(pending.requestId, status, replica.leaderId());
        }
        LogEntry entry = pending.entry;
        if (entry != null && state.appliedIndex() >= entry.index()
                && replica.role() == ReplicaRole.LEADER
                && replica.currentTerm() == pending.term) {
            return new WriteResponse(pending.requestId, WriteStatus.SUCCESS,
                    replica.nodeId(), entry.index(), entry.term());
        }
        if (state.status() == ApplyStatus.APPLY_FAILED) {
            return WriteResponse.failure(pending.requestId,
                    WriteStatus.APPLY_FAILED, replica.leaderId());
        }
        if (replica.role() != ReplicaRole.LEADER
                || replica.currentTerm() != pending.term || !replica.running()) {
            return WriteResponse.failure(pending.requestId,
                    WriteStatus.UNKNOWN_OUTCOME, replica.leaderId());
        }
        if (now >= pending.deadlineNanos) {
            return WriteResponse.failure(pending.requestId,
                    WriteStatus.UNKNOWN_OUTCOME, replica.leaderId());
        }
        return null;
    }

    public synchronized void stop() {
        accepting = false;
        for (GroupWrites group : groups.values()) {
            PendingWrite pending;
            while ((pending = group.pending.poll()) != null) {
                group.credits.release();
                responses.accept(pending.replyEndpoint,
                        WriteResponse.failure(pending.requestId,
                                WriteStatus.UNKNOWN_OUTCOME, null));
            }
        }
    }

    public int pending(GroupId groupId) {
        GroupWrites group = groups.get(groupId);
        return group == null ? 0 : group.pending.size();
    }

    public long accepted(GroupId groupId) {
        GroupWrites group = groups.get(groupId);
        return group == null ? 0 : group.accepted.get();
    }

    private void reply(WriteRequest request, WriteStatus status) {
        responses.accept(request.replyEndpoint(),
                WriteResponse.failure(request.requestId(), status, null));
    }

    private static final class GroupWrites {
        private final Semaphore credits;
        private final ConcurrentLinkedQueue<PendingWrite> pending = new ConcurrentLinkedQueue<>();
        private final AtomicLong accepted = new AtomicLong();

        private GroupWrites(int capacity) {
            credits = new Semaphore(capacity);
        }
    }

    private static final class PendingWrite {
        private final long requestId;
        private final Endpoint replyEndpoint;
        private final long term;
        private final long deadlineNanos;
        private volatile LogEntry entry;
        private volatile Throwable appendFailure;

        private PendingWrite(long requestId, Endpoint replyEndpoint, long term,
                             long deadlineNanos) {
            this.requestId = requestId;
            this.replyEndpoint = replyEndpoint;
            this.term = term;
            this.deadlineNanos = deadlineNanos;
        }
    }
}
