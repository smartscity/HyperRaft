package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.election.ElectionState;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.observability.metric.AgentObservation;
import io.hyperraft.runtime.membership.MembershipView;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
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
    private java.util.concurrent.CompletionStage<Void> termination;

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

    synchronized boolean step() {
        if (!lifecycle.running()) {
            return false;
        }
        long started = System.nanoTime();
        boolean readProgress = false;
        try {
            long now = started;
            var progress = reads.step(now);
            readProgress = progress.worked();
            if (progress.admitted()) {
                return true;
            }
            boolean heartbeatProgress = protocol.heartbeat(now);
            boolean completionProgress = false;
            if (storage.busy()) {
                completionProgress = storage.complete();
                if (storage.busy()) {
                    boolean acknowledgementProgress = storage.permitsMemoryReplication()
                            && inbox.drainAcknowledgement(protocol::canObserveReplication, protocol::receive);
                    boolean replicationProgress = storage.permitsMemoryReplication()
                            && protocol.scheduleReplication();
                    return completionProgress || acknowledgementProgress || replicationProgress
                            || heartbeatProgress || readProgress;
                }
            }
            boolean transferProgress = protocol.transferTick(now);
            if (storage.busy()) {
                return true;
            }
            boolean snapshotProgress = protocol.snapshotTick();
            if (storage.busy()) {
                return true;
            }
            boolean membershipProgress = protocol.membershipTick();
            if (storage.busy()) {
                return true;
            }
            boolean governanceProgress = protocol.governanceTick(System.nanoTime());
            if (storage.busy()) {
                return true;
            }
            // Retire one eligible head ACK before selecting another append batch.
            // Never scan past term/conflict/control traffic or admit across I/O.
            boolean acknowledgementProgress = inbox.drainAcknowledgement(
                    protocol::canObserveReplication, protocol::receive);
            if (storage.busy()) {
                return true;
            }
            boolean inboundProgress = inbox.drainBatch(protocol::receive, protocol::append,
                    protocol::change, protocol::transferLeadership);
            if (storage.busy()) {
                return true;
            }
            boolean electionProgress = protocol.elect(System.nanoTime());
            if (storage.busy()) {
                return true;
            }
            boolean replicationProgress = protocol.scheduleReplication();
            return completionProgress
                    || electionProgress
                    || heartbeatProgress
                    || snapshotProgress
                    || membershipProgress
                    || inboundProgress
                    || transferProgress
                    || governanceProgress
                    || acknowledgementProgress
                    || replicationProgress
                    || readProgress;
        } catch (Throwable cause) {
            observation.failed();
            fail(
                    cause instanceof CompletionException && cause.getCause() != null
                            ? cause.getCause()
                            : cause);
            return readProgress;
        } finally {
            stateSampler.publish(false);
            observation.completedCycle(started);
        }
    }

    private void fail(Throwable cause) {
        lifecycle.fail(cause);
        terminate(cause);
    }

    synchronized void stop() {
        lifecycle.stop();
        terminate(new RuntimeFailure(Reason.SERVER_STOPPED));
    }

    private void terminate(Throwable cause) {
        if (termination != null) {
            return;
        }
        reads.requests().stop(cause);
        termination = protocol.stop(storage.pendingCompletion(), cause);
        storage.stop(cause);
        inbox.stop(cause);
        diagnostics.run();
        stateSampler.publish(true);
    }

    synchronized java.util.concurrent.CompletionStage<Void> stopAndDrain() {
        stop();
        return termination;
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
