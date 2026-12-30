package io.hyperraft.runtime.replica;

import static io.hyperraft.runtime.replica.HotRefill.Action.SINGLE;
import static io.hyperraft.runtime.replica.HotRefill.Action.YIELD;
import static io.hyperraft.runtime.replica.LeaderReplicationSession.Acknowledgement.ADVANCED;
import static io.hyperraft.runtime.replica.LeaderReplicationSession.Acknowledgement.IGNORED;
import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReplicationWindowSettings;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A real durable suffix and an independently controlled delivery clock.
 * Only an acknowledged identity can advance progress.
 */
final class HotRefillTest {
    private static final NodeId LOCAL = new NodeId("a");
    private static final NodeId PEER = new NodeId("b");
    private static final NodeId SLOW = new NodeId("c");
    private static final ReplicationWindowSettings LIMITS = new ReplicationWindowSettings(2, 96 * 1024);
    private static final long FIRST = Long.MAX_VALUE - 1000;

    private LeaderReplicationSession session;
    private FileLogStorage log;

    @BeforeEach
    void open(@TempDir Path root) {
        var group = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(LOCAL, PEER, SLOW)));
        log = new FileLogStorage(root, LOCAL, new GroupId("paired"));
        log.append(new LogEntry(1, 1, new byte[] {1}));
        log.commit(1);
        session = new LeaderReplicationSession(new LeaderReplication(LOCAL, group, log),
                new ElectionConfig(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofMillis(64)));
        session.configure(LIMITS, true);
        session.start();
        log.append(IntStream.rangeClosed(2, 97)
                .mapToObj(i -> new LogEntry(i, 2, new byte[] {(byte) i})).toList());
    }

    private Replication next(NodeId peer) {
        return session.tryNextInMemory(peer, 2, 1);
    }

    private LeaderReplicationSession.Request offer() {
        var request = session.track(PEER, 101, next(PEER), FIRST);
        request.observeOffer(CompletableFuture.completedFuture(null));
        return request;
    }

    private PeerRequest<ReplicationResult> reply(long id, long index) {
        return new PeerRequest<>(PEER, id, new ReplicationResult(2, true, index, 0));
    }

    @Test
    void yieldConsumesNoSlotAndBothFlightsKeepIndependentIdentities() {
        offer();
        var head = next(PEER);
        assertEquals(YIELD, session.refill(PEER, head, FIRST + 1));
        assertEquals(34, session.nextIndex(PEER));
        assertEquals(1, session.committableIndex(2, 1));
        assertEquals(IGNORED, session.acknowledge(reply(102, 97), 2));
        assertEquals(ADVANCED, session.acknowledge(reply(101, 33), 2));
        var pair = assertInstanceOf(HotRefill.Pair.class, session.refill(PEER, next(PEER), FIRST + 2));
        assertEquals(65, pair.second().prevLogIndex());
        assertEquals(1, pair.second().leaderCommit());
        session.track(PEER, 102, head, FIRST + 3);
        session.track(PEER, 103, pair.second(), FIRST + 4);
        assertFalse(session.readyForAppend(PEER, FIRST + 5));
        assertEquals(33, session.committableIndex(2, 1));
        assertEquals(ADVANCED, session.acknowledge(reply(103, 998), 2));
        assertEquals(IGNORED, session.acknowledge(reply(102, 65), 2));
        assertEquals(97, session.committableIndex(2, 1));
        assertEquals(1, log.commitIndex());
    }

    @Test
    void expirySurvivesClockWrapAndRetryCannotRestartIt() {
        var attempt = offer();
        var head = next(PEER);
        assertEquals(YIELD, session.refill(PEER, head, FIRST + 7_999_999));
        assertEquals(SINGLE, session.refill(PEER, head, FIRST + 8_000_000));
        var retry = session.retry(PEER, attempt.deadline());
        assertSame(attempt.replication(), retry.replication());
        retry.observeOffer(CompletableFuture.completedFuture(null));
        assertEquals(SINGLE, session.refill(PEER, head, attempt.deadline() + 1));
    }

    @Test
    void failedOrUnobservableTransportDoesNotBlockEitherPeer() {
        var pending = new CompletableFuture<Void>();
        var request = session.track(PEER, 101, next(PEER), FIRST);
        request.observeOffer(pending);
        assertEquals(SINGLE, session.refill(PEER, next(PEER), FIRST + 1));
        pending.completeExceptionally(new IllegalStateException("rejected"));
        assertEquals(SINGLE, session.refill(PEER, next(PEER), FIRST + 2));
        assertInstanceOf(HotRefill.Pair.class, session.refill(SLOW, next(SLOW), FIRST + 3));
        assertEquals(0, session.progress(PEER).matchIndex());
    }

    @Test
    void snapshotAndEpochLossDiscardTentativeProgress() {
        offer();
        assertEquals(YIELD, session.refill(PEER, next(PEER), FIRST + 1));
        session.snapshotInstalled(PEER, 1);
        assertEquals(IGNORED, session.acknowledge(reply(101, 33), 2));
        assertInstanceOf(HotRefill.Pair.class, session.refill(PEER, next(PEER), FIRST + 2));
        session.track(PEER, 102, next(PEER), FIRST + 3);
        session.stop();
        session.start();
        assertEquals(IGNORED, session.acknowledge(reply(102, 33), 2));
        assertFalse(session.hasInflight(PEER));
    }

    @Test
    void coldPartialAndConfigurationSuffixesFallBackToOne() {
        var head = next(PEER);
        assertEquals(SINGLE, HotRefill.select(head, null, true));
        var entries = new java.util.ArrayList<>(log.entries(34, 65));
        assertEquals(SINGLE, HotRefill.select(head,
                new Replication(2, LOCAL, 33, 2, 1, entries.subList(0, 31)), true));
        entries.set(31, new LogEntry(65, 2, LogEntryKind.CONFIGURATION, new byte[] {1}));
        assertEquals(SINGLE, HotRefill.select(head, new Replication(2, LOCAL, 33, 2, 1, entries), true));
        assertFalse(HotRefill.full(new Replication(2, LOCAL, 1, 1, 1, head.entries().subList(0, 31))));
    }

    @Test
    void onlyTwoFullSlotsCanOptIn() {
        assertEquals(0, HotRefill.budget(false, LIMITS, 100));
        assertEquals(0, HotRefill.budget(true, new ReplicationWindowSettings(1, 96 * 1024), 100));
        assertEquals(0, HotRefill.budget(true, new ReplicationWindowSettings(2, 48 * 1024), 100));
        assertEquals(0, HotRefill.budget(true, new ReplicationWindowSettings(4, 192 * 1024), 100));
        assertEquals(12, HotRefill.budget(true, LIMITS, 100));
    }
}
