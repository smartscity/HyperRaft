package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.observability.metric.InboxObservation;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;

import java.util.Objects;
import java.util.List;
import io.hyperraft.runtime.config.AppendSettings;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Owns bounded peer/append admission, fair draining, and terminal completion of accepted appends.
 */
final class ReplicaInbox {
    record Append(byte[] payload, CompletableFuture<LogEntry> result,
                  io.hyperraft.runtime.state.WriteApplication application, long expectedTerm) {
        Append(byte[] payload, CompletableFuture<LogEntry> result,
               io.hyperraft.runtime.state.WriteApplication application) {
            this(payload, result, application, -1);
        }

        /**
         * An unpinned request accepts any current Leader term.
         */
        boolean acceptsTerm(long term) {
            return expectedTerm < 0 || expectedTerm == term;
        }
    }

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
    private final boolean leanPolling = WriteTuning.coordinated()
            || Boolean.getBoolean("hyperraft.experimental.leanPolling");
    private final InboxLane<PeerMessage> messages;
    private AppendMailbox appends = new AppendMailbox(AppendSettings.defaults(), System::nanoTime);
    private final InboxLane<Change> changes = new InboxLane<>(128, leanPolling);
    private final InboxLane<Transfer> transfers = new InboxLane<>(32, leanPolling);
    private final InboxObservation observation;
    private boolean accepting;
    private boolean preferAppend;
    private final InboxWakeup wakeup = new InboxWakeup();

    ReplicaInbox(ReplicaTopology topology) {
        this(topology, topology::membership, 4096,
                InboxObservation.disabled());
    }

    ReplicaInbox(ReplicaTopology topology, int peerCapacity) {
        this(topology, topology::membership, peerCapacity,
                InboxObservation.disabled());
    }

    ReplicaInbox(ReplicaTopology topology, MembershipLog membership) {
        this(topology, membership::current, 4096, InboxObservation.disabled());
    }

    ReplicaInbox(ReplicaTopology topology, MembershipLog membership,
                 InboxObservation observation) {
        this(topology, membership::current, 4096, observation);
    }

    private ReplicaInbox(ReplicaTopology topology, Supplier<GroupMembership> membership,
                         int peerCapacity, InboxObservation observation) {
        this.topology = Objects.requireNonNull(topology, "topology");
        this.membership = Objects.requireNonNull(membership, "membership");
        this.messages = new InboxLane<>(peerCapacity, leanPolling);
        this.observation = Objects.requireNonNull(observation, "observation");
        configureAppends(AppendSettings.defaults());
    }

    synchronized void configureAppends(AppendSettings settings) {
        if (accepting) {
            throw new IllegalStateException("append settings are immutable while running");
        }
        Objects.requireNonNull(settings, "settings");
        observation.appends().capacity(settings.capacity());
        appends = new AppendMailbox(settings, System::nanoTime,
                nanos -> observation.appendWait().record(nanos / 1_000_000_000.0));
    }

    boolean leanPolling() {
        return leanPolling;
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
        if (messages.offer(message)) {
            observation.peers().admitted();
            wakeup.signal();
            return PeerAdmission.ACCEPTED;
        }
        observation.peers().rejected();
        return PeerAdmission.BACKPRESSURED;
    }

    /**
     * Register only after observing an empty inbox under the admission lock.
     * Even a partial local append must wake a follower for prompt rejection.
     */
    synchronized boolean armFollower(CompletionBatch events) {
        if (!permitsFollowerHandoff()) {
            return false;
        }
        wakeup.arm(events, InboxWakeup.Interest.ANY_APPEND);
        return true;
    }

    /**
     * Only the existing storage barrier can suppress partial-append wakes.
     * Inspect all priority lanes and the seal condition under the producer
     * monitor. A sealed batch is always left for a normal dispatcher turn.
     */
    synchronized boolean armPublication(CompletionBatch events) {
        if (priorityWork() || appends.readyForReservation()) {
            return false;
        }
        wakeup.arm(events, InboxWakeup.Interest.RESERVATION);
        return true;
    }

    CompletableFuture<LogEntry> append(byte[] payload) {
        return append(payload, null);
    }

    CompletableFuture<LogEntry> append(byte[] payload,
            io.hyperraft.runtime.state.WriteApplication application) {
        return append(payload, application, -1);
    }

    CompletableFuture<LogEntry> append(byte[] payload,
            io.hyperraft.runtime.state.WriteApplication application, long expectedTerm) {
        Objects.requireNonNull(payload, "payload");
        if (payload.length > 32 * 1024) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("LogEntry payload too large"));
        }
        // The caller's bytes are detached before entering the admission monitor.
        return enqueueOwnedAppend(payload.clone(), application, expectedTerm);
    }

    private synchronized CompletableFuture<LogEntry> enqueueOwnedAppend(byte[] payload,
            io.hyperraft.runtime.state.WriteApplication application, long expectedTerm) {
        CompletableFuture<LogEntry> result = new CompletableFuture<>();
        if (!accepting) {
            result.completeExceptionally(new RuntimeFailure(Reason.SERVER_STOPPED));
        } else if (!appends.offer(new Append(payload, result, application, expectedTerm))) {
            result.completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
            observation.appends().rejected();
        } else {
            observation.appends().admitted();
            observation.bytes().queued(payload.length + 33L);
            wakeup.appended(appends);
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
            observation.changes().rejected();
        } else {
            observation.changes().admitted();
            wakeup.signal();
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
            observation.changes().rejected();
        } else {
            observation.changes().admitted();
            wakeup.signal();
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
            observation.transfers().rejected();
        } else {
            observation.transfers().admitted();
            wakeup.signal();
        }
        return result;
    }

    /**
     * Transfers at most one eligible head response to the dispatcher. Never
     * reorders a vote, conflict or higher-term message behind an early ACK.
     */
    boolean drainAcknowledgement(java.util.function.Predicate<PeerMessage> eligible,
                                 Consumer<PeerMessage> handler) {
        PeerMessage message;
        synchronized (this) {
            message = messages.peek();
            if (accepting && message == null) {
                wakeup.poll();
            }
            if (!accepting || message == null || !eligible.test(message)) {
                return false;
            }
            messages.remove();
            observation.peers().drained();
        }
        handler.accept(message);
        return true;
    }

    /**
     * Extra collection must yield to local control. The ordinary head check
     * runs this predicate under the admission lock and dispatches outside it.
     */
    boolean drainAdditionalAcknowledgement(java.util.function.Predicate<PeerMessage> eligible,
                                           Consumer<PeerMessage> handler) {
        return drainAcknowledgement(message ->
                changes.isEmpty() && transfers.isEmpty() && eligible.test(message), handler);
    }

    /**
     * Transfers one bounded work item under the monitor, then invokes its handler
     * on the single dispatcher outside that monitor. Agent serializes lifecycle
     * stop with execution; the transferred work owns callback failure completion.
     */
    boolean drainBatch(Consumer<PeerMessage> peerHandler, Consumer<List<Append>> appendHandler,
                       Consumer<Change> changeHandler, Consumer<Transfer> transferHandler) {
        ReplicaInboxWork work;
        synchronized (this) {
            work = extract(peerHandler, appendHandler, changeHandler, transferHandler);
            // Arm before unlocking so an arrival before the next park leaves a permit.
            if (accepting && work == null) {
                wakeup.poll();
            } else {
                wakeup.clear();
            }
        }
        if (work == null) {
            return false;
        }
        work.execute();
        return true;
    }

    private ReplicaInboxWork extract(Consumer<PeerMessage> peerHandler, Consumer<List<Append>> appendHandler,
                                     Consumer<Change> changeHandler, Consumer<Transfer> transferHandler) {
        if (!accepting) {
            return null;
        }
        Change change = changes.poll();
        if (change != null) {
            observation.changes().drained();
            return new ReplicaInboxWork.Change(change, changeHandler);
        }
        Transfer transfer = transfers.poll();
        if (transfer != null) {
            observation.transfers().drained();
            return new ReplicaInboxWork.Transfer(transfer, transferHandler);
        }
        if (preferAppend) {
            ReplicaInboxWork work = extractAppends(appendHandler);
            if (work != null) {
                return work;
            }
        }
        PeerMessage message = messages.poll();
        if (message != null) {
            observation.peers().drained();
            preferAppend = true;
            return new ReplicaInboxWork.Peer(message, peerHandler);
        }
        return extractAppends(appendHandler);
    }

    boolean drain(Consumer<PeerMessage> peerHandler, Consumer<Append> appendHandler) {
        return drainBatch(peerHandler, batch -> batch.forEach(appendHandler), change -> {
            throw new IllegalStateException("membership handler is required");
        }, transfer -> {
            throw new IllegalStateException("leadership handler is required");
        });
    }

    /**
     * Transfers one eligible batch only when no peer or control event is ahead of it.
     * Stop and all producers share this arbitration point.
     */
    boolean stageAppend(long requiredTerm, AppendMailbox.Seal seal, Consumer<List<Append>> handler) {
        ReplicaInboxWork work;
        synchronized (this) {
            if (!accepting || !messages.isEmpty() || !changes.isEmpty() || !transfers.isEmpty()) {
                return false;
            }
            work = transferAppends(appends.drain(seal, requiredTerm), handler);
        }
        if (work == null) {
            return false;
        }
        work.execute();
        return true;
    }

    /**
     * Transfers a second logical batch without waiting for it to fill. A
     * caller taking ownership must settle the same receipts as ordinary work.
     */
    synchronized List<Append> adjacentAppends(long term, int firstSize) {
        if (priorityWork() || !appends.atEntryLimit(firstSize)) {
            return List.of();
        }
        var batch = appends.drainFull(term);
        if (!batch.isEmpty()) {
            accountTransfer(batch);
        }
        return batch;
    }

    /**
     * Transfers the last complete range only after checking all priority work.
     */
    synchronized List<Append> takeSuffix(long term) {
        if (priorityWork()) {
            return List.of();
        }
        var batch = appends.drainSuffix(term);
        if (!batch.isEmpty()) {
            accountTransfer(batch);
        }
        return batch;
    }

    /**
     * A negative hint avoids reservation work. The transfer still checks all
     * lanes and the current term under this monitor.
     */
    synchronized boolean reservationReady() {
        return appends.readyForReservation();
    }

    /**
     * Check all lanes and register the seal wake under the producer lock.
     * No ownership transfer occurs here. Priority arrivals and full batches
     * wake the dispatcher. Its normal tick also checks deadlines and pins.
     */
    synchronized PriorApplyTurn.Sample armSuccessor(long term, boolean wholeBatch) {
        if (priorityWork()) {
            return PriorApplyTurn.Demand.DISPATCH;
        }
        if (appends.isEmpty()) {
            wakeup.poll();
            return PriorApplyTurn.Demand.EMPTY;
        }
        if (wholeBatch && appends.partialFor(term)) {
            wakeup.poll();
            return appends.arrivals();
        }
        return PriorApplyTurn.Demand.DISPATCH;
    }

    /**
     * Both batches change owners together. No callbacks or entries are
     * constructed under the producer lock.
     */
    synchronized AppendMailbox.Pair takePair(long term) {
        if (priorityWork()) {
            return null;
        }
        var pair = appends.takePair(term);
        if (pair != null) {
            accountTransfer(pair.first());
            accountTransfer(pair.second());
        }
        return pair;
    }

    synchronized boolean fullAppend(int count) {
        return appends.atEntryLimit(count);
    }

    /**
     * Queued peer replies are eligible for the normal ACK poll. Local
     * control and shutdown always terminate a split-publication wait.
     */
    synchronized boolean controlPending() {
        return !accepting || !changes.isEmpty() || !transfers.isEmpty();
    }

    synchronized boolean priorityWork() {
        return !accepting || !messages.isEmpty() || !changes.isEmpty() || !transfers.isEmpty();
    }

    /**
     * Only an empty, open inbox allows authorization to survive handoff.
     * A queued candidate or control work keeps the ordinary dispatcher turn.
     */
    synchronized boolean permitsFollowerHandoff() {
        return appends.isEmpty() && !priorityWork();
    }

    /**
     * Decodes outside the producer lock. The dispatcher or its exclusive
     * follower command may consume one matching head, never concurrently.
     */
    PeerRequest<Replication> takeAdjacentReplication(
            Function<PeerMessage, PeerRequest<Replication>> decode) {
        return takeAdjacent(this::adjacentPeer, decode);
    }

    /**
     * An already eligible commit can try one matching tail reply only when
     * that reply is the last peer barrier in front of waiting appends.
     */
    PeerRequest<ReplicationResult> takeCarryReply(
            Function<PeerMessage, PeerRequest<ReplicationResult>> decode) {
        return takeAdjacent(this::carryHead, decode);
    }

    private PeerMessage carryHead() {
        if (!accepting || appends.isEmpty() || !changes.isEmpty()
                || !transfers.isEmpty() || messages.size() != 1) {
            return null;
        }
        var head = messages.peek();
        return head.type() == MessageType.REPLICATION_RESULT ? head : null;
    }

    /**
     * The exclusive consumer decodes without the producer lock. A concurrent
     * priority change leaves the original head queued for ordinary handling.
     */
    private <T> T takeAdjacent(Supplier<PeerMessage> candidate, Function<PeerMessage, T> decode) {
        PeerMessage head;
        synchronized (this) {
            head = candidate.get();
        }
        T value = head == null ? null : decode.apply(head);
        if (value == null) {
            return null;
        }
        synchronized (this) {
            if (head != candidate.get()) {
                return null;
            }
            messages.remove();
            observation.peers().drained();
            return value;
        }
    }

    private PeerMessage adjacentPeer() {
        if (!accepting || !appends.isEmpty() || !changes.isEmpty() || !transfers.isEmpty()) {
            return null;
        }
        var head = messages.peek();
        return head != null && head.type() == MessageType.REPLICATION ? head : null;
    }

    private ReplicaInboxWork extractAppends(Consumer<List<Append>> handler) {
        return transferAppends(appends.drain(), handler);
    }

    private ReplicaInboxWork transferAppends(List<Append> batch, Consumer<List<Append>> handler) {
        if (batch.isEmpty()) {
            return null;
        }
        accountTransfer(batch);
        return new ReplicaInboxWork.Appends(batch, handler);
    }

    private void accountTransfer(List<Append> batch) {
        batch.forEach(request -> {
            observation.appends().drained();
            observation.bytes().queued(-request.payload().length - 33L);
        });
        preferAppend = false;
    }

    /**
     * Stops new publications without running rejection callbacks.
     */
    synchronized void closeAdmission() {
        accepting = false;
        wakeup.clear();
    }

    synchronized void stop(Throwable cause) {
        closeAdmission();
        while (messages.poll() != null) {
            observation.peers().drained();
        }
        appends.discard(append -> {
            observation.appends().drained();
            observation.bytes().queued(-append.payload().length - 33L);
            append.result().completeExceptionally(cause);
        });
        Change change;
        while ((change = changes.poll()) != null) {
            observation.changes().drained();
            change.result().completeExceptionally(cause);
        }
        Transfer transfer;
        while ((transfer = transfers.poll()) != null) {
            observation.transfers().drained();
            transfer.result().completeExceptionally(cause);
        }
    }
}
