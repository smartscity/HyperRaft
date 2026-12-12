package io.hyperraft.runtime.replica.readindex;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.observability.metric.ReadIndexObservation;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Coordinates leader confirmation for ReadIndex requests on one replica.
 *
 * <p>The serial replica dispatcher owns this coordinator. Batch admission and
 * expiry belong to {@link ReadIndexBatches}; each {@link ReadIndexBatch} owns
 * its distinct-voter acknowledgements. Successful confirmation returns a log
 * barrier and does not imply that the state machine has applied that barrier.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class ReadIndexCoordinator {
    /**
     * Sends one correlated heartbeat through the replica's existing transport path.
     */
    @FunctionalInterface
    public interface PeerSender {
        void send(NodeId peer, long requestId, long term, long commitIndex);
    }

    private final NodeId localNode;
    private final Supplier<GroupMembership> membership;
    private final LongSupplier requestIds;
    private final PeerSender sender;
    private final ReadIndexBatches batches;
    private final ReadIndexObservation observation;
    private long term;
    private GroupMembership pendingMembership;

    public ReadIndexCoordinator(
            NodeId localNode,
            GroupMembership membership,
            ReadSettings settings,
            LongSupplier requestIds,
            PeerSender sender) {
        this(localNode, () -> membership, settings, requestIds, sender);
    }

    /**
     * Admits reads against the current log-backed voter configuration.
     */
    public ReadIndexCoordinator(
            NodeId localNode,
            Supplier<GroupMembership> membership,
            ReadSettings settings,
            LongSupplier requestIds,
            PeerSender sender) {
        this(localNode, membership, settings, requestIds, sender,
                ReadIndexObservation.disabled());
    }

    public ReadIndexCoordinator(
            NodeId localNode,
            Supplier<GroupMembership> membership,
            ReadSettings settings,
            LongSupplier requestIds,
            PeerSender sender,
            ReadIndexObservation observation) {
        this(localNode, membership, settings, requestIds, sender, observation,
                QueueSlot.DISABLED);
    }

    /**
     * Binds the queue owner to one pre-registered Group contribution.
     */
    public ReadIndexCoordinator(
            NodeId localNode,
            Supplier<GroupMembership> membership,
            ReadSettings settings,
            LongSupplier requestIds,
            PeerSender sender,
            ReadIndexObservation observation,
            QueueSlot queueObservation) {
        this(localNode, membership, requestIds, sender,
                new ReadIndexBatches(membership, settings, queueObservation), observation);
    }

    /**
     * Admit a leader-only read into the current term's bounded batch collection.
     * @param currentTerm the replica's current term
     * @param leader whether the replica currently holds leadership
     * @param deadlineNanos the absolute local deadline
     * @param result the future completed with a quorum-confirmed log barrier
     * @param now the current monotonic time
     */
    public void admit(
            long currentTerm,
            boolean leader,
            long deadlineNanos,
            CompletableFuture<Long> result,
            long now) {
        if (!leader) {
            result.completeExceptionally(new RuntimeFailure(Reason.NOT_LEADER));
            return;
        }
        if (now >= deadlineNanos) {
            result.completeExceptionally(new RuntimeFailure(Reason.TIMEOUT));
            return;
        }
        GroupMembership current = membership.get();
        if (!batches.empty() && (term != currentTerm
                || !current.equals(pendingMembership))) {
            invalidate(Reason.LEADERSHIP_CHANGED);
        }
        term = currentTerm;
        pendingMembership = current;
        batches.admit(deadlineNanos, result, now);
    }

    /**
     * Expire pending reads and start an eligible batch after the current-term barrier.
     * @param now the current monotonic time
     * @param currentTerm the replica's current term
     * @param leader whether the replica currently holds leadership
     * @param currentTermReady whether a current-term entry has been committed
     * @param commitIndex the current committed log index
     * @return whether expiry, invalidation, round initiation or retry did work
     */
    public boolean tick(
            long now,
            long currentTerm,
            boolean leader,
            boolean currentTermReady,
            long commitIndex) {
        if (batches.empty()) {
            return false;
        }
        if (!leader || term != currentTerm
                || !membership.get().equals(pendingMembership)) {
            invalidate(leader ? Reason.LEADERSHIP_CHANGED : Reason.NOT_LEADER);
            return true;
        }
        boolean expired = batches.expire(now);
        if (!currentTermReady) {
            return expired;
        }
        ReadIndexBatch next = batches.startNext();
        if (next != null) {
            startRound(next, commitIndex, now);
            return true;
        }
        var active = batches.active();
        if (active != null && active.beginRetryIfDue(now)) {
            sendProbes(active, commitIndex);
            return true;
        }
        return expired;
    }

    /**
     * Correlate a same-term peer response with the active confirmation round.
     * @param peer the responding member
     * @param requestId the heartbeat correlation ID
     * @param result the peer's replication outcome
     * @param currentTerm the replica's current term
     * @param commitIndex the barrier to return once the quorum is confirmed
     * @return whether the response belongs to the active round
     */
    public boolean onReplicationResult(
            NodeId peer,
            long requestId,
            ReplicationResult result,
            long currentTerm,
            long commitIndex) {
        ReadIndexBatch batch = batches.active();
        if (batch == null
                || term != currentTerm
                || !membership.get().equals(pendingMembership)
                || result.term() != term
                || !membership.get().isVoter(peer)) {
            return false;
        }
        if (!batch.acknowledge(peer, requestId, result.success())) {
            return false;
        }
        if (result.success() && batch.hasQuorum()) {
            observation.quorumCompleted(System.nanoTime() - batch.startedNanos());
            batches.complete(commitIndex);
        }
        return true;
    }

    /**
     * Fail and detach every pending batch after leadership loss or shutdown.
     * @param reason the terminal outcome for each pending read
     */
    public void invalidate(Reason reason) {
        batches.invalidate(reason);
    }

    private void startRound(ReadIndexBatch batch, long commitIndex, long now) {
        batch.begin(localNode, now);
        observation.batchStarted(batch.size());
        if (batch.hasQuorum()) {
            observation.quorumCompleted(System.nanoTime() - batch.startedNanos());
            batches.complete(commitIndex);
            return;
        }
        sendProbes(batch, commitIndex);
    }

    /**
     * Confirms only missing voters in the same frozen batch and configuration.
     */
    private void sendProbes(ReadIndexBatch batch, long commitIndex) {
        for (NodeId peer : pendingMembership.configuration().voters()) {
            if (!batch.confirmed(peer)) {
                var probe = batch.probe(peer, commitIndex, requestIds);
                sender.send(peer, probe.requestId(), term, probe.commitIndex());
            }
        }
    }
}
