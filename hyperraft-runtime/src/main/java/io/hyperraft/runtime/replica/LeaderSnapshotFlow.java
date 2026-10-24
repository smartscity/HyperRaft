package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.InstallSnapshotChunk;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotReader;
import io.hyperraft.storage.snapshot.SnapshotStorage;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Selects, reads, and sends one bounded Snapshot chunk per follower at a time.
 *
 * <p>Session mutations occur on the Replica owner. Blocking file selection
 * and chunk reads run through the shared storage executor.
 */
final class LeaderSnapshotFlow {
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final ReplicaPeerChannel peers;
    private final SnapshotStorage snapshots;
    private final long timeout;
    private final Map<NodeId, SnapshotTransferSession> sessions = new HashMap<>();

    LeaderSnapshotFlow(ReplicaElection election, ReplicaStorage storage,
                       ReplicaPeerChannel peers, SnapshotStorage snapshots,
                       ElectionConfig config) {
        this.election = election;
        this.storage = storage;
        this.peers = peers;
        this.snapshots = snapshots;
        timeout = Math.max(250_000_000L, config.heartbeatInterval().toNanos() * 3);
    }

    void send(NodeId peer, long now) {
        if (snapshots == null) {
            throw new IllegalStateException("compacted log has no SnapshotStorage");
        }
        if (storage.busy() || election.role() != ReplicaRole.LEADER) {
            return;
        }
        long term = election.currentTerm();
        SnapshotTransferSession session = sessions.get(peer);
        if (session == null || session.term() != term) {
            discard(peer);
            session = new SnapshotTransferSession(peer, term);
            sessions.put(peer, session);
            select(session);
            return;
        }
        if (session.timedOut(now) || session.retryAfterFailure()) {
            transmit(session, session.pending(), now);
        } else if (session.phase() == SnapshotTransferSession.Phase.READY) {
            read(session);
        }
    }

    private void select(SnapshotTransferSession session) {
        AtomicReference<SnapshotDescriptor> descriptor = new AtomicReference<>();
        AtomicReference<SnapshotReader> reader = new AtomicReference<>();
        storage.submit(() -> {
                    SnapshotReader selected = snapshots.openLatest();
                    descriptor.set(selected.descriptor());
                    reader.set(selected);
                },
                () -> {
                    if (!current(session)) {
                        try {
                            reader.get().close();
                        } catch (java.io.IOException ignored) {
                            // The stale session cannot affect replication progress.
                        }
                        return;
                    }
                    session.selected(descriptor.get(), reader.get());
                    read(session);
                },
                ignored -> {
                    SnapshotReader opened = reader.get();
                    if (opened != null) {
                        try {
                            opened.close();
                        } catch (java.io.IOException closeFailure) {
                            // The transfer is already abandoned.
                        }
                    }
                    discard(session.peer());
                });
    }

    private void read(SnapshotTransferSession session) {
        if (!current(session) || storage.busy()) {
            return;
        }
        session.reading();
        AtomicReference<byte[]> data = new AtomicReference<>();
        storage.submit(() -> {
                    try {
                        data.set(session.reader().readChunk(
                                session.offset(), InstallSnapshotChunk.MAX_DATA_BYTES));
                    } catch (java.io.IOException failure) {
                        throw new IllegalStateException("Snapshot chunk read failed", failure);
                    }
                },
                () -> {
                    if (current(session)) {
                        byte[] bytes = data.get();
                        var selected = session.descriptor();
                        boolean done = session.offset() + bytes.length == selected.payloadLength();
                        var chunk = new InstallSnapshotChunk(
                                session.term(), peers.localNode(), selected.snapshot(),
                                selected.payloadLength(), session.offset(), bytes, done,
                                selected.membership());
                        transmit(session, chunk, System.nanoTime());
                    }
                },
                ignored -> discard(session.peer()));
    }

    private void transmit(SnapshotTransferSession session,
                          InstallSnapshotChunk chunk, long now) {
        long id = peers.nextRequestId();
        session.sending(chunk, id, now, timeout);
        peers.installSnapshot(session.peer(), id, chunk)
                .whenComplete((ignored, failure) -> {
                    if (failure != null) {
                        session.sendFailed(id, failure);
                    }
                });
    }

    /**
     * Returns the installed boundary only after a correlated terminal ACK.
     */
    long acknowledge(PeerRequest<InstallSnapshotResult> reply, long currentTerm) {
        SnapshotTransferSession session = sessions.get(reply.source());
        if (session == null || session.term() != currentTerm
                || session.phase() != SnapshotTransferSession.Phase.WAITING
                || session.requestId() != reply.id()
                || !session.descriptor().snapshot().snapshotId().equals(reply.payload().snapshotId())
                || reply.payload().term() != currentTerm) {
            return 0;
        }
        InstallSnapshotResult result = reply.payload();
        if ((result.status() == InstallSnapshotResult.Status.INSTALLED
                || result.status() == InstallSnapshotResult.Status.ALREADY_AHEAD)
                && result.installedIndex() >= session.descriptor().snapshot().lastIncludedIndex()) {
            long installed = session.descriptor().snapshot().lastIncludedIndex();
            discard(reply.source());
            return installed;
        }
        if (result.status() == InstallSnapshotResult.Status.CONTINUE
                || result.status() == InstallSnapshotResult.Status.RETRY) {
            session.acknowledge(result.expectedOffset());
        } else {
            discard(reply.source());
        }
        return 0;
    }

    boolean transferring(NodeId peer) {
        return sessions.containsKey(peer);
    }

    void stop() {
        for (SnapshotTransferSession session : sessions.values()) {
            session.close();
        }
        sessions.clear();
    }

    CompletionStage<Void> stop(CompletionStage<Void> pendingIo) {
        List<SnapshotTransferSession> abandoned = List.copyOf(sessions.values());
        sessions.clear();
        return pendingIo.handle((ignored, failure) -> {
            abandoned.forEach(SnapshotTransferSession::close);
            return null;
        });
    }

    private boolean current(SnapshotTransferSession session) {
        return election.role() == ReplicaRole.LEADER
                && election.currentTerm() == session.term()
                && sessions.get(session.peer()) == session;
    }

    private void discard(NodeId peer) {
        SnapshotTransferSession removed = sessions.remove(peer);
        if (removed != null) {
            removed.close();
        }
    }
}
