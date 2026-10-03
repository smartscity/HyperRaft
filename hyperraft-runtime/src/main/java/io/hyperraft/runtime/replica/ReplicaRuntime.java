package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.commit.Quorum;
import io.hyperraft.consensus.election.ElectionPolicy;
import io.hyperraft.consensus.election.ElectionState;
import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.replication.follower.FollowerReplication;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** One Group's consensus state is changed only by the Server-owned serial dispatcher. */
public final class ReplicaRuntime implements AutoCloseable {
    private final ClusterId clusterId;
    private final GroupId groupId;
    private final NodeId nodeId;
    private final Membership membership;
    private final Map<NodeId, Endpoint> peerEndpoints;
    private final ElectionConfig config;
    private final ElectionMetadataStorage metadataStorage;
    private final LogStorage log;
    private final PeerTransport transport;
    private final ApplyCoordinator applyCoordinator;
    private final ElectionPolicy electionPolicy = new ElectionPolicy();
    private final LeaderReplication leaderReplication;
    private final FollowerReplication followerReplication = new FollowerReplication();
    private final ArrayBlockingQueue<PeerMessage> inbound = new ArrayBlockingQueue<>(4096);
    private final ArrayBlockingQueue<AppendRequest> appends = new ArrayBlockingQueue<>(4096);
    private final ArrayBlockingQueue<ReadRequest> reads;
    private final Semaphore readCredits;
    private final ReadIndexCoordinator readIndex;
    private final AtomicLong readBackpressure = new AtomicLong();
    private final Map<Long, PendingVote> pendingVotes = new HashMap<>();
    private final Map<NodeId, PendingReplication> pendingReplications = new HashMap<>();
    private final Set<NodeId> granted = new HashSet<>();
    private final AtomicLong rejectedInbound = new AtomicLong();
    private final AtomicLong failedSends = new AtomicLong();
    private final AtomicLong heartbeatBatches = new AtomicLong();
    private final AtomicLong replicationBacktracks = new AtomicLong();
    private final AtomicLong replicationRequests = new AtomicLong();
    private final AtomicLong replicationEntries = new AtomicLong();

    private volatile boolean running;
    private volatile ReplicaView view;
    private volatile ElectionState electionStateSnapshot;
    private volatile Map<NodeId, ReplicationProgress> progressSnapshot = Map.of();
    private ExecutorService resources;
    private PendingStorage pendingStorage;
    private ReplicaRole role = ReplicaRole.FOLLOWER;
    private long currentTerm;
    private NodeId votedFor;
    private NodeId leaderId;
    private long electionRound;
    private long proposedTerm;
    private VotePhase phase;
    private long nextRequestId;
    private long electionDeadlineNanos;
    private long nextHeartbeatNanos;
    private String failure;
    private boolean preferAppend;

    public ReplicaRuntime(ClusterId clusterId, GroupId groupId, NodeId nodeId,
                          Membership membership, Map<NodeId, Endpoint> peerEndpoints,
                          ElectionConfig config, ElectionMetadataStorage metadataStorage,
                          LogStorage log, PeerTransport transport,
                          ApplyCoordinator applyCoordinator) {
        this(clusterId, groupId, nodeId, membership, peerEndpoints, config,
                metadataStorage, log, transport, applyCoordinator, ReadSettings.defaults());
    }

    public ReplicaRuntime(ClusterId clusterId, GroupId groupId, NodeId nodeId,
                          Membership membership, Map<NodeId, Endpoint> peerEndpoints,
                          ElectionConfig config, ElectionMetadataStorage metadataStorage,
                          LogStorage log, PeerTransport transport,
                          ApplyCoordinator applyCoordinator, ReadSettings readSettings) {
        this.clusterId = Objects.requireNonNull(clusterId, "clusterId");
        this.groupId = Objects.requireNonNull(groupId, "groupId");
        this.nodeId = Objects.requireNonNull(nodeId, "nodeId");
        this.membership = Objects.requireNonNull(membership, "membership");
        this.peerEndpoints = Map.copyOf(peerEndpoints);
        this.config = Objects.requireNonNull(config, "config");
        this.metadataStorage = Objects.requireNonNull(metadataStorage, "metadataStorage");
        this.log = Objects.requireNonNull(log, "log");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.applyCoordinator = Objects.requireNonNull(applyCoordinator, "applyCoordinator");
        Objects.requireNonNull(readSettings, "readSettings");
        reads = new ArrayBlockingQueue<>(readSettings.maxPendingReadsPerGroup());
        readCredits = new Semaphore(readSettings.maxPendingReadsPerGroup());
        readIndex = new ReadIndexCoordinator(nodeId, membership, readSettings,
                () -> ++nextRequestId, this::sendReadConfirmation);
        this.leaderReplication = new LeaderReplication(nodeId, membership, log);
        if (!membership.isVoter(nodeId) || !this.peerEndpoints.keySet().containsAll(
                membership.currentMembers().stream().map(member -> member.nodeId()).toList())) {
            throw new IllegalArgumentException("incomplete voter topology");
        }
        publish();
    }

    public synchronized void start(ExecutorService resources) {
        if (running) {
            throw new IllegalStateException("replica already running");
        }
        this.resources = Objects.requireNonNull(resources, "resources");
        ElectionMetadata metadata = metadataStorage.load();
        if (metadata.currentTerm() < log.lastTerm()) {
            throw new IllegalStateException("log term exceeds persisted election term");
        }
        currentTerm = metadata.currentTerm();
        votedFor = metadata.votedFor();
        role = ReplicaRole.FOLLOWER;
        leaderId = null;
        phase = null;
        failure = null;
        nextRequestId = 0;
        pendingReplications.clear();
        leaderReplication.stop();
        progressSnapshot = Map.of();
        resetElectionDeadline();
        running = true;
        publish();
    }

    public void onPeerMessage(PeerMessage message) {
        if (!running || !clusterId.equals(message.clusterId())
                || !groupId.equals(message.groupId())
                || !membership.isVoter(message.sourceNodeId())) {
            return;
        }
        if (!inbound.offer(message)) {
            rejectedInbound.incrementAndGet();
        }
    }

    /** Completes after the leader's local durable append; quorum commit is separate. */
    public CompletableFuture<LogEntry> append(byte[] payload) {
        Objects.requireNonNull(payload, "payload");
        CompletableFuture<LogEntry> result = new CompletableFuture<>();
        if (payload.length > 32 * 1024) {
            result.completeExceptionally(new IllegalArgumentException("LogEntry payload too large"));
        } else if (!running) {
            result.completeExceptionally(new IllegalStateException("SERVER_STOPPED"));
        } else if (!appends.offer(new AppendRequest(payload.clone(), result))) {
            result.completeExceptionally(new IllegalStateException("BACKPRESSURE"));
        }
        return result;
    }

    /** Admits one Leader-only ReadIndex request; completion never implies apply. */
    public CompletableFuture<Long> readIndex(long deadlineNanos) {
        CompletableFuture<Long> result = new CompletableFuture<>();
        ReplicaView snapshot = view;
        if (!running) {
            result.completeExceptionally(new IllegalStateException("SERVER_STOPPED"));
        } else if (snapshot.role() != ReplicaRole.LEADER) {
            result.completeExceptionally(new IllegalStateException("NOT_LEADER"));
        } else if (System.nanoTime() >= deadlineNanos) {
            result.completeExceptionally(new IllegalStateException("TIMEOUT"));
        } else if (!readCredits.tryAcquire()) {
            readBackpressure.incrementAndGet();
            result.completeExceptionally(new IllegalStateException("BACKPRESSURE"));
        } else {
            result.whenComplete((ignored, failure) -> readCredits.release());
            if (!reads.offer(new ReadRequest(deadlineNanos, result))) {
                readBackpressure.incrementAndGet();
                result.completeExceptionally(new IllegalStateException("BACKPRESSURE"));
            }
        }
        return result;
    }

    boolean step() {
        if (!running) {
            return false;
        }
        boolean readProgress = false;
        try {
            long now = System.nanoTime();
            readProgress = readIndex.tick(now, currentTerm,
                    role == ReplicaRole.LEADER,
                    log.entry(log.commitIndex())
                            .map(entry -> entry.term() == currentTerm).orElse(false),
                    log.commitIndex());
            ReadRequest read = reads.poll();
            if (read != null) {
                readIndex.admit(currentTerm, role == ReplicaRole.LEADER,
                        read.deadlineNanos(), read.result(), now);
                return true;
            }
            if (pendingStorage != null) {
                if (pendingStorage.future().isDone()) {
                    completeStorage();
                    return true;
                }
                return readProgress;
            }
            if (role == ReplicaRole.LEADER && now >= nextHeartbeatNanos) {
                sendHeartbeats();
                nextHeartbeatNanos = now + config.heartbeatInterval().toNanos();
                return true;
            }
            if (role == ReplicaRole.FOLLOWER && now >= electionDeadlineNanos) {
                startPreVote();
                return true;
            }
            if (preferAppend) {
                AppendRequest append = appends.poll();
                if (append != null) {
                    preferAppend = false;
                    handleAppend(append);
                    return true;
                }
            }
            PeerMessage message = inbound.poll();
            if (message != null) {
                preferAppend = true;
                handle(message);
                return true;
            }
            AppendRequest append = appends.poll();
            if (append != null) {
                preferAppend = false;
                handleAppend(append);
                return true;
            }
        } catch (Throwable exception) {
            failReplica(exception);
        }
        return readProgress;
    }

    private void sendReadConfirmation(NodeId peer, long requestId,
                                      long term, long commitIndex) {
        Replication empty = new Replication(term, nodeId, 0, 0,
                commitIndex, java.util.List.of());
        replicationRequests.incrementAndGet();
        send(peer, MessageType.REPLICATION, requestId, RaftPeerCodec.encode(empty));
    }

    private void handleAppend(AppendRequest request) {
        if (applyCoordinator.view(groupId).status()
                == io.hyperraft.runtime.state.ApplyStatus.APPLY_FAILED) {
            request.result().completeExceptionally(new IllegalStateException("APPLY_FAILED"));
            return;
        }
        if (role != ReplicaRole.LEADER) {
            request.result().completeExceptionally(new IllegalStateException("NOT_LEADER"));
            return;
        }
        LogEntry entry = new LogEntry(log.lastIndex() + 1, currentTerm, request.payload());
        persistStorage(() -> log.append(entry), () -> {
            publish();
            request.result().complete(entry);
            sendReplications();
            advanceCommit();
        }, request.result()::completeExceptionally);
    }

    private void handle(PeerMessage message) {
        try {
            switch (message.type()) {
                case VOTE -> handleVote(message, RaftPeerCodec.vote(message.payload()));
                case VOTE_RESULT -> handleVoteResult(message,
                        RaftPeerCodec.voteResult(message.payload()));
                case REPLICATION -> handleReplication(message,
                        RaftPeerCodec.replication(message.payload()));
                case REPLICATION_RESULT -> handleReplicationResult(message,
                        RaftPeerCodec.replicationResult(message.payload()));
            }
        } catch (IllegalArgumentException exception) {
            rejectedInbound.incrementAndGet();
        }
    }

    private void startPreVote() {
        resetElectionDeadline();
        phase = VotePhase.PRE_VOTE;
        electionRound++;
        proposedTerm = currentTerm + 1;
        leaderId = null;
        pendingVotes.clear();
        granted.clear();
        granted.add(nodeId);
        publish();
        if (Quorum.reached(membership, granted)) {
            startFormalElection();
            return;
        }
        sendVoteRequests(new Vote(proposedTerm, nodeId, log.lastIndex(),
                log.lastTerm(), VotePhase.PRE_VOTE));
    }

    private void startFormalElection() {
        if (phase != VotePhase.PRE_VOTE || proposedTerm <= currentTerm) {
            return;
        }
        phase = VotePhase.ELECTION;
        currentTerm = proposedTerm;
        votedFor = nodeId;
        granted.clear();
        granted.add(nodeId);
        pendingVotes.clear();
        leaderId = null;
        resetElectionDeadline();
        publish();
        persist(() -> {
            if (Quorum.reached(membership, granted)) {
                becomeLeader();
            } else {
                sendVoteRequests(new Vote(currentTerm, nodeId,
                        log.lastIndex(), log.lastTerm(),
                        VotePhase.ELECTION));
            }
        });
    }

    private void sendVoteRequests(Vote vote) {
        for (var member : membership.currentMembers()) {
            NodeId peer = member.nodeId();
            if (!peer.equals(nodeId)) {
                long requestId = ++nextRequestId;
                pendingVotes.put(requestId,
                        new PendingVote(peer, vote.phase(), vote.term(), electionRound));
                send(peer, MessageType.VOTE, requestId, RaftPeerCodec.encode(vote));
            }
        }
    }

    private void handleVote(PeerMessage message, Vote vote) {
        if (!vote.candidateId().equals(message.sourceNodeId())) {
            return;
        }
        if (vote.phase() == VotePhase.PRE_VOTE) {
            boolean hasFreshLeader = leaderId != null
                    && System.nanoTime() < electionDeadlineNanos;
            boolean grant = role != ReplicaRole.LEADER && !hasFreshLeader
                    && electionPolicy.evaluate(vote, electionStateInternal(), membership);
            replyVote(message, grant);
            return;
        }
        if (vote.term() < currentTerm) {
            replyVote(message, false);
        } else if (vote.term() > currentTerm) {
            higherTerm(vote.term(), () -> grantFormalVote(message, vote));
        } else {
            grantFormalVote(message, vote);
        }
    }

    private void grantFormalVote(PeerMessage message, Vote vote) {
        boolean grant = electionPolicy.evaluate(vote, electionStateInternal(), membership);
        if (!grant) {
            replyVote(message, false);
            return;
        }
        if (votedFor == null) {
            votedFor = vote.candidateId();
            resetElectionDeadline();
            publish();
            persist(() -> replyVote(message, true));
        } else {
            resetElectionDeadline();
            replyVote(message, true);
        }
    }

    private void replyVote(PeerMessage request, boolean grant) {
        send(request.sourceNodeId(), MessageType.VOTE_RESULT, request.requestId(),
                RaftPeerCodec.encode(new VoteResult(currentTerm, grant)));
    }

    private void handleVoteResult(PeerMessage message, VoteResult result) {
        if (result.term() > currentTerm) {
            higherTerm(result.term(), () -> { });
            return;
        }
        PendingVote pending = pendingVotes.get(message.requestId());
        if (pending == null || pending.round() != electionRound
                || pending.phase() != phase || !pending.peer().equals(message.sourceNodeId())
                || (pending.phase() == VotePhase.ELECTION
                        && (pending.term() != currentTerm || result.term() != currentTerm))) {
            return;
        }
        pendingVotes.remove(message.requestId());
        if (result.granted()) {
            granted.add(message.sourceNodeId());
            if (Quorum.reached(membership, granted)) {
                if (phase == VotePhase.PRE_VOTE) {
                    startFormalElection();
                } else if (phase == VotePhase.ELECTION) {
                    becomeLeader();
                }
            }
        }
    }

    private void becomeLeader() {
        if (phase != VotePhase.ELECTION || !Quorum.reached(membership, granted)) {
            return;
        }
        role = ReplicaRole.LEADER;
        leaderId = nodeId;
        phase = null;
        pendingVotes.clear();
        leaderReplication.start();
        pendingReplications.clear();
        progressSnapshot = leaderReplication.progress();
        publish();
        boolean currentTermCommitted = log.entry(log.commitIndex())
                .map(entry -> entry.term() == currentTerm).orElse(false);
        if (currentTermCommitted) {
            sendHeartbeats();
            nextHeartbeatNanos = System.nanoTime() + config.heartbeatInterval().toNanos();
        } else {
            LogEntry noOp = new LogEntry(log.lastIndex() + 1, currentTerm,
                    LogEntryKind.NO_OP, new byte[0]);
            persistStorage(() -> log.append(noOp), () -> {
                publish();
                sendHeartbeats();
                advanceCommit();
                nextHeartbeatNanos = System.nanoTime()
                        + config.heartbeatInterval().toNanos();
            }, ignored -> { });
        }
    }

    private void sendHeartbeats() {
        if (role != ReplicaRole.LEADER) {
            return;
        }
        heartbeatBatches.incrementAndGet();
        sendReplications();
    }

    private void sendReplications() {
        if (role != ReplicaRole.LEADER) {
            return;
        }
        for (var member : membership.currentMembers()) {
            if (!member.nodeId().equals(nodeId)) {
                sendReplication(member.nodeId());
            }
        }
    }

    private void sendReplication(NodeId peer) {
        long now = System.nanoTime();
        PendingReplication pending = pendingReplications.get(peer);
        if (pending != null && now < pending.deadlineNanos()) {
            return;
        }
        Replication request = leaderReplication.next(peer, currentTerm, log.commitIndex());
        replicationRequests.incrementAndGet();
        replicationEntries.addAndGet(request.entries().size());
        long requestId = ++nextRequestId;
        long timeout = Math.max(250_000_000L,
                config.heartbeatInterval().toNanos() * 3);
        pendingReplications.put(peer, new PendingReplication(requestId, currentTerm,
                request.prevLogIndex(), request.prevLogIndex() + request.entries().size(),
                now + timeout));
        send(peer, MessageType.REPLICATION, requestId, RaftPeerCodec.encode(request));
    }

    private void handleReplication(PeerMessage message, Replication request) {
        if (!request.leaderId().equals(message.sourceNodeId())) {
            return;
        }
        if (request.term() < currentTerm) {
            replyReplication(message, new ReplicationResult(currentTerm, false,
                    0, 0));
        } else if (request.term() > currentTerm) {
            higherTerm(request.term(), () -> acceptReplication(message, request));
        } else {
            acceptReplication(message, request);
        }
    }

    private void acceptReplication(PeerMessage message, Replication request) {
        if (role == ReplicaRole.LEADER) readIndex.invalidate("LEADERSHIP_CHANGED");
        role = ReplicaRole.FOLLOWER;
        leaderReplication.stop();
        progressSnapshot = Map.of();
        pendingReplications.clear();
        phase = null;
        pendingVotes.clear();
        granted.clear();
        leaderId = message.sourceNodeId();
        resetElectionDeadline();
        publish();
        FollowerReplication.Decision decision = followerReplication.inspect(log, request);
        if (!decision.accepted()) {
            replyReplication(message, new ReplicationResult(currentTerm, false,
                    0, decision.conflictIndex()));
            return;
        }
        ReplicationResult accepted = new ReplicationResult(currentTerm, true,
                decision.matchIndex(), 0);
        if (decision.keepIndex() == log.lastIndex()
                && decision.replacement().isEmpty()
                && decision.commitIndex() == log.commitIndex()) {
            replyReplication(message, accepted);
            return;
        }
        long beforeCommit = log.commitIndex();
        persistStorage(() -> log.replaceSuffix(decision.keepIndex(),
                        decision.replacement(), decision.commitIndex()),
                () -> {
                    publish();
                    if (log.commitIndex() > beforeCommit) {
                        applyCoordinator.request(groupId);
                    }
                    replyReplication(message, accepted);
                }, ignored -> { });
    }

    private void replyReplication(PeerMessage request, ReplicationResult result) {
        send(request.sourceNodeId(), MessageType.REPLICATION_RESULT,
                request.requestId(), RaftPeerCodec.encode(result));
    }

    private void handleReplicationResult(PeerMessage message, ReplicationResult result) {
        if (result.term() > currentTerm) {
            higherTerm(result.term(), () -> { });
            return;
        }
        if (role != ReplicaRole.LEADER || result.term() != currentTerm) {
            return;
        }
        if (readIndex.onReplicationResult(message.sourceNodeId(), message.requestId(),
                result, currentTerm, log.commitIndex())) return;
        PendingReplication pending = pendingReplications.get(message.sourceNodeId());
        if (pending == null || pending.requestId() != message.requestId()
                || pending.term() != currentTerm) {
            return;
        }
        pendingReplications.remove(message.sourceNodeId());
        if (result.success()) {
            if (result.matchIndex() < pending.prevIndex()) {
                return;
            }
            leaderReplication.advance(message.sourceNodeId(),
                    Math.min(result.matchIndex(), pending.sentThroughIndex()));
            progressSnapshot = leaderReplication.progress();
            advanceCommit();
            if (leaderReplication.progress().get(message.sourceNodeId()).nextIndex()
                    <= log.lastIndex()) {
                sendReplication(message.sourceNodeId());
            }
        } else {
            leaderReplication.rewind(message.sourceNodeId(), result.conflictIndex());
            replicationBacktracks.incrementAndGet();
            progressSnapshot = leaderReplication.progress();
            sendReplication(message.sourceNodeId());
        }
    }

    private void advanceCommit() {
        if (role != ReplicaRole.LEADER || pendingStorage != null) {
            return;
        }
        long candidate = leaderReplication.committableIndex(currentTerm, log.commitIndex());
        if (candidate > log.commitIndex()) {
            persistStorage(() -> log.commit(candidate), () -> {
                publish();
                applyCoordinator.request(groupId);
                sendReplications();
            }, ignored -> { });
        }
    }

    private void higherTerm(long term, Runnable afterPersistence) {
        if (term <= currentTerm) {
            return;
        }
        currentTerm = term;
        readIndex.invalidate("LEADERSHIP_CHANGED");
        votedFor = null;
        leaderId = null;
        role = ReplicaRole.FOLLOWER;
        leaderReplication.stop();
        progressSnapshot = Map.of();
        pendingReplications.clear();
        phase = null;
        pendingVotes.clear();
        granted.clear();
        resetElectionDeadline();
        publish();
        persist(afterPersistence);
    }

    private ElectionState electionStateInternal() {
        return new ElectionState(currentTerm, votedFor,
                log.lastIndex(), log.lastTerm(),
                phase == VotePhase.ELECTION);
    }

    private void persist(Runnable afterPersistence) {
        ElectionMetadata metadata = new ElectionMetadata(currentTerm, votedFor);
        persistStorage(() -> metadataStorage.save(metadata), afterPersistence,
                ignored -> { });
    }

    private void persistStorage(Runnable io, Runnable afterPersistence,
                                Consumer<Throwable> onFailure) {
        try {
            CompletableFuture<Void> future = CompletableFuture.runAsync(io, resources);
            pendingStorage = new PendingStorage(future, afterPersistence, onFailure);
        } catch (RuntimeException exception) {
            onFailure.accept(exception);
            throw exception;
        }
    }

    private void completeStorage() {
        PendingStorage completed = pendingStorage;
        pendingStorage = null;
        try {
            completed.future().join();
        } catch (CompletionException exception) {
            completed.onFailure().accept(exception.getCause());
            failReplica(exception.getCause());
            return;
        }
        completed.afterPersistence().run();
    }

    private void failReplica(Throwable exception) {
        failure = "replica operation failed: " + exception;
        running = false;
        readIndex.invalidate("SERVER_STOPPED");
        ReadRequest pendingRead;
        while ((pendingRead = reads.poll()) != null) {
            pendingRead.result().completeExceptionally(exception);
        }
        leaderReplication.stop();
        progressSnapshot = Map.of();
        pendingReplications.clear();
        AppendRequest request;
        while ((request = appends.poll()) != null) {
            request.result().completeExceptionally(exception);
        }
        publish();
    }

    private void send(NodeId peer, MessageType type, long requestId, byte[] payload) {
        Endpoint endpoint = peerEndpoints.get(peer);
        if (endpoint == null) {
            failedSends.incrementAndGet();
            return;
        }
        PeerMessage message = new PeerMessage(type, requestId, clusterId, groupId,
                nodeId, payload);
        transport.send(endpoint, message).whenComplete((ignored, error) -> {
            if (error != null) {
                failedSends.incrementAndGet();
            }
        });
    }

    private void resetElectionDeadline() {
        long min = config.timeoutMin().toNanos();
        long max = config.timeoutMax().toNanos();
        electionDeadlineNanos = System.nanoTime()
                + ThreadLocalRandom.current().nextLong(min, max);
    }

    private void publish() {
        view = new ReplicaView(nodeId, groupId, role, currentTerm, leaderId,
                votedFor, electionRound, log.lastIndex(), log.lastTerm(),
                log.commitIndex(), running, failure);
        electionStateSnapshot = electionStateInternal();
    }

    public ReplicaView view() {
        return view;
    }

    public ReplicaRole role() {
        return view.role();
    }

    public ElectionState electionState() {
        return electionStateSnapshot;
    }

    public boolean running() {
        return running;
    }

    public long rejectedInbound() {
        return rejectedInbound.get();
    }

    public long failedSends() {
        return failedSends.get();
    }

    public long heartbeatBatches() {
        return heartbeatBatches.get();
    }

    public long replicationBacktracks() {
        return replicationBacktracks.get();
    }

    /** Diagnostic outbound replication counts, including empty heartbeats. */
    public long replicationRequests() {
        return replicationRequests.get();
    }

    public long replicationEntries() {
        return replicationEntries.get();
    }

    public int pendingReadIndexCount() { return readIndex.pendingCount(); }
    public int activeReadBatchSize() { return readIndex.activeBatchSize(); }
    public int queuedReadBatchCount() { return readIndex.queuedBatchCount(); }
    public long readIndexRoundCount() { return readIndex.roundCount(); }
    public long readIndexBatchCount() { return readIndex.batchCount(); }
    public int lastReadIndexBatchSize() { return readIndex.lastBatchSize(); }
    public long readIndexTimeoutCount() { return readIndex.timeoutCount(); }
    public long readLeadershipInvalidationCount() { return readIndex.invalidationCount(); }
    public long readBackpressureCount() { return readBackpressure.get(); }

    public Optional<LogEntry> entry(long index) {
        return log.entry(index);
    }

    public ReplicationProgress progress(NodeId peer) {
        return progressSnapshot.get(peer);
    }

    public synchronized void stop() {
        running = false;
        readIndex.invalidate("SERVER_STOPPED");
        ReadRequest pendingRead;
        while ((pendingRead = reads.poll()) != null) {
            pendingRead.result().completeExceptionally(new IllegalStateException("SERVER_STOPPED"));
        }
        if (pendingStorage != null) {
            pendingStorage.onFailure().accept(new IllegalStateException(
                    "server stopped; pending storage outcome may be durable"));
            pendingStorage = null;
        }
        AppendRequest request;
        while ((request = appends.poll()) != null) {
            request.result().completeExceptionally(new IllegalStateException("server stopped"));
        }
        ReplicaView snapshot = view;
        view = new ReplicaView(snapshot.nodeId(), snapshot.groupId(), snapshot.role(),
                snapshot.currentTerm(), snapshot.leaderId(), snapshot.votedFor(),
                snapshot.electionRound(), snapshot.lastLogIndex(),
                snapshot.lastLogTerm(), snapshot.commitIndex(), false, snapshot.failure());
    }

    @Override
    public void close() {
        stop();
    }

    private record PendingVote(NodeId peer, VotePhase phase, long term, long round) {
    }

    private record PendingStorage(CompletableFuture<Void> future,
                                  Runnable afterPersistence,
                                  Consumer<Throwable> onFailure) {
    }

    private record PendingReplication(long requestId, long term, long prevIndex,
                                      long sentThroughIndex, long deadlineNanos) {
    }

    private record AppendRequest(byte[] payload, CompletableFuture<LogEntry> result) {
    }

    private record ReadRequest(long deadlineNanos, CompletableFuture<Long> result) { }
}
