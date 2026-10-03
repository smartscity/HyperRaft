package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Owns bounded peer/append admission, fair draining, and terminal completion of accepted appends.
 */
final class ReplicaInbox {
    record Append(byte[] payload, CompletableFuture<LogEntry> result) {}

    enum MembershipAction {
        ADD_LEARNER, REMOVE_LEARNER, PROMOTE_LEARNER, ADD_VOTER, REMOVE_VOTER,
        REPLACE_VOTER
    }

    record Change(MembershipAction action, NodeId target, NodeId source,
                  boolean retainSourceAsLearner,
                  CompletableFuture<GroupMembership> result) {}

    record Transfer(NodeId target, CompletableFuture<NodeId> result) {}

    private final ReplicaTopology topology;
    private final Supplier<GroupMembership> membership;
    private final ArrayBlockingQueue<PeerMessage> messages;
    private final ArrayBlockingQueue<Append> appends = new ArrayBlockingQueue<>(4096);
    private final ArrayBlockingQueue<Change> changes = new ArrayBlockingQueue<>(128);
    private final ArrayBlockingQueue<Transfer> transfers = new ArrayBlockingQueue<>(32);
    private boolean accepting;
    private boolean preferAppend;

    ReplicaInbox(ReplicaTopology topology) {
        this(topology, topology.membership()::asGroupMembership, 4096);
    }

    ReplicaInbox(ReplicaTopology topology, int peerCapacity) {
        this(topology, topology.membership()::asGroupMembership, peerCapacity);
    }

    ReplicaInbox(ReplicaTopology topology, MembershipLog membership) {
        this(topology, membership::current, 4096);
    }

    private ReplicaInbox(ReplicaTopology topology, Supplier<GroupMembership> membership,
                         int peerCapacity) {
        this.topology = Objects.requireNonNull(topology, "topology");
        this.membership = Objects.requireNonNull(membership, "membership");
        this.messages = new ArrayBlockingQueue<>(peerCapacity);
    }

    synchronized void start() {
        accepting = true;
    }

    /**
     * Admits bounded transport work without treating Discovery as a voter rule.
     *
     * <p>A retained voter may lag behind a newly elected Leader's configuration.
     * Replication and Snapshot messages from known Cluster endpoints can reach
     * the protocol owner so it can catch up; vote eligibility and every quorum
     * decision still use the log-backed effective membership.
     */
    synchronized PeerAdmission receive(PeerMessage message) {
        if (!accepting) {
            return PeerAdmission.STOPPED;
        }
        boolean replication = message.type() == MessageType.REPLICATION
                || message.type() == MessageType.INSTALL_SNAPSHOT;
        boolean admitted = topology.clusterId().equals(message.clusterId())
                && topology.groupId().equals(message.groupId())
                && topology.endpoints().containsKey(message.sourceNodeId())
                && (membership.get().configuration().participants()
                        .contains(message.sourceNodeId()) || replication);
        if (!admitted) {
            return PeerAdmission.REJECTED;
        }
        return messages.offer(message) ? PeerAdmission.ACCEPTED : PeerAdmission.BACKPRESSURED;
    }

    synchronized CompletableFuture<LogEntry> append(byte[] payload) {
        Objects.requireNonNull(payload, "payload");
        CompletableFuture<LogEntry> result = new CompletableFuture<>();
        if (payload.length > 32 * 1024) {
            result.completeExceptionally(
                    new IllegalArgumentException("LogEntry payload too large"));
        } else if (!accepting) {
            result.completeExceptionally(new RuntimeFailure(Reason.SERVER_STOPPED));
        } else if (!appends.offer(new Append(payload.clone(), result))) {
            result.completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
        }
        return result;
    }

    /**
     * Admits a bounded local administration request for Replica-owned execution.
     */
    synchronized CompletableFuture<GroupMembership> change(MembershipAction action, NodeId target) {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(target, "target");
        CompletableFuture<GroupMembership> result = new CompletableFuture<>();
        if (!accepting) {
            result.completeExceptionally(new RuntimeFailure(Reason.SERVER_STOPPED));
        } else if (!changes.offer(new Change(action, target, null, false, result))) {
            result.completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
        }
        return result;
    }

    /**
     * Admits one bounded atomic Voter replacement on the Replica owner.
     */
    synchronized CompletableFuture<GroupMembership> replaceVoter(
            NodeId source, NodeId target, boolean retainSourceAsLearner) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        CompletableFuture<GroupMembership> result = new CompletableFuture<>();
        if (!accepting) {
            result.completeExceptionally(new RuntimeFailure(Reason.SERVER_STOPPED));
        } else if (!changes.offer(new Change(MembershipAction.REPLACE_VOTER,
                target, source, retainSourceAsLearner, result))) {
            result.completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
        }
        return result;
    }

    /**
     * Admits a bounded Leader Transfer request for the same Replica owner.
     */
    synchronized CompletableFuture<NodeId> transferLeadership(NodeId target) {
        Objects.requireNonNull(target, "target");
        CompletableFuture<NodeId> result = new CompletableFuture<>();
        if (!accepting) {
            result.completeExceptionally(new RuntimeFailure(Reason.SERVER_STOPPED));
        } else if (!transfers.offer(new Transfer(target, result))) {
            result.completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
        }
        return result;
    }

    boolean drain(Consumer<PeerMessage> peerHandler, Consumer<Append> appendHandler,
                  Consumer<Change> changeHandler, Consumer<Transfer> transferHandler) {
        Change change = changes.poll();
        if (change != null) {
            changeHandler.accept(change);
            return true;
        }
        Transfer transfer = transfers.poll();
        if (transfer != null) {
            transferHandler.accept(transfer);
            return true;
        }
        if (preferAppend && drainAppend(appendHandler)) {
            return true;
        }
        PeerMessage message = messages.poll();
        if (message != null) {
            preferAppend = true;
            peerHandler.accept(message);
            return true;
        }
        return drainAppend(appendHandler);
    }

    boolean drain(Consumer<PeerMessage> peerHandler, Consumer<Append> appendHandler) {
        return drain(peerHandler, appendHandler, change -> {
            throw new IllegalStateException("membership handler is required");
        }, transfer -> {
            throw new IllegalStateException("leadership handler is required");
        });
    }

    private boolean drainAppend(Consumer<Append> handler) {
        Append append = appends.poll();
        if (append == null) {
            return false;
        }
        preferAppend = false;
        handler.accept(append);
        return true;
    }

    synchronized void stop(Throwable cause) {
        accepting = false;
        messages.clear();
        Append append;
        while ((append = appends.poll()) != null) {
            append.result().completeExceptionally(cause);
        }
        Change change;
        while ((change = changes.poll()) != null) {
            change.result().completeExceptionally(cause);
        }
        Transfer transfer;
        while ((transfer = transfers.poll()) != null) {
            transfer.result().completeExceptionally(cause);
        }
    }
}
