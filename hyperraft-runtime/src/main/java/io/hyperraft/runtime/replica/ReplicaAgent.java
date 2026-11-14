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

import java.util.Optional;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;

/**
 * Server-dispatched execution order and lifecycle orchestration; never
 * allocates a worker.
 */
final class ReplicaAgent {
    private final ReplicaLifecycle lifecycle;
    private final ReplicaReadySignal readySignal;
    private final ReplicaInbox inbox;
    private final ReplicaStorage storage;
    private final ReplicaProtocol protocol;
    private final ReplicaReadFlow reads;
    private final ReplicaDiagnostics diagnostics;
    private final ReplicaStateSampler stateSampler;
    private final AgentObservation observation;
    private final ReplicaTurnBudget budget = new ReplicaTurnBudget();
    private final Consumer<PeerMessage> peerHandler;
    private final Consumer<List<ReplicaInbox.Append>> appendHandler;
    private final Consumer<ReplicaInbox.Change> changeHandler;
    private final Consumer<ReplicaInbox.Transfer> transferHandler;
    private final Predicate<PeerMessage> acknowledgementEligible;
    private java.util.concurrent.CompletionStage<Void> termination;

    /**
     * Binds reusable callbacks once; owner turns allocate no callback adapters.
     */
    ReplicaAgent(ReplicaLifecycle lifecycle, ReplicaInbox inbox, ReplicaStorage storage,
                 ReplicaProtocol protocol, ReplicaReadFlow reads, ReplicaDiagnostics diagnostics,
                 ReplicaStateSampler stateSampler, AgentObservation observation, ReplicaReadySignal readySignal) {
        this.lifecycle = lifecycle;
        this.readySignal = readySignal;
        this.inbox = inbox;
        this.storage = storage;
        this.protocol = protocol;
        this.reads = reads;
        this.diagnostics = diagnostics;
        this.stateSampler = stateSampler;
        this.observation = observation;
        peerHandler = protocol::receive;
        appendHandler = protocol::append;
        changeHandler = protocol::change;
        transferHandler = protocol::transferLeadership;
        acknowledgementEligible = protocol::canObserveReplication;
    }

    CompletableFuture<LogEntry> append(byte[] payload,
            io.hyperraft.runtime.state.WriteApplication application, long expectedTerm) {
        return inbox.append(payload, application, expectedTerm);
    }

    synchronized void configureReplication(io.hyperraft.runtime.config.ReplicationWindowSettings settings) {
        lifecycle.requireNew();
        protocol.configureReplication(settings);
    }

    synchronized void configureAppends(io.hyperraft.runtime.config.AppendSettings settings) {
        lifecycle.requireNew();
        inbox.configureAppends(settings);
        protocol.configureAppends(settings);
    }

    synchronized void start(ExecutorService executor) {
        lifecycle.requireNew();
        protocol.start(storage.start(executor));
        lifecycle.start();
        inbox.start();
        diagnostics.run();
        stateSampler.publish(true);
    }

    void bindReady(Runnable ready) {
        readySignal.bind(ready);
    }

    void unbindReady(Runnable ready) {
        readySignal.unbind(ready);
    }

    /**
     * Aggregates eligible owner deadlines while holding only the protocol owner lock.
     */
    synchronized long nextDeadlineNanos() {
        if (!lifecycle.running()) {
            return Long.MAX_VALUE;
        }
        return Math.min(stateSampler.nextDeadlineNanos(),
                Math.min(reads.nextDeadlineNanos(), protocol.nextDeadlineNanos(storage.busy())));
    }

    synchronized boolean step() {
        return executeTurn(System.nanoTime());
    }

    /**
     * Runs the same owner turn with an explicitly supplied monotonic origin.
     *
     * <p>Package peers can exercise count and expired-deadline boundaries without
     * relying on the speed of a cold JVM. Production dispatch uses {@link #step()}.
     * The origin does not change configured limits or interrupt an operation;
     * deterministic tests isolate unrelated heartbeat and election deadlines.
     */
    synchronized boolean step(long started) {
        return executeTurn(started);
    }

    private boolean executeTurn(long started) {
        if (!lifecycle.running()) {
            return false;
        }
        boolean turnOpen = false;
        try {
            storage.beginTurn();
            turnOpen = true;
            protocol.beginTurn();
            budget.begin(started);
            boolean worked = stepOwner(started, budget.deadline());
            protocol.sealTurnIntentions();
            storage.finishTurn();
            turnOpen = false;
            boolean replicationProgress = protocol.pumpReadyPeers();
            return worked || replicationProgress;
        } catch (Throwable cause) {
            observation.failed();
            fail(cause instanceof CompletionException && cause.getCause() != null
                    ? cause.getCause() : cause);
            return false;
        } finally {
            if (turnOpen) {
                protocol.cancelTurn();
                storage.abortTurn();
            }
            stateSampler.publish(false);
            observation.completedCycle(started);
        }
    }

    private boolean stepOwner(long now, long deadline) {
        var progress = reads.step(now);
        boolean readProgress = progress.worked();
        if (progress.admitted()) {
            return true;
        }
        boolean heartbeatProgress = protocol.heartbeat(now);
        boolean completionProgress = false;
        if (storage.busy()) {
            completionProgress = storage.completeBatch(budget.completionLimit(), deadline);
            protocol.flushProgress();
            if (storage.busy()) {
                return progressWhileStoring(deadline, completionProgress)
                        || completionProgress || heartbeatProgress || readProgress;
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
        boolean inboundProgress = budget.appendOpportunity()
                && inbox.drainBatch(peerHandler, appendHandler, changeHandler, transferHandler);
        if (storage.busy()) {
            progressWhileStoring(deadline, inboundProgress);
            return true;
        }
        boolean electionProgress = protocol.elect(System.nanoTime());
        if (storage.busy()) {
            return true;
        }
        boolean replicationProgress = protocol.scheduleReplication();
        return completionProgress || electionProgress || heartbeatProgress || snapshotProgress
                || membershipProgress || inboundProgress || transferProgress || governanceProgress
                || replicationProgress || readProgress;
    }

    /**
     * Alternates small ready-completion, eligible-ACK and append opportunities.
     *
     * <p>The outer completion or inbox drain already spends round one's allowance.
     * Its successful work is carried into this round's continuation decision once,
     * without reserving that allowance again. Each category still gets its first
     * opportunity after an earlier pause. Later rounds are bounded by the shared
     * turn deadline and remaining quotas. A
     * blocking head message remains a barrier; an idle queue returns to control
     * ticks on the next owner turn before more local appends are admitted.
     */
    private boolean progressWhileStoring(long deadline, boolean initialRoundWork) {
        if (!storage.permitsMemoryReplication()) {
            return false;
        }
        boolean worked = false;
        do {
            int completions = budget.completionLimit();
            boolean roundWork = completions > 0 && storage.completeBatch(completions, deadline);
            roundWork = initialRoundWork || roundWork;
            initialRoundWork = false;
            if (!storage.permitsMemoryReplication()) {
                protocol.flushProgress();
                return roundWork || worked;
            }
            int acknowledgements = budget.acknowledgementLimit();
            for (int count = 0; count < acknowledgements
                    && (count == 0 || System.nanoTime() < deadline); count++) {
                if (!inbox.drainAcknowledgement(acknowledgementEligible, peerHandler)) {
                    break;
                }
                roundWork = true;
            }
            protocol.flushProgress();
            if (budget.appendOpportunity()
                    && inbox.drainAhead(appendHandler, protocol.appendCapacity())) {
                roundWork = true;
            }
            roundWork = protocol.scheduleReplication() || roundWork;
            worked = roundWork || worked;
            if (!roundWork || !storage.permitsMemoryReplication()) {
                break;
            }
        } while (budget.nextRound(System.nanoTime()));
        return worked;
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
        readySignal.signal();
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
