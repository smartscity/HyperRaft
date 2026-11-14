package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.observability.metric.ReplicationObservation;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.runtime.replica.election.ReplicaElection;

import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Leader replication orchestration; progress decisions remain in the
 * Replication module.
 */
final class LeaderReplicationFlow {
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final ReplicaPeerChannel peers;
    private final LeaderReplicationSession session;
    private final LeaderSnapshotFlow snapshots;
    private final Runnable committed;
    private final ReplicationObservation observation;
    private final PeerSendQueue queuedPeers;
    private final ReplicaWriteTimeline timeline;
    private final java.util.function.Predicate<NodeId> appendRetryEligible;
    private final AcceptedLeaderLog accepted = new AcceptedLeaderLog();
    private final LeaderProgressBatch progressBatch = new LeaderProgressBatch();

    LeaderReplicationFlow(ReplicaElection election, ReplicaStorage storage,
                          ReplicaPeerChannel peers, LeaderReplicationSession session,
                          LeaderSnapshotFlow snapshots, Runnable committed,
                          ReplicationObservation observation, QueueSlot peerOutbound, ReplicaWriteTimeline timeline) {
        this.timeline = timeline;
        this.election = election;
        this.storage = storage;
        this.peers = peers;
        this.session = session;
        this.snapshots = snapshots;
        appendRetryEligible = peer -> !snapshots.transferring(peer) && !session.needsSnapshot(peer);
        this.committed = committed;
        this.observation = observation;
        this.queuedPeers = new PeerSendQueue(1024, peerOutbound);
    }

    void configure(io.hyperraft.runtime.config.ReplicationWindowSettings settings) {
        session.configure(settings);
    }

    void configureAppends(io.hyperraft.runtime.config.AppendSettings settings) {
        accepted.configure(settings);
    }

    void beginTurn() {
        progressBatch.begin();
    }

    /**
     * Seals owner-qualified commit and replication intentions without encoding sends.
     *
     * <p>The storage submission scope remains open during this call, preserving
     * adjacent append/commit fusion. The owner closes that scope and starts any
     * idle consumer before calling {@link #pumpReadyPeers()}.
     */
    void sealTurnIntentions() {
        progressBatch.finish(this::advanceCommit, this::sendAll);
    }

    /**
     * Performs the bounded final send pass after storage can run independently.
     *
     * <p>Reports actual send or cold-read progress, not a blocked intention.
     * Remaining runnable peer work retains the existing queue and window rules;
     * a successful pass prevents the dispatcher from treating this turn as idle.
     */
    boolean pumpReadyPeers() {
        return !queuedPeers.isEmpty() && pump();
    }

    void flushProgress() {
        progressBatch.flush(this::advanceCommit, this::sendAll);
    }

    void cancelTurn() {
        progressBatch.cancel();
    }

    void appendDurable(List<LogEntry> batch) {
        accepted.durable(batch.getLast().index());
        advanceCommit();
        sendAll();
    }

    void start() {
        accepted.clear();
        session.start();
        var log = storage.log();
        if (log.term(log.commitIndex()) == election.currentTerm()) {
            heartbeat(System.nanoTime());
        } else {
            LogEntry noOp =
                    new LogEntry(
                            log.lastIndex() + 1,
                            election.currentTerm(),
                            LogEntryKind.NO_OP,
                            new byte[0]);
            storage.submit(
                    () -> log.append(noOp),
                    () -> {
                        heartbeat(System.nanoTime());
                        advanceCommit();
                    },
                    ignored -> {});
        }
    }

    long nextDeadlineNanos() {
        if (!isLeader()) {
            return Long.MAX_VALUE;
        }
        long next = session.heartbeatDeadlineNanos();
        if (!storage.busy() || storage.permitsMemoryReplication()) {
            next = Math.min(next, session.retryDeadlineNanos(appendRetryEligible));
        }
        if (!storage.busy()) {
            next = Math.min(next, snapshots.nextDeadlineNanos(System.nanoTime()));
        }
        return next;
    }

    boolean tick(long now) {
        if (!isLeader()) {
            return false;
        }
        if (session.heartbeatDue(now)) {
            heartbeat(now);
            return true;
        }
        if (((!storage.busy() || storage.permitsMemoryReplication())
                && session.retryDeadlineNanos(appendRetryEligible) <= now)
                || (!storage.busy() && snapshots.nextDeadlineNanos(now) <= now)) {
            sendAll();
        }
        return false;
    }

    private void heartbeat(long now) {
        session.heartbeatSent(now);
        for (NodeId peer : peers.peers()) {
            if (!storage.busy() && session.progress(peer) != null && session.ready(peer, now)
                    && !session.needsSnapshot(peer)) {
                var request = session.next(peer, election.currentTerm(),
                        storage.log().commitIndex(), List.of());
                peers.replicate(peer, peers.nextRequestId(), request);
                observation.sent(0, 0);
            }
        }
        sendAll();
    }

    void sendAll() {
        if (progressBatch.deferReplication() || !isLeader()) {
            return;
        }
        session.reconfigure();
        for (NodeId peer : peers.peers()) {
            send(peer);
        }
    }

    /**
     * Retains a bounded accepted prefix and captures sendable immutable batches.
     *
     * <p>The Replica owner has completed term/vote persistence before admission.
     * An accepted prefix may supply replication before local append completion;
     * it never supplies commit eligibility or changes the durable log view.
     */
    AppendReplicationPlan prepareAppend(List<LogEntry> entries) {
        accepted.accept(election.currentTerm(), storage.log().lastIndex(), entries);
        if (progressBatch.deferReplication()) {
            return new AppendReplicationPlan(election.currentTerm(), List.of());
        }
        session.reconfigure();
        var offers = new java.util.ArrayList<AppendReplicationPlan.Offer>();
        long now = System.nanoTime();
        for (NodeId peer : peers.peers()) {
            ReplicationProgress progress = session.progress(peer);
            if (progress != null && session.readyForAppend(peer, now) && !session.needsSnapshot(peer)) {
                var request = acceptedReplication(peer);
                if (request != null) {
                    offers.add(new AppendReplicationPlan.Offer(peer, request));
                }
            }
        }
        return new AppendReplicationPlan(election.currentTerm(), offers);
    }

    /**
     * Overlaps peer persistence with an already accepted local storage operation.
     *
     * <p>ReplicaAgent may observe same-term successful ACKs while the append is pending.
     * A failed operation stops the lifetime and clears the session. A successful
     * operation publishes durable lastIndex before deferred ACKs can update matches.
     */
    void sendAppend(AppendReplicationPlan plan) {
        if (!isLeader() || election.currentTerm() != plan.term() || !storage.busy()) {
            throw new IllegalStateException("append replication outside its storage epoch");
        }
        for (AppendReplicationPlan.Offer offer : plan.offers()) {
            long id = peers.nextRequestId();
            session.track(offer.peer(), id, offer.request(), System.nanoTime());
            peers.replicate(offer.peer(), id, offer.request());
            timeline.record(io.hyperraft.observability.WriteTimeline.Stage.SENT, offer.request().entries());
            observation.sent(offer.request().entries().size(), offer.request().entries().stream()
                    .mapToLong(LogEntry::payloadLength).sum());
        }
    }

    private io.hyperraft.core.protocol.Replication acceptedReplication(NodeId peer) {
        return accepted.next(election.leaderId(), election.currentTerm(),
                storage.log().commitIndex(), session.nextIndex(peer), storage.log());
    }

    private void send(NodeId peer) {
        queuedPeers.offer(peer);
    }

    /**
     * Retains peer work until the current bounded admission turn has completed.
     *
     * <p>Capturing a tiny first batch mid-turn would occupy W1 while more entries
     * from that same turn are already being admitted. Commit flushes stay prompt;
     * replication uses the final accepted prefix without waiting for new arrivals.
     */
    boolean schedule() {
        if (queuedPeers.size() > 0 && progressBatch.deferReplication()) {
            return false;
        }
        return pump();
    }

    /**
     * Schedules at most one cold batch read on the shared storage executor.
     * The Replica owner constructs and sends the request after read completion.
     */
    private boolean pump() {
        if (!isLeader() || (storage.busy() && !storage.permitsMemoryReplication())) {
            return false;
        }
        session.reconfigure();
        boolean sent = false;
        int remaining = queuedPeers.size();
        while (remaining-- > 0) {
            NodeId peer = queuedPeers.poll();
            var progress = session.progress(peer);
            if (progress == null) {
                continue;
            }
            long now = System.nanoTime();
            if (snapshots.transferring(peer) || session.needsSnapshot(peer)) {
                if (storage.busy()) {
                    send(peer);
                    continue;
                }
                if (session.needsSnapshot(peer) && !snapshots.transferring(peer)) {
                    observation.snapshotFallback();
                }
                snapshots.send(peer, now);
                if (storage.busy()) {
                    return true;
                }
                continue;
            }
            if (!session.ready(peer, now) && !session.readyForAppend(peer, now)) {
                continue;
            }
            var retry = session.retry(peer, now);
            if (retry != null) {
                transmit(peer, retry.id(), retry.replication());
                sent = true;
                continue;
            }
            var hot = acceptedReplication(peer);
            if (hot == null) {
                hot = session.tryNextInMemory(peer, election.currentTerm(), storage.log().commitIndex());
            }
            if (hot != null) {
                long id = peers.nextRequestId();
                session.track(peer, id, hot, now);
                transmit(peer, id, hot);
                if (session.behind(peer, accepted.lastIndex(storage.log().lastIndex())) && session.readyForAppend(peer, now)) {
                    send(peer);
                }
                sent = true;
                continue;
            }
            if (storage.busy()) {
                send(peer);
                continue;
            }
            long nextIndex = session.nextIndex(peer);
            if (nextIndex > storage.log().lastIndex()) {
                if (!session.hasInflight(peer)) {
                    replicate(peer, List.of());
                }
                continue;
            }
            if (!session.readyForAppend(peer, now)) {
                continue;
            }
            AtomicReference<List<LogEntry>> batch = new AtomicReference<>();
            storage.submit(() -> batch.set(session.readBatch(nextIndex)),
                    () -> {
                        if (isLeader() && session.progress(peer) != null) {
                            if (session.needsSnapshot(peer)) {
                                snapshots.send(peer, System.nanoTime());
                            } else {
                                replicate(peer, batch.get());
                            }
                        }
                    }, ignored -> {});
            return true;
        }
        return sent;
    }

    private void replicate(NodeId peer, List<LogEntry> entries) {
        long now = System.nanoTime();
        var request = session.next(peer, election.currentTerm(), storage.log().commitIndex(),
                entries);
        long id = peers.nextRequestId();
        session.track(peer, id, request, now);
        transmit(peer, id, request);
    }

    private void transmit(NodeId peer, long id, io.hyperraft.core.protocol.Replication request) {
        peers.replicate(peer, id, request);
        var entries = request.entries();
        timeline.record(io.hyperraft.observability.WriteTimeline.Stage.SENT, entries);
        long bytes = 0;
        for (LogEntry entry : entries) {
            bytes += entry.payloadLength();
        }
        observation.sent(entries.size(), bytes);
    }

    /**
     * Only same-term successful results can be observed during a safe storage barrier.
     * Higher terms and conflicts retain ordinary ordered protocol handling.
     */
    boolean canObserve(io.hyperraft.transport.peer.PeerMessage message) {
        if (!isLeader() || message.type() != io.hyperraft.transport.peer.MessageType.REPLICATION_RESULT) {
            return false;
        }
        try {
            var result = io.hyperraft.runtime.peer.RaftPeerCodec.replicationResult(message.payload());
            return result.success() && result.term() == election.currentTerm();
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    void onResult(PeerRequest<ReplicationResult> reply) {
        var acknowledgement = session.acknowledge(reply, election.currentTerm());
        if (acknowledgement == LeaderReplicationSession.Acknowledgement.DEFERRED
                || acknowledgement == LeaderReplicationSession.Acknowledgement.ADVANCED) {
            timeline.record(io.hyperraft.observability.WriteTimeline.Stage.ACK, reply.payload().matchIndex());
            advanceCommit();
            if (session.behind(reply.source(), accepted.lastIndex(storage.log().lastIndex()))) {
                send(reply.source());
            }
        } else if (acknowledgement == LeaderReplicationSession.Acknowledgement.REWOUND) {
            observation.backtracked();
            send(reply.source());
        }
    }

    void onSnapshotResult(PeerRequest<InstallSnapshotResult> reply) {
        long installed = snapshots.acknowledge(reply, election.currentTerm());
        if (installed > 0) {
            session.snapshotInstalled(reply.source(), installed);
            advanceCommit();
        }
        if (isLeader()) {
            send(reply.source());
        }
    }

    void advanceCommit() {
        if (progressBatch.deferCommit() || !isLeader() || !storage.canEvaluateCommit()) {
            return;
        }
        session.promoteDurable(election.currentTerm());
        var log = storage.log();
        long candidate = session.committableIndex(election.currentTerm(), log.commitIndex());
        if (candidate > log.commitIndex() && storage.canSubmitCommit(candidate, election.currentTerm())) {
            timeline.record(io.hyperraft.observability.WriteTimeline.Stage.COMMIT_SUBMITTED, candidate);
            storage.submitCommit(
                    candidate, election.currentTerm(), timeline,
                    () -> {
                        timeline.record(io.hyperraft.observability.WriteTimeline.Stage.COMMITTED, candidate);
                        committed.run();
                        sendAll();
                        // ACKs observed during this commit may already qualify a later prefix.
                        // Recheck once; any new storage task remains the next owner barrier.
                        advanceCommit();
                    },
                    ignored -> {});
        }
    }

    void stop() {
        accepted.clear();
        progressBatch.cancel();
        snapshots.stop();
        session.stop();
        queuedPeers.clear();
    }

    CompletionStage<Void> stop(CompletionStage<Void> pendingIo) {
        accepted.clear();
        progressBatch.cancel();
        var drained = snapshots.stop(pendingIo);
        session.stop();
        queuedPeers.clear();
        return drained;
    }

    ReplicationProgress progress(NodeId peer) {
        return session.progress(peer);
    }

    long lastIndex() {
        return storage.log().lastIndex();
    }

    boolean caughtUp(NodeId peer, long barrier) {
        ReplicationProgress progress = session.progress(peer);
        return progress != null && progress.matchIndex() >= barrier;
    }

    private boolean isLeader() {
        return election.role() == ReplicaRole.LEADER;
    }
}
