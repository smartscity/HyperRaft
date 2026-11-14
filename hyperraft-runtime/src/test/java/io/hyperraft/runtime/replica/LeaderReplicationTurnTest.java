package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.ReplicationObservation;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReplicationWindowSettings;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Drives the real Leader flow through bounded owner turns with storage held.
 *
 * <p>The fixture elects through correlated votes and a durable self-vote. Its
 * recording transport exposes actual wire requests; no private state is changed.
 */
class LeaderReplicationTurnTest {
    private static final NodeId LOCAL = new NodeId("local");
    private static final NodeId PEER = new NodeId("peer");
    private static final GroupId GROUP = new GroupId("turn");
    private static final ClusterId CLUSTER = new ClusterId("cluster");

    @Test
    void firstSendUsesAllEntriesAlreadyAdmittedInTheSameTurn(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory, 1)) {
            fixture.beginTurn();
            fixture.admit(List.of(entry(2)));
            assertTrue(fixture.transport.sent.isEmpty(), "the first tiny batch must not occupy W1");
            fixture.admit(List.of(entry(3)));
            assertFalse(fixture.flow.schedule());
            assertTrue(fixture.transport.sent.isEmpty(), "no transmission before the bounded turn ends");

            assertTrue(fixture.finishTurn(), "the final send is productive owner work");

            assertEquals(1, fixture.transport.sent.size());
            assertEquals(1, fixture.transport.preparedSends, "real Leader output must use prepared encoding");
            assertEquals(List.of(entry(2), entry(3)), fixture.request(0).entries());
            assertEquals(1, fixture.request(0).prevLogIndex());
            assertEquals(1, fixture.log.lastIndex(), "the local append worker is deliberately held");
            assertEquals(1, fixture.log.commitIndex(), "sending accepted entries is not commitment");
        }
    }

    @Test
    void fullWindowResumesAfterAckWithoutWaitingForAnotherAppend(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory, 1)) {
            fixture.beginTurn();
            fixture.admit(List.of(entry(2)));
            assertTrue(fixture.finishTurn());
            assertEquals(1, fixture.transport.sent.size());

            fixture.beginTurn();
            fixture.admit(List.of(entry(3)));
            assertFalse(fixture.finishTurn(), "a deferred but blocked intention is not work");
            assertEquals(1, fixture.transport.sent.size(), "W1 must retain its original request");

            fixture.beginTurn();
            fixture.flow.onResult(new PeerRequest<>(PEER, fixture.transport.sent.getFirst().requestId(),
                    new ReplicationResult(1, true, 2, 0)));
            assertFalse(fixture.flow.schedule());
            assertTrue(fixture.finishTurn());

            assertEquals(2, fixture.transport.sent.size());
            assertEquals(List.of(entry(3)), fixture.request(1).entries());
            assertEquals(2, fixture.request(1).prevLogIndex());
            assertEquals(1, fixture.log.lastIndex());
            assertEquals(1, fixture.log.commitIndex(), "early peer ACK cannot bypass local durability");
            assertEquals(1, fixture.flow.progress(PEER).matchIndex(),
                    "the ACK may confirm the durable NO_OP but cannot advance into the held append");
        }
    }

    @Test
    void queuedSecondBatchUsesNextTurnWithoutNewInboxWork(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory, 2)) {
            fixture.beginTurn();
            fixture.admit(List.of(entry(2), entry(3)));
            fixture.admit(List.of(entry(4), entry(5)));
            assertTrue(fixture.finishTurn());
            assertEquals(1, fixture.transport.sent.size(), "one bounded pump sends one batch per peer");

            fixture.beginTurn();
            assertFalse(fixture.flow.schedule(), "a queued peer is deferred until this turn finishes");
            assertTrue(fixture.finishTurn(), "the final pump must prevent idle parking after an actual send");

            assertEquals(2, fixture.transport.sent.size());
            assertEquals(List.of(entry(4), entry(5)), fixture.request(1).entries());
            assertEquals(3, fixture.request(1).prevLogIndex());

            fixture.beginTurn();
            assertFalse(fixture.flow.schedule(), "a full window is not productive work");
            assertFalse(fixture.finishTurn(), "a full window must permit idle parking");
            assertEquals(2, fixture.transport.sent.size(), "idle turns must not create duplicate flights");
        }
    }

    @Test
    void higherTermBeforeTurnEndPreventsSendingOldAcceptedEntries(@TempDir Path directory) {
        try (Fixture fixture = new Fixture(directory, 1)) {
            fixture.beginTurn();
            fixture.admit(List.of(entry(2)));
            assertTrue(fixture.election.advanceTerm(2));
            assertFalse(fixture.finishTurn());

            assertEquals(ReplicaRole.FOLLOWER, fixture.election.role());
            assertTrue(fixture.transport.sent.isEmpty());
            assertEquals(1, fixture.log.commitIndex());
            fixture.flow.stop();
            assertFalse(fixture.flow.schedule(), "old leadership work cannot restart after stop");
            assertTrue(fixture.transport.sent.isEmpty());
        }
    }

    private static LogEntry entry(long index) {
        return new LogEntry(index, 1, new byte[] {(byte) index});
    }

    /**
     * Composes the existing owners and holds storage execution without new threads.
     */
    private static final class Fixture implements AutoCloseable {
        private final HeldStorageExecutor executor = new HeldStorageExecutor();
        private final RecordingTransport transport = new RecordingTransport();
        private final FileLogStorage log;
        private final ReplicaElection election;
        private final ReplicaStorage storage;
        private final LeaderReplicationFlow flow;
        private final ReplicaWriteTimeline timeline = new ReplicaWriteTimeline("local", "turn");

        private Fixture(Path directory, int window) {
            var timing = new ElectionConfig(Duration.ofHours(1), Duration.ofHours(2),
                    Duration.ofMinutes(1));
            var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(LOCAL, PEER)));
            var metadata = new FileElectionMetadataStorage(directory, LOCAL, GROUP);
            election = new ReplicaElection(LOCAL, membership, timing);
            election.restore(0, null);
            election.beginPreVote();
            election.track(PEER, 1);
            assertTrue(election.record(PEER, 1, new VoteResult(0, true)));
            assertTrue(election.beginFormalElection());
            metadata.save(new ElectionMetadata(election.currentTerm(), election.votedFor()));
            election.votePersisted();
            election.track(PEER, 2);
            assertTrue(election.record(PEER, 2, new VoteResult(1, true)));
            assertTrue(election.becomeLeader());

            log = new FileLogStorage(directory, LOCAL, GROUP);
            log.append(new LogEntry(1, 1, LogEntryKind.NO_OP, new byte[0]));
            log.commit(1);
            storage = new ReplicaStorage(metadata, log, () -> {}, metadata.load());
            var appends = new AppendSettings(4096, 64L * 1024 * 1024, 2, 48 * 1024, Duration.ZERO);
            storage.configureAppends(appends);
            storage.start(executor);
            var topology = new ReplicaTopology(CLUSTER, GROUP, LOCAL, membership,
                    Map.of(LOCAL, new Endpoint("localhost", 9001), PEER, new Endpoint("localhost", 9002)));
            var peers = new ReplicaPeerChannel(topology, transport, new MembershipLog(log, membership));
            var session = new LeaderReplicationSession(new LeaderReplication(LOCAL, membership, log), timing);
            flow = new LeaderReplicationFlow(election, storage, peers, session,
                    new LeaderSnapshotFlow(election, storage, peers, null, timing), () -> {},
                    ReplicationObservation.disabled(), QueueSlot.DISABLED, timeline);
            flow.configureAppends(appends);
            flow.configure(new ReplicationWindowSettings(window, window * 48 * 1024));
            flow.start();
            transport.sent.clear();
            transport.preparedSends = 0;
        }

        private void beginTurn() {
            storage.beginTurn();
            flow.beginTurn();
        }

        private void admit(List<LogEntry> entries) {
            AppendReplicationPlan plan = flow.prepareAppend(entries);
            assertTrue(plan.offers().isEmpty(), "the turn owns replication capture");
            storage.submitAppend(entries, timeline, () -> flow.appendDurable(entries), ignored -> {}, () -> {});
            flow.sendAppend(plan);
        }

        private boolean finishTurn() {
            flow.sealTurnIntentions();
            storage.finishTurn();
            return flow.pumpReadyPeers();
        }

        private Replication request(int index) {
            return RaftPeerCodec.replication(transport.sent.get(index).payload());
        }

        @Override
        public void close() {
            flow.stop();
            storage.stop(new IllegalStateException("test closed"));
            executor.shutdownNow();
            log.close();
        }
    }

    private static final class RecordingTransport implements PeerTransport {
        private int preparedSends;

        @Override
        public CompletionStage<Void> sendEncoded(Endpoint target,
                io.hyperraft.transport.peer.PeerProtocolCodec.Encoding encoding) {
            preparedSends++;
            return PeerTransport.super.sendEncoded(target, encoding);
        }

        private final List<PeerMessage> sent = new ArrayList<>();

        @Override
        public void start(io.hyperraft.transport.peer.PeerInbound inbound, Executor executor) {}

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            assertEquals(MessageType.REPLICATION, message.type());
            sent.add(message);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() {}
    }

    private static final class HeldStorageExecutor extends AbstractExecutorService {
        private Runnable pending;
        private boolean stopped;

        @Override
        public void execute(Runnable command) {
            if (stopped || pending != null) {
                throw new RejectedExecutionException();
            }
            pending = command;
        }

        @Override
        public void shutdown() {
            stopped = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            stopped = true;
            List<Runnable> remaining = pending == null ? List.of() : List.of(pending);
            pending = null;
            return remaining;
        }

        @Override
        public boolean isShutdown() {
            return stopped;
        }

        @Override
        public boolean isTerminated() {
            return stopped && pending == null;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return isTerminated();
        }
    }
}
