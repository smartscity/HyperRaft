package io.hyperraft.replication;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.storage.log.LogStorage;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class CommitSearchTest {
    private static final NodeId A = new NodeId("A");
    private static final NodeId B = new NodeId("B");
    private static final NodeId C = new NodeId("C");
    private static final NodeId D = new NodeId("D");
    private static final NodeId E = new NodeId("E");
    private static final NodeId LEARNER = new NodeId("learner");
    private static final long SEED = 0x4852434f4d4d4954L;

    @Test
    void uncommittedTailDoesNotRequireOneTermLookupPerEntry() {
        AtomicInteger reads = new AtomicInteger();
        var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(A, B, C)));
        LeaderReplication leader = new LeaderReplication(A, () -> membership,
                log(4096, 0, reads));
        leader.start();
        leader.advance(B, 1);
        assertEquals(1, leader.committableIndex(2, 0));
        assertTrue(reads.get() <= 16, "term lookups=" + reads.get());
    }

    @Test
    void seededStableAndJointProgressMatchesIndependentMajorityOracle() {
        Random random = new Random(SEED);
        for (int trial = 0; trial < 1000; trial++) {
            Set<NodeId> oldVoters = Set.of(A, B, C);
            Set<NodeId> newVoters = trial % 2 == 0 ? oldVoters : Set.of(B, D, E);
            var previous = new GroupMembershipConfig(oldVoters, Set.of(LEARNER));
            var next = new GroupMembershipConfig(newVoters, Set.of(LEARNER));
            GroupMembership membership = trial % 2 == 0 ? GroupMembership.bootstrap(previous)
                    : new GroupMembership(new JointMembership(previous, next), 1);
            int last = 1 + random.nextInt(100);
            int oldTermThrough = random.nextInt(last + 1);
            int committed = random.nextInt(last + 1);
            Map<NodeId, Long> positions = new HashMap<>();
            positions.put(B, (long) last);
            LeaderReplication leader = new LeaderReplication(B, () -> membership,
                    log(last, oldTermThrough, new AtomicInteger()));
            leader.start();
            for (NodeId peer : membership.configuration().participants()) {
                if (!peer.equals(B)) {
                    long match = random.nextInt(last + 1);
                    positions.put(peer, match);
                    leader.advance(peer, match);
                    // Delayed duplicate and stale ACKs must not lower match progress.
                    leader.advance(peer, Math.max(0, match - 1));
                }
            }
            long expected = committed;
            for (long index = committed + 1L; index <= last; index++) {
                if (index > oldTermThrough && majority(oldVoters, positions, index)
                        && majority(newVoters, positions, index)) {
                    expected = index;
                }
            }
            assertEquals(expected, leader.committableIndex(2, committed),
                    "seed=" + SEED + ", trial=" + trial + ", matches=" + positions
                            + ", oldTermThrough=" + oldTermThrough + ", committed=" + committed);
        }
    }

    /**
     * Replacing the effective voters invalidates even an exact tail quorum.
     * A learner or a voter removed by the new side cannot carry the vote.
     */
    @Test
    void tailProofCannotCrossConfigurationOrTerm() {
        var previous = new GroupMembershipConfig(Set.of(A, B, C), Set.of(LEARNER));
        var next = new GroupMembershipConfig(Set.of(A, D, E), Set.of(LEARNER));
        var active = new java.util.concurrent.atomic.AtomicReference<>(GroupMembership.bootstrap(previous));
        var reads = new AtomicInteger();
        var leader = new LeaderReplication(A, active::get, log(4096, 33, reads));
        leader.start();
        leader.advance(B, 4096);
        leader.advance(LEARNER, 4096);
        assertEquals(4096, leader.committableIndex(2, 1));
        assertEquals(1, leader.committableIndex(3, 1));

        active.set(new GroupMembership(new JointMembership(previous, next), 2));
        assertEquals(1, leader.committableIndex(2, 1));
        leader.advance(D, 33);
        assertEquals(1, leader.committableIndex(2, 1));
        leader.advance(E, 34);
        assertEquals(34, leader.committableIndex(2, 1));
        leader.advance(D, 4096);
        assertEquals(4096, leader.committableIndex(2, 34));
        leader.stop();
        leader.start();
        assertEquals(34, leader.committableIndex(2, 34));
    }

    private static boolean majority(Set<NodeId> voters, Map<NodeId, Long> positions, long index) {
        int votes = 0;
        for (NodeId voter : voters) {
            if (positions.getOrDefault(voter, 0L) >= index) {
                votes++;
            }
        }
        return votes > voters.size() / 2;
    }

    private static LogStorage log(long last, long oldTermThrough, AtomicInteger reads) {
        return (LogStorage) Proxy.newProxyInstance(LogStorage.class.getClassLoader(),
                new Class<?>[] {LogStorage.class}, (proxy, method, args) -> {
                    if (method.getName().equals("lastIndex")) {
                        return last;
                    }
                    if (method.getName().equals("term")) {
                        reads.incrementAndGet();
                        return (long) args[0] <= oldTermThrough ? 1L : 2L;
                    }
                    throw new AssertionError("unexpected log operation: " + method);
                });
    }
}
