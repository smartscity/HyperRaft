package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.observability.metric.RaftObservation;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Election request/reply flow, including the durable term/vote-before-grant
 * boundary.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ElectionFlow {
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final ReplicaPeerChannel peers;
    private final RoleTransitionFlow transitions;
    private final Runnable publish;
    private final RaftObservation observation;
    private final ReplicaLifecycle lifecycle;

    void restore(ElectionMetadata metadata) {
        election.restore(metadata.currentTerm(), metadata.votedFor());
        peers.reset();
    }

    long nextDeadlineNanos() {
        return election.nextDeadlineNanos();
    }

    boolean tick(long now) {
        if (!election.expired(now)) {
            return false;
        }
        election.beginPreVote();
        publish.run();
        if (election.hasQuorum()) {
            beginFormalElection();
        } else {
            requestVotes();
        }
        return true;
    }

    private void beginFormalElection() {
        if (!election.beginFormalElection()) {
            return;
        }
        publish.run();
        persistCampaign();
    }

    private void requestVotes() {
        Vote vote = election.request(storage.log().lastIndex(), storage.log().lastTerm());
        for (var peer : peers.peers()) {
            if (!election.isVoter(peer)) {
                continue;
            }
            long id = peers.nextRequestId();
            election.track(peer, id);
            peers.vote(peer, id, vote);
        }
    }

    void onVote(PeerRequest<Vote> request) {
        Vote vote = request.payload();
        if (!vote.candidateId().equals(request.source())) {
            return;
        }
        if (vote.phase() == VotePhase.PRE_VOTE) {
            reply(request, evaluate(vote));
        } else if (vote.term() < election.currentTerm()) {
            reply(request, false);
        } else {
            grantFormalVote(request);
        }
    }

    private void grantFormalVote(PeerRequest<Vote> request) {
        boolean termChanged = transitions.stageHigherTerm(request.payload().term());
        boolean granted = evaluate(request.payload());
        boolean voteChanged = granted && election.grant(request.payload().candidateId());
        if (termChanged || voteChanged) {
            publish.run();
            storage.saveElection(
                    election,
                    () -> {
                        if (granted) {
                            election.votePersisted();
                        }
                        reply(request, granted);
                    });
        } else {
            reply(request, granted);
        }
    }

    private boolean evaluate(Vote vote) {
        return election.evaluate(vote, storage.log().lastIndex(), storage.log().lastTerm());
    }

    private void reply(PeerRequest<Vote> request, boolean granted) {
        peers.voteResult(request, new VoteResult(election.currentTerm(), granted));
        observation.voteReplied(granted);
    }

    void onResult(PeerRequest<VoteResult> reply) {
        if (reply.payload().term() > election.currentTerm()) {
            transitions.higherTerm(reply.payload().term(), () -> {});
        } else if (election.record(reply.source(), reply.id(), reply.payload())) {
            if (election.phase() == VotePhase.PRE_VOTE) {
                beginFormalElection();
            } else {
                transitions.elected();
            }
        }
    }

    /**
     * Starts a durable formal election only for a verified caught-up trigger.
     */
    boolean canAcceptTransfer(NodeId source, long term, long barrier) {
        return election.canAcceptTransfer(source, term, storage.log().commitIndex())
                && storage.log().lastIndex() >= barrier;
    }

    /**
     * Starts an election only after the target gate consumed its ticket.
     */
    void transferElection() {
        election.beginTransferElection();
        publish.run();
        persistCampaign();
    }

    /**
     * Stops current leadership for an explicitly consumed manual recovery ticket.
     */
    void revalidateLeadership() {
        transitions.follow(null);
        transferElection();
    }

    private void persistCampaign() {
        long term = election.currentTerm();
        long round = election.roundNumber();
        storage.saveElection(election, () -> {
            if (!lifecycle.running() || election.currentTerm() != term
                    || election.roundNumber() != round || election.phase() != VotePhase.ELECTION) {
                return;
            }
            election.votePersisted();
            publish.run();
            if (election.hasQuorum()) {
                transitions.elected();
            } else {
                requestVotes();
            }
        });
    }
}
