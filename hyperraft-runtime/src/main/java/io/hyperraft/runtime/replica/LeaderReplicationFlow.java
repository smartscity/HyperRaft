package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.observability.metric.ReplicationObservation;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.runtime.replica.election.ReplicaElection;

import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongPredicate;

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
    private final PublicationCredit credit;
    private final boolean readyPairs;

    LeaderReplicationFlow(ReplicaElection election, ReplicaStorage storage,
                          ReplicaPeerChannel peers, LeaderReplicationSession session,
                          LeaderSnapshotFlow snapshots, Runnable committed,
                          ReplicationObservation observation, QueueSlot peerOutbound, ReplicaWriteTimeline timeline,
                          PublicationCredit credit) {
        this.timeline = timeline;
        this.credit = credit;
        readyPairs = storage.coordinated() && !storage.commitSharing()
                && Boolean.getBoolean("hyperraft.experimental.readyPairs");
        this.election = election;
        this.storage = storage;
        this.peers = peers;
        this.session = session;
        this.snapshots = snapshots;
        this.committed = committed;
        this.observation = observation;
        this.queuedPeers = new PeerSendQueue(1024, peerOutbound);
    }

    void configure(io.hyperraft.runtime.config.ReplicationWindowSettings settings) {
        session.configure(settings, WriteTuning.pairedDispatch(storage));
    }

    void start() {
        credit.reset();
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

    boolean tick(long now) {
        if (!isLeader()) {
            return false;
        }
        if (session.heartbeatDue(now)) {
            heartbeat(now);
            return true;
        }
        return false;
    }

    /**
     * The heartbeat drives retry checks. Pending sends, including cold
     * catch-up, veto any extension of the normal polling interval.
     */
    boolean quietThrough(long horizon) {
        return isLeader() && queuedPeers.isEmpty() && !session.heartbeatDue(horizon);
    }

    private void heartbeat(long now) {
        session.heartbeatSent(now);
        for (NodeId peer : peers.peers()) {
            if (!storage.busy() && session.progress(peer) != null && session.ready(peer, now)
                    && !session.needsSnapshot(peer)
                    && session.nextIndex(peer) - 1 <= storage.log().lastIndex()) {
                var request = session.next(peer, election.currentTerm(),
                        storage.log().commitIndex(), List.of());
                peers.replicate(peer, peers.nextRequestId(), request);
                observation.sent(0, 0);
            }
        }
        sendAll();
    }

    void sendAll() {
        if (!isLeader()) {
            return;
        }
        session.reconfigure();
        for (NodeId peer : peers.peers()) {
            send(peer);
        }
    }

    /**
     * Captures a sendable immutable batch while its prefix is already durable.
     *
     * <p>The Replica owner has completed term/vote persistence before admission.
     * Lagging peers use the existing cold-read path after local completion.
     */
    AppendReplicationPlan prepareAppend(List<LogEntry> entries) {
        session.reconfigure();
        var offers = new java.util.ArrayList<AppendReplicationPlan.Offer>();
        long now = System.nanoTime();
        for (NodeId peer : peers.peers()) {
            ReplicationProgress progress = session.progress(peer);
            if (progress != null && session.nextIndex(peer) == entries.getFirst().index()
                    && session.readyForAppend(peer, now) && !session.needsSnapshot(peer)) {
                offers.add(new AppendReplicationPlan.Offer(peer,
                        session.next(peer, election.currentTerm(), storage.log().commitIndex(), entries)));
            }
        }
        return new AppendReplicationPlan(election.currentTerm(), offers);
    }

    /**
     * Offers one immutable successor of the locally durable tail. The
     * dispatcher still owns the reservation. A reply past the durable
     * index stays deferred in the existing session until local publication.
     * No vote, local I/O or extension of the ACK deadline occurs here.
     */
    AppendReplicationPlan offerWhilePaced(List<LogEntry> entries) {
        var first = entries.getFirst();
        if (storage.busy() || !storage.pipeline() || !isLeader()
                || first.term() != election.currentTerm() || first.index() - 1 != storage.log().lastIndex()) {
            throw new IllegalStateException("paced reservation lost its durable prefix");
        }
        var plan = prepareAppend(entries);
        transmitPlan(plan, List.of());
        return plan;
    }

    /**
     * Overlaps peer persistence with an already accepted local storage operation.
     *
     * <p>ReplicaAgent may observe same-term successful ACKs while the append is pending.
     * A failed operation stops the lifetime and clears the session. A successful
     * operation publishes durable lastIndex before deferred ACKs can update matches.
     */
    void sendAppend(AppendReplicationPlan plan, List<LogEntry> adjacent) {
        requireActiveOffer(plan);
        transmitPlan(plan, adjacent);
    }

    boolean widePublication() {
        return readyPairs && session.wideWindow() && WriteTuning.windowPublication();
    }

    /**
     * Extend only an exact tracked predecessor. Missing credit, a slow
     * replica or an invalidated window leaves the suffix to durable catchup.
     * The storage command owns all receipts before any peer is contacted.
     */
    void sendThree(AppendReplicationPlan plan, LeaderPublication publication) {
        requireActiveOffer(plan);
        var sender = peers.forPlan(plan);
        try {
            for (var offer : plan.offers()) {
                var peer = offer.peer();
                var first = offer.request();
                trackAndSend(peer, first, sender);
                var second = session.continuation(peer, first, publication.continuation());
                if (second == null) {
                    continue;
                }
                trackAndSend(peer, second, sender);
                var last = session.continuation(peer, second, publication.third().entries());
                if (last != null) {
                    trackAndSend(peer, last, sender);
                }
            }
        } catch (io.hyperraft.runtime.failure.RuntimeFailure failure) {
            throw new IllegalStateException("replicated append outcome is unknown", failure);
        }
    }

    private void transmitPlan(AppendReplicationPlan plan, List<LogEntry> adjacent) {
        var sender = peers.forPlan(plan);
        for (AppendReplicationPlan.Offer offer : plan.offers()) {
            var peer = offer.peer();
            var head = session.track(peer, peers.nextRequestId(), offer.request(), System.nanoTime());
            if (peers.paired() && !adjacent.isEmpty()) {
                var next = session.continuation(peer, offer.request(), adjacent);
                if (next != null) {
                    transmitPair(peer, head, next);
                    continue;
                }
            }
            transmit(peer, head, sender);
            if (!peers.paired() && !adjacent.isEmpty()) {
                continueOffer(offer, adjacent, sender);
            }
        }
    }

    /**
     * A second reservation can arrive after the first offer. Its original
     * identity must still end the current window. Otherwise ordinary
     * catch-up sends the suffix once local storage makes it visible.
     */
    void sendContinuation(AppendReplicationPlan plan, List<LogEntry> adjacent) {
        requireActiveOffer(plan);
        var sender = peers.forPlan(plan);
        for (var offer : plan.offers()) {
            continueOffer(offer, adjacent, sender);
        }
    }

    private void continueOffer(AppendReplicationPlan.Offer offer, List<LogEntry> adjacent,
                               ReplicationSender sender) {
        var next = session.continuation(offer.peer(), offer.request(), adjacent);
        if (next != null) {
            trackAndSend(offer.peer(), next, sender);
        }
    }

    private void requireActiveOffer(AppendReplicationPlan plan) {
        if (!isLeader() || election.currentTerm() != plan.term() || !storage.busy()) {
            throw new IllegalStateException("append replication outside its storage epoch");
        }
    }

    private void send(NodeId peer) {
        queuedPeers.offer(peer);
    }

    boolean schedule() {
        return pump();
    }

    boolean waitingForStorage() {
        return queuedPeers.needsStorage();
    }

    /**
     * Preserve a shared read turn even when an atomic pair transfer fails.
     */
    boolean claimPairTurn() {
        return readyPairs && session.pairedWindow() && !storage.busy() && queuedPeers.claimCommitCarrier();
    }

    boolean transmittingTail() {
        var log = storage.log();
        return isLeader() && log.lastIndex() > log.commitIndex()
                && credit.transmitting(session, election.currentTerm(), log.lastIndex());
    }

    /**
     * Gives a cold peer a bounded opportunity before fresh append admission.
     */
    void resumeDeferred() {
        if (queuedPeers.claimStorageTurn()) {
            pump();
        }
    }

    /**
     * Schedules at most one cold batch read on the shared storage executor.
     * The Replica owner constructs and sends the request after read completion.
     */
    private boolean pump() {
        if (queuedPeers.isEmpty() || !isLeader()
                || (storage.busy() && !storage.permitsMemoryReplication())) {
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
                    queuedPeers.deferSnapshot(peer);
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
                peers.onRetry(peer);
                transmit(peer, retry, peers);
                sent = true;
                continue;
            }
            // Both monotonic write continuations enqueue peers again on completion.
            // Keep retries above this check, even if the peer has no new suffix.
            long nextIndex = session.nextIndex(peer);
            if (nextIndex > storage.log().lastIndex()) {
                if (!storage.busy() && !session.hasInflight(peer)) {
                    replicate(peer, List.of());
                }
                continue;
            }
            var hot = session.tryNextInMemory(peer, election.currentTerm(), storage.log().commitIndex());
            if (hot != null) {
                sent |= sendHot(peer, hot, now);
                continue;
            }
            if (storage.busy()) {
                queuedPeers.defer(peer);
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

    /**
     * Requeue a yielded peer once behind this pass. No progress is
     * reported for a yield. Each real send keeps its own identity, retry
     * and offer result, including when only the second offer fails.
     */
    private boolean sendHot(NodeId peer, Replication first, long now) {
        var refill = session.refill(peer, first, now);
        if (refill == HotRefill.Action.YIELD) {
            send(peer);
            return false;
        }
        var head = session.track(peer, peers.nextRequestId(), first, now);
        if (peers.paired() && refill instanceof HotRefill.Pair pair) {
            transmitPair(peer, head, pair.second());
        } else {
            transmit(peer, head, peers);
            if (refill instanceof HotRefill.Pair pair) {
                trackAndSend(peer, pair.second(), peers);
            }
        }
        if (session.behind(peer, storage.log().lastIndex()) && session.readyForAppend(peer, now)) {
            send(peer);
        }
        return true;
    }

    private void replicate(NodeId peer, List<LogEntry> entries) {
        var request = session.next(peer, election.currentTerm(), storage.log().commitIndex(),
                entries);
        trackAndSend(peer, request, peers);
    }

    private void trackAndSend(NodeId peer, Replication request, ReplicationSender sender) {
        long id = peers.nextRequestId();
        transmit(peer, session.track(peer, id, request, System.nanoTime()), sender);
    }

    private void transmit(NodeId peer, LeaderReplicationSession.Request attempt, ReplicationSender sender) {
        credit.offered(attempt, sender.replicate(peer, attempt.id(), attempt.replication()));
        observeSend(attempt);
    }

    /**
     * Reserve the existing second slot only after normal continuation validation.
     * No result is shared between the two independent logical requests.
     */
    private void transmitPair(NodeId peer, LeaderReplicationSession.Request head, Replication next) {
        var tail = session.track(peer, peers.nextRequestId(), next, System.nanoTime());
        var results = peers.pair(peer, head, tail);
        credit.offered(head, results.first());
        credit.offered(tail, results.second());
        observeSend(head);
        observeSend(tail);
    }

    private void observeSend(LeaderReplicationSession.Request attempt) {
        var entries = attempt.replication().entries();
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

    void onResult(PeerRequest<ReplicationResult> reply, LongPredicate onIdle, LongPredicate afterCommit) {
        var active = readyPairs ? storage.activeAppend() : null;
        var prior = active == null ? null : session.predecessor(reply);
        switch (session.acknowledge(reply, election.currentTerm())) {
            case IGNORED -> {
                return;
            }
            case DEFERRED -> timeline.record(io.hyperraft.observability.WriteTimeline.Stage.ACK,
                    reply.payload().matchIndex());
            case ADVANCED -> {
                timeline.record(io.hyperraft.observability.WriteTimeline.Stage.ACK, reply.payload().matchIndex());
                advanceCommit(onIdle, afterCommit);
                if (prior != null && active == storage.activeAppend() && isLeader()
                        && !snapshots.transferring(reply.source())) {
                    var plan = PublicationRefill.prepare(active, prior, reply, session,
                            election.currentTerm(), storage.log().commitIndex());
                    if (plan != null) {
                        sendAppend(plan, active.continuation());
                    }
                }
                if (session.behind(reply.source(), storage.log().lastIndex())) {
                    send(reply.source());
                }
            }
            case REWOUND -> {
                observation.backtracked();
                send(reply.source());
            }
            case PROBING -> send(reply.source());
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

    /**
     * Qualifies progress on the dispatcher. During an append only an already
     * durable older prefix may share the next metadata publication.
     */
    void advanceCommit() {
        advanceCommit(ignored -> false, ignored -> false);
    }

    /**
     * At completion or on a validated ACK, a ready successor may publish a
     * qualified durable prefix. Never wait for a future append to commit.
     *
     * <p>The immediate decision can refer to receipts in the completing
     * operation. Only the independent after-commit decision may be reused
     * when a standalone commit makes room for a later qualified prefix.
     */
    void advanceCommit(LongPredicate publishWithSuccessor, LongPredicate afterCommit) {
        if (!isLeader()) {
            return;
        }
        if (storage.busy()) {
            var window = storage.prefixWindow();
            if (window != null) {
                window.offer(session.committableIndex(election.currentTerm(), storage.log().commitIndex()));
            }
            return;
        }
        session.promoteDurable(election.currentTerm());
        var log = storage.log();
        long candidate = session.committableIndex(election.currentTerm(), log.commitIndex());
        if (candidate > log.commitIndex()) {
            if ((candidate == log.lastIndex() || storage.pipeline()) && publishWithSuccessor.test(candidate)) {
                return;
            }
            timeline.record(io.hyperraft.observability.WriteTimeline.Stage.COMMIT_SUBMITTED, candidate);
            storage.submitCommit(candidate,
                    () -> {
                        timeline.record(io.hyperraft.observability.WriteTimeline.Stage.COMMIT_IO_BEGIN, candidate);
                        log.commit(candidate);
                        timeline.record(io.hyperraft.observability.WriteTimeline.Stage.COMMIT_DURABLE, candidate);
                    },
                    () -> {
                        publishedCommit(candidate);
                        sendAll();
                        // A later prefix can already have quorum. Do not capture
                        // receipt callbacks belonging to the completed publication.
                        if (storage.commitSharing() || storage.coordinated()) {
                            advanceCommit(afterCommit, afterCommit);
                        } else {
                            advanceCommit();
                        }
                    },
                    ignored -> {});
        }
    }

    /**
     * Signals the State stripe only after successful durable publication.
     */
    void publishedCommit(long index) {
        timeline.record(io.hyperraft.observability.WriteTimeline.Stage.COMMITTED, index);
        committed.run();
    }

    void stop() {
        credit.reset();
        snapshots.stop();
        session.stop();
        queuedPeers.clear();
    }

    CompletionStage<Void> stop(CompletionStage<Void> pendingIo) {
        credit.reset();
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
