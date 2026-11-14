package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.membership.MembershipView;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.transport.peer.PeerMessage;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import java.util.concurrent.CompletionStage;

/**
 * Coordinates the four protocol flows; owns no term, vote, replication
 * progress, or I/O state.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ReplicaProtocol {
    private final LeadershipProtocol leadership;
    private final LeaderReplicationFlow leader;
    private final FollowerSnapshotFlow snapshots;
    private final LeaderAppendFlow appends;
    private final PeerMessageDispatcher messages;
    private final MembershipChangeFlow changes;
    private final MembershipLog membership;
    private final GovernedMembershipStep governed;

    void start(ElectionMetadata metadata) {
        leadership.restore(metadata);
        governed.open();
        leader.stop();
    }

    void beginTurn() {
        leader.beginTurn();
    }

    void sealTurnIntentions() {
        leader.sealTurnIntentions();
    }

    boolean pumpReadyPeers() {
        return leader.pumpReadyPeers();
    }

    void flushProgress() {
        leader.flushProgress();
    }

    void cancelTurn() {
        leader.cancelTurn();
    }

    long nextDeadlineNanos(boolean storageBusy) {
        long next = leader.nextDeadlineNanos();
        if (!storageBusy) {
            next = Math.min(next, Math.min(leadership.nextDeadlineNanos(), governed.nextDeadlineNanos()));
        }
        return next;
    }

    boolean heartbeat(long now) {
        return leader.tick(now);
    }

    void configureReplication(io.hyperraft.runtime.config.ReplicationWindowSettings settings) {
        leader.configure(settings);
    }

    void configureAppends(io.hyperraft.runtime.config.AppendSettings settings) {
        appends.configure(settings);
    }

    AppendCapacity appendCapacity() {
        return appends.capacity();
    }

    boolean canObserveReplication(PeerMessage message) {
        return leader.canObserve(message);
    }

    boolean scheduleReplication() {
        return leader.schedule();
    }

    boolean snapshotTick() {
        return snapshots.tick();
    }

    boolean snapshotInstalling() {
        return snapshots.installing();
    }

    boolean membershipTick() {
        return changes.tick();
    }

    boolean governanceTick(long now) {
        return governed.tick(now);
    }

    boolean elect(long now) {
        return leadership.tick(now);
    }

    boolean transferTick(long now) {
        return leadership.transferTick(now);
    }

    ReplicaTransfers transfers() {
        return leadership.requests();
    }

    ReplicaGovernance governance() {
        return governed.requests();
    }

    void receive(PeerMessage message) {
        messages.accept(message);
    }

    void append(java.util.List<ReplicaInbox.Append> request) {
        appends.append(request);
    }

    void change(ReplicaInbox.Change request) {
        if (governed.requests().enabled()) {
            request.result().completeExceptionally(new io.hyperraft.core.governance.AdminStepFailure(
                    io.hyperraft.core.governance.AdminStepFailure.Reason.UPGRADE_REQUIRED));
            return;
        }
        if (leadership.governanceBlocked()) {
            request.result().completeExceptionally(new io.hyperraft.runtime.failure.RuntimeFailure(
                    io.hyperraft.runtime.failure.RuntimeFailure.Reason.LEADERSHIP_TRANSFER_IN_PROGRESS));
            return;
        }
        changes.change(request);
    }

    void transferLeadership(ReplicaInbox.Transfer request) {
        request.result().completeExceptionally(new io.hyperraft.runtime.replica.transfer.TransferFailure(
                io.hyperraft.runtime.replica.transfer.TransferFailure.Reason.TRANSFER_API_UPGRADE_REQUIRED));
    }

    GroupMembership membership() {
        return membership.current();
    }

    MembershipView membershipView() {
        return changes.view();
    }

    void snapshotBaseline(GroupMembership configuration, long index) {
        membership.snapshotBaseline(configuration, index);
    }

    CompletionStage<Void> stop(CompletionStage<Void> pendingIo, Throwable cause) {
        leadership.stop(cause);
        governed.stop(cause);
        if (changes != null) {
            changes.stop(cause);
        }
        return leader.stop(pendingIo).thenCombine(snapshots.stop(pendingIo), (left, right) -> null);
    }

    CompletionStage<Void> stop(CompletionStage<Void> pendingIo) {
        return stop(pendingIo, new io.hyperraft.runtime.failure.RuntimeFailure(
                io.hyperraft.runtime.failure.RuntimeFailure.Reason.SERVER_STOPPED));
    }

    ReplicationProgress progress(NodeId peer) {
        return leader.progress(peer);
    }

    java.util.Map<String, Long> transferBarriers() {
        return leadership.transferBarriers();
    }
}
