package io.hyperraft.runtime.replica.election;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.runtime.config.ElectionConfig;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;

class ReplicaElectionTest {
    @Test
    void candidateProjectionWaitsForDurableSelfVoteAndDoesNotSurviveRoundChange() {
        ReplicaElection election = election(3);
        election.restore(4, C);
        election.beginPreVote();
        assertEquals(ReplicaRole.FOLLOWER, election.role());
        assertFalse(election.candidateVotePersisted());
        election.track(B, 100);
        assertTrue(election.record(B, 100, new VoteResult(4, true)));
        assertTrue(election.beginFormalElection());
        assertEquals(ReplicaRole.FOLLOWER, election.role());
        assertFalse(election.candidateVotePersisted());
        election.votePersisted();
        assertEquals(ReplicaRole.CANDIDATE, election.role());
        assertTrue(election.candidateVotePersisted());
        assertTrue(election.roundElapsedMillis() >= 0);
        election.advanceTerm(8);
        assertEquals(ReplicaRole.FOLLOWER, election.role());
        assertFalse(election.candidateVotePersisted());
        assertNull(election.roundElapsedMillis());
        election.restore(9, A);
        assertFalse(election.candidateVotePersisted());
    }

    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final NodeId D = new NodeId("d");
    private static final NodeId E = new NodeId("e");
    private static final NodeId OUTSIDER = new NodeId("outsider");

    @Test
    void singleVoterCannotBecomeLeaderBeforeItsSelfVoteIsDurable() {
        var election = election(1);
        election.restore(0, null);
        election.beginPreVote();
        assertTrue(election.beginFormalElection());
        assertFalse(election.becomeLeader());
        assertEquals(ReplicaRole.FOLLOWER, election.role());
        election.votePersisted();
        assertEquals(ReplicaRole.CANDIDATE, election.role());
        assertTrue(election.becomeLeader());
    }

    @Test
    void peerQuorumCannotBypassSelfVotePersistence() {
        var election = election(3);
        election.restore(0, null);
        election.beginPreVote();
        election.track(B, 1);
        assertTrue(election.record(B, 1, new VoteResult(0, true)));
        assertTrue(election.beginFormalElection());
        election.track(B, 2);
        assertTrue(election.record(B, 2, new VoteResult(1, true)));
        assertFalse(election.becomeLeader());
        election.votePersisted();
        assertTrue(election.becomeLeader());
    }

    @Test
    void durableCandidateBecomesLeaderAndHigherTermStepsItDown() {
        var election = election(3);
        election.restore(2, null);
        election.beginPreVote();
        election.track(B, 1);
        assertTrue(election.record(B, 1, new VoteResult(2, true)));
        assertTrue(election.beginFormalElection());
        election.votePersisted();
        assertEquals(ReplicaRole.CANDIDATE, election.role());
        election.track(B, 2);
        assertTrue(election.record(B, 2, new VoteResult(3, true)));
        assertTrue(election.becomeLeader());
        assertEquals(ReplicaRole.LEADER, election.role());
        assertTrue(election.advanceTerm(4));
        assertEquals(ReplicaRole.FOLLOWER, election.role());
        assertNull(election.votedFor());
    }

    @Test
    void transferCandidacyCanFollowSameTermLeaderOrRetryPreVote() {
        var election = election(3);
        election.restore(2, null);
        election.follow(B);
        election.beginTransferElection();
        election.votePersisted();
        assertEquals(ReplicaRole.CANDIDATE, election.role());
        assertTrue(election.expired(Long.MAX_VALUE));
        election.beginPreVote();
        assertEquals(ReplicaRole.FOLLOWER, election.role());
        assertEquals(3, election.currentTerm());
        assertEquals(A, election.votedFor());
        election.follow(B);
        assertEquals(ReplicaRole.FOLLOWER, election.role());
        assertNull(election.phase());
    }

    @Test
    void learnerCannotCampaignVoteOrBecomeCandidate() {
        var membership = GroupMembership.bootstrap(
                new GroupMembershipConfig(java.util.Set.of(B, C), java.util.Set.of(A)));
        var election = new ReplicaElection(A, membership,
                new ElectionConfig(Duration.ofHours(1), Duration.ofHours(2), Duration.ofSeconds(1)));
        election.restore(2, null);
        assertThrows(IllegalStateException.class, election::beginPreVote);
        assertThrows(IllegalStateException.class, election::beginTransferElection);
        assertFalse(election.beginFormalElection());
        assertFalse(election.becomeLeader());
        assertFalse(election.expired(Long.MAX_VALUE));
        assertFalse(election.evaluate(new Vote(2, B, 0, 0, VotePhase.ELECTION), 0, 0));
        assertThrows(IllegalArgumentException.class, () -> election.grant(B));
        assertEquals(ReplicaRole.FOLLOWER, election.role());
    }

    @Test
    void jointElectionRequiresBothMajoritiesInPreVoteAndFormalRounds() {
        var membership = new GroupMembership(new io.hyperraft.core.membership.model.JointMembership(
                GroupMembershipConfig.voters(java.util.Set.of(A, B, C)),
                GroupMembershipConfig.voters(java.util.Set.of(C, D, E))), 4);
        var election = new ReplicaElection(C, membership,
                new ElectionConfig(Duration.ofHours(1), Duration.ofHours(2), Duration.ofSeconds(1)));
        election.restore(2, null);
        election.beginPreVote();
        election.track(A, 1);
        election.track(B, 2);
        election.track(D, 3);
        assertFalse(election.record(A, 1, new VoteResult(2, true)));
        assertFalse(election.record(B, 2, new VoteResult(2, true)));
        assertFalse(election.beginFormalElection(), "three of five is not both majorities");
        assertTrue(election.record(D, 3, new VoteResult(2, true)));
        assertTrue(election.beginFormalElection());
        election.votePersisted();
        election.track(A, 4);
        election.track(B, 5);
        election.track(D, 6);
        assertFalse(election.record(A, 4, new VoteResult(3, true)));
        assertFalse(election.record(B, 5, new VoteResult(3, true)));
        assertFalse(election.becomeLeader());
        assertTrue(election.record(D, 6, new VoteResult(3, true)));
        assertTrue(election.becomeLeader());
    }

    @Test
    void sameTermLeaderContactClearsDurableCandidateWithoutChangingSelfVote() {
        var election = election(3);
        election.restore(2, null);
        election.beginTransferElection();
        election.votePersisted();
        assertEquals(ReplicaRole.CANDIDATE, election.role());
        election.follow(B);
        assertEquals(ReplicaRole.FOLLOWER, election.role());
        assertEquals(3, election.currentTerm());
        assertEquals(A, election.votedFor());
        assertFalse(election.candidateVotePersisted());
    }

    @Test
    void preVoteDoesNotChangeDurableStateAndFormalElectionRequiresItsOwnQuorum() {
        ReplicaElection election = election(3);
        election.restore(4, C);
        election.beginPreVote();
        assertEquals(4, election.currentTerm());
        assertEquals(C, election.votedFor());
        assertEquals(new Vote(5, A, 8, 4, VotePhase.PRE_VOTE), election.request(8, 4));
        assertFalse(election.beginFormalElection());
        assertFalse(election.becomeLeader());

        election.track(B, 10);
        assertTrue(election.record(B, 10, new VoteResult(3, true)));
        assertTrue(election.beginFormalElection());
        assertEquals(5, election.currentTerm());
        assertEquals(A, election.votedFor());
        assertEquals(ReplicaRole.FOLLOWER, election.role());
        assertTrue(election.snapshot(8, 4).formalElectionInProgress());
        assertFalse(election.becomeLeader());
        assertFalse(election.record(B, 10, new VoteResult(5, true)));

        election.track(B, 11);
        assertFalse(election.record(B, 11, new VoteResult(4, true)));
        assertFalse(election.record(B, 11, new VoteResult(6, true)));
        assertTrue(election.record(B, 11, new VoteResult(5, true)));
        election.votePersisted();
        assertTrue(election.becomeLeader());
        assertEquals(ReplicaRole.LEADER, election.role());
        assertEquals(A, election.leaderId());
        assertFalse(election.snapshot(8, 4).formalElectionInProgress());
        assertThrows(IllegalStateException.class, election::beginPreVote);
    }

    @Test
    void duplicatesWrongPeersAndOldRoundsCannotCreateQuorum() {
        ReplicaElection election = election(5);
        election.restore(0, null);
        election.beginPreVote();
        election.track(B, 1);
        election.track(C, 2);
        assertFalse(election.record(C, 1, new VoteResult(0, true)));
        assertFalse(election.record(OUTSIDER, 2, new VoteResult(0, true)));
        assertFalse(election.record(B, 1, new VoteResult(0, true)));
        assertFalse(election.record(B, 1, new VoteResult(0, true)));
        assertFalse(election.hasQuorum());
        assertFalse(election.beginFormalElection());

        election.beginPreVote();
        assertEquals(2, election.roundNumber());
        election.track(B, 3);
        election.track(C, 4);
        assertFalse(election.record(C, 2, new VoteResult(0, true)));
        assertFalse(election.record(B, 3, new VoteResult(0, true)));
        assertTrue(election.record(C, 4, new VoteResult(0, true)));
    }

    @Test
    void higherTermCancelsCandidacyAndPreservesMonotonicTerm() {
        ReplicaElection election = election(3);
        election.restore(2, null);
        election.beginPreVote();
        election.track(B, 1);
        assertTrue(election.record(B, 1, new VoteResult(2, true)));
        assertTrue(election.beginFormalElection());
        election.track(B, 2);
        assertTrue(election.advanceTerm(9));
        assertEquals(9, election.currentTerm());
        assertNull(election.votedFor());
        assertNull(election.leaderId());
        assertNull(election.phase());
        assertFalse(election.record(B, 2, new VoteResult(3, true)));
        assertFalse(election.becomeLeader());
        assertFalse(election.advanceTerm(8));
        assertFalse(election.advanceTerm(9));
        assertEquals(9, election.currentTerm());
    }

    @Test
    void followingLeaderCancelsRoundPreservesVoteAndSuppressesPreVote() {
        ReplicaElection election = election(3);
        election.restore(2, A);
        election.beginPreVote();
        election.track(B, 1);
        election.follow(C);
        assertFalse(election.record(B, 1, new VoteResult(2, true)));
        assertEquals(ReplicaRole.FOLLOWER, election.role());
        assertEquals(C, election.leaderId());
        assertEquals(A, election.votedFor());
        assertFalse(election.evaluate(new Vote(3, B, 0, 0, VotePhase.PRE_VOTE), 0, 0));
        assertFalse(election.expired(System.nanoTime()));
        assertTrue(election.expired(Long.MAX_VALUE));
    }

    @Test
    void formalCandidateDoesNotGrantCompetingPreVoteBeforeItsDeadline() {
        ReplicaElection election = election(3);
        election.restore(2, null);
        election.beginPreVote();
        election.track(B, 1);
        assertTrue(election.record(B, 1, new VoteResult(2, true)));
        assertTrue(election.beginFormalElection());

        assertFalse(election.evaluate(new Vote(4, B, 0, 0, VotePhase.PRE_VOTE), 0, 0));
    }

    @Test
    void restoredElectionDropsTransientRoundAndRejectsDoubleVoting() {
        ReplicaElection election = election(3);
        election.restore(1, null);
        election.beginPreVote();
        election.track(B, 1);
        election.restore(2, C);
        assertFalse(election.record(B, 1, new VoteResult(2, true)));
        assertFalse(election.hasQuorum());
        assertEquals(C, election.votedFor());
        assertFalse(election.grant(C));
        assertThrows(IllegalStateException.class, () -> election.grant(B));
        assertThrows(IllegalArgumentException.class, () -> election.grant(OUTSIDER));
        assertTrue(election.advanceTerm(3));
        assertTrue(election.grant(B));
        assertFalse(election.grant(B));
    }

    @Test
    void rejectedVotesAreConsumedAndOutstandingRequestsAreBoundedByVoters() {
        ReplicaElection election = election(3);
        election.restore(0, null);
        election.beginPreVote();
        election.track(B, 1);
        assertThrows(IllegalArgumentException.class, () -> election.track(B, 2));
        assertThrows(IllegalArgumentException.class, () -> election.track(A, 3));
        assertThrows(IllegalArgumentException.class, () -> election.track(OUTSIDER, 4));
        assertFalse(election.record(B, 1, new VoteResult(0, false)));
        assertFalse(election.record(B, 1, new VoteResult(0, true)));
        assertFalse(election.hasQuorum());
    }

    @Test
    void singleVoterStillPassesThroughFormalElectionBeforeLeadership() {
        ReplicaElection election = election(1);
        election.restore(0, null);
        election.beginPreVote();
        assertTrue(election.hasQuorum());
        assertFalse(election.becomeLeader());
        assertTrue(election.beginFormalElection());
        election.votePersisted();
        assertTrue(election.becomeLeader());
        assertFalse(election.expired(Long.MAX_VALUE));
        assertTrue(election.advanceTerm(2));
        assertEquals(ReplicaRole.FOLLOWER, election.role());
        assertNull(election.leaderId());
    }

    private static ReplicaElection election(int voters) {
        GroupMembership membership =
                GroupMembership.bootstrap(GroupMembershipConfig.voters(List.of(A, B, C, D, E).subList(0, voters).stream()
                                .collect(Collectors.toSet())));
        return new ReplicaElection(
                A,
                membership,
                new ElectionConfig(
                        Duration.ofHours(1), Duration.ofHours(2), Duration.ofSeconds(1)));
    }
}
