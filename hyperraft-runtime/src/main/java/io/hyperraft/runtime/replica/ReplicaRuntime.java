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
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/** One Group's consensus state is changed only by its Server-owned serial task. */
public final class ReplicaRuntime implements AutoCloseable {
    private final ClusterId clusterId;
    private final GroupId groupId;
    private final NodeId nodeId;
    private final Membership membership;
    private final Map<NodeId, Endpoint> peerEndpoints;
    private final ElectionConfig config;
    private final ElectionMetadataStorage metadataStorage;
    private final PeerTransport transport;
    private final ElectionPolicy electionPolicy = new ElectionPolicy();
    private final ArrayBlockingQueue<PeerMessage> inbound = new ArrayBlockingQueue<>(4096);
    private final Map<Long, PendingVote> pendingVotes = new HashMap<>();
    private final Set<NodeId> granted = new HashSet<>();
    private final AtomicLong rejectedInbound = new AtomicLong();
    private final AtomicLong failedSends = new AtomicLong();
    private final AtomicLong heartbeatBatches = new AtomicLong();

    private volatile boolean running;
    private volatile ReplicaView view;
    private volatile ElectionState electionStateSnapshot;
    private Future<?> execution;
    private ExecutorService resources;
    private PendingSave pendingSave;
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

    public ReplicaRuntime(ClusterId clusterId, GroupId groupId, NodeId nodeId,
                          Membership membership, Map<NodeId, Endpoint> peerEndpoints,
                          ElectionConfig config, ElectionMetadataStorage metadataStorage,
                          PeerTransport transport) {
        this.clusterId = Objects.requireNonNull(clusterId, "clusterId");
        this.groupId = Objects.requireNonNull(groupId, "groupId");
        this.nodeId = Objects.requireNonNull(nodeId, "nodeId");
        this.membership = Objects.requireNonNull(membership, "membership");
        this.peerEndpoints = Map.copyOf(peerEndpoints);
        this.config = Objects.requireNonNull(config, "config");
        this.metadataStorage = Objects.requireNonNull(metadataStorage, "metadataStorage");
        this.transport = Objects.requireNonNull(transport, "transport");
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
        currentTerm = metadata.currentTerm();
        votedFor = metadata.votedFor();
        role = ReplicaRole.FOLLOWER;
        leaderId = null;
        phase = null;
        failure = null;
        nextRequestId = 0;
        resetElectionDeadline();
        running = true;
        publish();
        execution = resources.submit(this::runLoop);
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

    private void runLoop() {
        try {
            while (running) {
                if (pendingSave != null) {
                    if (pendingSave.future().isDone()) {
                        completeSave();
                    } else {
                        LockSupport.parkNanos(200_000);
                    }
                    continue;
                }
                long now = System.nanoTime();
                if (role == ReplicaRole.LEADER && now >= nextHeartbeatNanos) {
                    sendHeartbeats();
                    nextHeartbeatNanos = now + config.heartbeatInterval().toNanos();
                } else if (role == ReplicaRole.FOLLOWER && now >= electionDeadlineNanos) {
                    startPreVote();
                }
                if (pendingSave != null || !running) {
                    continue;
                }
                PeerMessage message = inbound.poll(2, TimeUnit.MILLISECONDS);
                if (message != null) {
                    handle(message);
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (Throwable exception) {
            failure = exception.toString();
            running = false;
            publish();
        }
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
        sendVoteRequests(new Vote(proposedTerm, nodeId, 0, 0, VotePhase.PRE_VOTE));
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
                sendVoteRequests(new Vote(currentTerm, nodeId, 0, 0,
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
        publish();
        sendHeartbeats();
        nextHeartbeatNanos = System.nanoTime() + config.heartbeatInterval().toNanos();
    }

    private void sendHeartbeats() {
        if (role != ReplicaRole.LEADER) {
            return;
        }
        heartbeatBatches.incrementAndGet();
        Replication heartbeat = new Replication(currentTerm, nodeId, 0, 0, 0,
                new byte[0]);
        byte[] payload = RaftPeerCodec.encode(heartbeat);
        for (var member : membership.currentMembers()) {
            if (!member.nodeId().equals(nodeId)) {
                send(member.nodeId(), MessageType.REPLICATION,
                        ++nextRequestId, payload);
            }
        }
    }

    private void handleReplication(PeerMessage message, Replication heartbeat) {
        if (!heartbeat.leaderId().equals(message.sourceNodeId())) {
            return;
        }
        if (heartbeat.term() < currentTerm) {
            replyReplication(message, false);
        } else if (heartbeat.term() > currentTerm) {
            higherTerm(heartbeat.term(), () -> acceptHeartbeat(message));
        } else {
            acceptHeartbeat(message);
        }
    }

    private void acceptHeartbeat(PeerMessage message) {
        role = ReplicaRole.FOLLOWER;
        phase = null;
        pendingVotes.clear();
        granted.clear();
        leaderId = message.sourceNodeId();
        resetElectionDeadline();
        publish();
        replyReplication(message, true);
    }

    private void replyReplication(PeerMessage request, boolean success) {
        send(request.sourceNodeId(), MessageType.REPLICATION_RESULT,
                request.requestId(), RaftPeerCodec.encode(
                        new ReplicationResult(currentTerm, success)));
    }

    private void handleReplicationResult(PeerMessage message, ReplicationResult result) {
        if (result.term() > currentTerm) {
            higherTerm(result.term(), () -> { });
        }
    }

    private void higherTerm(long term, Runnable afterPersistence) {
        if (term <= currentTerm) {
            return;
        }
        currentTerm = term;
        votedFor = null;
        leaderId = null;
        role = ReplicaRole.FOLLOWER;
        phase = null;
        pendingVotes.clear();
        granted.clear();
        resetElectionDeadline();
        publish();
        persist(afterPersistence);
    }

    private ElectionState electionStateInternal() {
        return new ElectionState(currentTerm, votedFor, 0, 0,
                phase == VotePhase.ELECTION);
    }

    private void persist(Runnable afterPersistence) {
        ElectionMetadata metadata = new ElectionMetadata(currentTerm, votedFor);
        CompletableFuture<Void> future = CompletableFuture.runAsync(
                () -> metadataStorage.save(metadata), resources);
        pendingSave = new PendingSave(future, afterPersistence);
    }

    private void completeSave() {
        PendingSave completed = pendingSave;
        pendingSave = null;
        try {
            completed.future().join();
            completed.afterPersistence().run();
        } catch (CompletionException exception) {
            failure = "election metadata persistence failed: " + exception.getCause();
            running = false;
            publish();
        }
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
                votedFor, electionRound, running, failure);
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

    public synchronized void stop() {
        running = false;
        ReplicaView snapshot = view;
        view = new ReplicaView(snapshot.nodeId(), snapshot.groupId(), snapshot.role(),
                snapshot.currentTerm(), snapshot.leaderId(), snapshot.votedFor(),
                snapshot.electionRound(), false, snapshot.failure());
        if (execution != null) {
            execution.cancel(true);
        }
    }

    @Override
    public void close() {
        stop();
    }

    private record PendingVote(NodeId peer, VotePhase phase, long term, long round) {
    }

    private record PendingSave(CompletableFuture<Void> future, Runnable afterPersistence) {
    }
}
