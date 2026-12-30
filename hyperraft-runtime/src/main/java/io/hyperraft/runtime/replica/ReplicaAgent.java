package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.election.ElectionState;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.observability.metric.AgentObservation;
import io.hyperraft.runtime.membership.MembershipView;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;

/**
 * Server-dispatched execution order and lifecycle orchestration; never
 * allocates a worker.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ReplicaAgent {
    private final ReplicaLifecycle lifecycle;
    private final ReplicaInbox inbox;
    private final ReplicaStorage storage;
    private final ReplicaProtocol protocol;
    private final ReplicaReadFlow reads;
    private final ReplicaDiagnostics diagnostics;
    private final ReplicaStateSampler stateSampler;
    private final AgentObservation observation;
    private final InboxPolling polling;
    private boolean dispatching;

    CompletableFuture<LogEntry> append(byte[] payload,
            io.hyperraft.runtime.state.WriteApplication application, long expectedTerm) {
        return inbox.append(payload, application, expectedTerm);
    }

    synchronized void configureReplication(io.hyperraft.runtime.config.ReplicationWindowSettings settings) {
        lifecycle.requireNew();
        protocol.configureReplication(settings);
    }

    synchronized void configureAppends(io.hyperraft.runtime.config.AppendSettings settings) {
        inbox.configureAppends(settings);
    }

    synchronized void start(ExecutorService executor) {
        lifecycle.requireNew();
        protocol.start(storage.start(executor));
        lifecycle.start();
        inbox.start();
        diagnostics.run();
        stateSampler.publish(true);
    }

    /**
     * Serializes a roster handoff with storage admission and shutdown.
     */
    synchronized void routePublications(PublicationLane lane) {
        if (lifecycle.running()) {
            storage.routePublications(lane);
        }
    }

    /**
     * Only the dispatcher checks a quiescent follower. A pending follower
     * write is resumed by its own outcome. Otherwise register every source
     * of new local work before allowing the dispatcher to wait.
     */
    synchronized boolean armFollower(CompletionBatch events, long horizon) {
        if (dispatching || !lifecycle.running()) {
            return false;
        }
        if (storage.busy()) {
            return storage.awaitingFollowerStorage();
        }
        return reads.quietFollower(horizon) && !protocol.snapshotInstalling()
                && inbox.armFollower(events) && protocol.transfers().armFollower(events)
                && protocol.governance().armFollower(events);
    }

    /**
     * After a quiet pass, subscribe to every source that can advance a
     * leader while its one data or commit command is on the worker. Keep
     * stop, roster handoff and admission serialized with this decision.
     */
    synchronized boolean armPublication(CompletionBatch events, long horizon) {
        return !dispatching && lifecycle.running() && storage.awaitingPublication(events)
                && protocol.quietPublication(horizon) && reads.requests().armPublication(events)
                && inbox.armPublication(events) && protocol.transfers().armFollower(events)
                && protocol.governance().armFollower(events);
    }

    synchronized ReplicaTurn step() {
        if (dispatching || !lifecycle.running()) {
            return ReplicaTurn.IDLE;
        }
        long started = System.nanoTime();
        boolean readProgress = false;
        dispatching = true;
        try {
            storage.checkFailure();
            long now = started;
            readProgress = reads.step(now);
            if (!lifecycle.running()) {
                return ReplicaTurn.ACTIVE;
            }
            ReplicaTurn progress;
            try {
                progress = dispatch(now, readProgress);
            } finally {
                protocol.finishFollowerTurn();
            }
            if (lifecycle.running() && storage.awaitingTailDispatch()) {
                protocol.stageCommitCarrier();
                storage.dispatchTail();
            }
            return progress;
        } catch (Throwable cause) {
            if (lifecycle.running()) {
                observation.failed();
                beginStop(cause instanceof CompletionException && cause.getCause() != null
                        ? cause.getCause() : cause);
            }
            return ReplicaTurn.observed(readProgress);
        } finally {
            dispatching = false;
            if (lifecycle.running()) {
                stateSampler.publish(false);
            } else {
                finishStop();
            }
            observation.completedCycle(started);
        }
    }

    /**
     * Runs the normal bounded turn. The outer owner closes the storage
     * handoff even when an earlier protocol barrier ends this pass.
     */
    private ReplicaTurn dispatch(long now, boolean readProgress) {
        boolean heartbeatProgress = protocol.heartbeat(now);
        if (!lifecycle.running()) {
            return ReplicaTurn.ACTIVE;
        }
        boolean completionProgress = false;
        boolean follower = storage.followerAppendPending();
        if (storage.busy()) {
            if (storage.collectingPublication()) {
                collectReadyAcknowledgements();
                if (!lifecycle.running()) {
                    return ReplicaTurn.ACTIVE;
                }
            }
            completionProgress = storage.complete();
            if (!lifecycle.running()) {
                return ReplicaTurn.ACTIVE;
            }
            if (storage.busy()) {
                boolean acknowledgementProgress = storage.permitsMemoryReplication()
                        && polling.acknowledgement().getAsBoolean();
                if (!lifecycle.running()) {
                    return ReplicaTurn.ACTIVE;
                }
                boolean replicationProgress = storage.permitsMemoryReplication()
                        && protocol.scheduleReplication();
                boolean staged = storage.permitsReservation() && protocol.stageAppend();
                return ReplicaTurn.observed(staged || completionProgress || acknowledgementProgress || replicationProgress
                        || heartbeatProgress || readProgress);
            }
        }
        if (protocol.priorApplyPending()) {
            if (protocol.yieldToPriorApply()) {
                return ReplicaTurn.observed(completionProgress || heartbeatProgress || readProgress);
            }
            if (turnInterrupted()) {
                return ReplicaTurn.ACTIVE;
            }
        }
        if (storage.pipeline() && protocol.awaitingAppendAck(System.nanoTime())) {
            if (polling.acknowledgement().getAsBoolean()) {
                return ReplicaTurn.ACTIVE;
            }
            if (!inbox.priorityWork()) {
                // Let a newly caught-up voter send or retry the current
                // tail even while another peer holds the last credit.
                boolean sent = protocol.scheduleReplication();
                if (turnInterrupted()) {
                    return ReplicaTurn.ACTIVE;
                }
                boolean staged = protocol.stageAppend();
                return ReplicaTurn.observed(staged || sent || completionProgress || heartbeatProgress || readProgress);
            }
        }
        if ((completionProgress || storage.pipeline()) && protocol.resumeAppend()) {
            return ReplicaTurn.ACTIVE;
        }
        boolean transferProgress = protocol.transferTick(now);
        if (turnInterrupted()) {
            return ReplicaTurn.ACTIVE;
        }
        boolean snapshotProgress = protocol.snapshotTick();
        if (turnInterrupted()) {
            return ReplicaTurn.ACTIVE;
        }
        boolean membershipProgress = protocol.membershipTick();
        if (turnInterrupted()) {
            return ReplicaTurn.ACTIVE;
        }
        boolean governanceProgress = protocol.governanceTick(System.nanoTime());
        if (turnInterrupted()) {
            return ReplicaTurn.ACTIVE;
        }
        protocol.resumeDeferredReplication();
        if (turnInterrupted()) {
            return ReplicaTurn.ACTIVE;
        }
        boolean inboundProgress = polling.batch().getAsBoolean();
        if (turnInterrupted()) {
            return ReplicaTurn.ACTIVE;
        }
        boolean electionProgress = protocol.elect(System.nanoTime());
        if (turnInterrupted()) {
            return ReplicaTurn.ACTIVE;
        }
        boolean replicationProgress = protocol.scheduleReplication();
        boolean active = electionProgress
                || heartbeatProgress
                || snapshotProgress
                || membershipProgress
                || inboundProgress
                || transferProgress
                || governanceProgress
                || replicationProgress
                || readProgress;
        if (!active && follower && completionProgress) {
            return ReplicaTurn.FOLLOWER_DRAINED;
        }
        return ReplicaTurn.observed(active || completionProgress);
    }

    /**
     * Serializes the idle check with stop and the publication of new work.
     */
    synchronized boolean awaitingFollowerStorage() {
        return !dispatching && lifecycle.running() && storage.awaitingFollowerStorage();
    }

    private boolean turnInterrupted() {
        return storage.busy() || !lifecycle.running() || protocol.priorApplyPending();
    }

    /**
     * Collect two head successes at most, with one optional extra pass for
     * a paired publication. Two RPCs to two Followers can leave four replies.
     * Do not wait, skip a message or extend the pass for larger Groups.
     */
    private void collectReadyAcknowledgements() {
        for (int i = 0; i < 2 && lifecycle.running(); i++) {
            if (!polling.acknowledgement().getAsBoolean()) {
                return;
            }
        }
        if (!storage.collectingPairedAppend()) {
            return;
        }
        for (int i = 0; i < 2 && lifecycle.running(); i++) {
            if (protocol.transfers().hasPending() || protocol.governance().hasPending()
                    || !polling.additional().getAsBoolean()) {
                return;
            }
        }
    }

    synchronized void stop() {
        beginStop(null);
    }

    /**
     * Closes admission synchronously, even for a stop inside a callback.
     * A reentrant dispatcher still owns any in-progress executor handoff.
     */
    private void beginStop(Throwable failure) {
        if (!lifecycle.beginStop(failure)) {
            return;
        }
        storage.closeAdmission();
        inbox.closeAdmission();
        protocol.transfers().closeAdmission();
        protocol.governance().closeAdmission();
        if (!dispatching) {
            finishStop();
        }
    }

    /**
     * Detaches protocol work once the current turn can no longer install
     * another operation. Snapshot owners retain the real I/O completion.
     */
    private void finishStop() {
        var cause = lifecycle.stopCause();
        CompletionStage<Void> cleanup;
        try {
            reads.requests().stop(cause);
            cleanup = protocol.stop(storage.pendingCompletion(), cause);
            storage.stop(cause);
            inbox.stop(cause);
            diagnostics.stopped();
            stateSampler.publish(true);
        } catch (RuntimeException | Error failure) {
            lifecycle.drainAfter(CompletableFuture.failedFuture(failure));
            throw failure;
        }
        lifecycle.drainAfter(cleanup);
    }

    synchronized CompletionStage<Void> stopAndDrain() {
        stop();
        return lifecycle.drain();
    }

    PeerAdmission receive(PeerMessage message) {
        return inbox.receive(message);
    }

    /**
     * Carries a reserved local result handle to binding before durable append.
     */
    CompletableFuture<LogEntry> append(byte[] payload,
            io.hyperraft.runtime.state.WriteApplication application) {
        return inbox.append(payload, application);
    }

    CompletableFuture<LogEntry> append(byte[] payload) {
        return inbox.append(payload);
    }

    CompletableFuture<GroupMembership> change(ReplicaInbox.MembershipAction action,
                                              NodeId target) {
        return inbox.change(action, target);
    }

    CompletableFuture<GroupMembership> replaceVoter(NodeId source, NodeId target,
                                                     boolean retainSourceAsLearner) {
        return inbox.replaceVoter(source, target, retainSourceAsLearner);
    }

    CompletableFuture<NodeId> transferLeadership(NodeId target) {
        return inbox.transferLeadership(target);
    }

    ReplicaTransfers transfers() {
        return protocol.transfers();
    }

    ReplicaGovernance governance() {
        return protocol.governance();
    }

    GroupMembership membership() {
        return protocol.membership();
    }

    synchronized boolean snapshotInstalling() {
        return protocol.snapshotInstalling();
    }

    MembershipView membershipView() {
        return protocol.membershipView();
    }

    void snapshotBaseline(GroupMembership membership, long index) {
        protocol.snapshotBaseline(membership, index);
    }

    CompletableFuture<Long> readIndex(long deadline) {
        return reads.requests().admit(deadline);
    }

    boolean running() {
        return lifecycle.running();
    }

    ReplicaView view() {
        return diagnostics.view();
    }

    io.hyperraft.transport.rpc.AdminReplicaState stateSample() {
        return stateSampler.sample();
    }

    ElectionState electionState() {
        return diagnostics.electionState();
    }

    ReplicationProgress progress(NodeId peer) {
        return protocol.progress(peer);
    }

    Optional<LogEntry> entry(long index) {
        return storage.log().entry(index);
    }
}
