package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.storage.election.ElectionMetadata;

/** Election request/reply flow, including the durable term/vote-before-grant boundary. */
final class ElectionFlow {
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final ReplicaPeerChannel peers;
    private final RoleTransitionFlow transitions;
    private final Runnable publish;

    ElectionFlow(ReplicaElection election, ReplicaStorage storage, ReplicaPeerChannel peers,
            RoleTransitionFlow transitions, Runnable publish) {
        this.election = election;
        this.storage = storage;
        this.peers = peers;
        this.transitions = transitions;
        this.publish = publish;
    }

    void restore(ElectionMetadata metadata) {
        election.restore(metadata.currentTerm(), metadata.votedFor());
        peers.reset();
    }

    boolean tick(long now) {
        if (!election.expired(now)) {
            return false;
        }
        election.beginPreVote();
        publish.run();
        if (election.hasQuorum()) {
            beginFormalElection();
        }
        else {
            requestVotes();
        }
        return true;
    }

    private void beginFormalElection() {
        if (!election.beginFormalElection()) {
            return;
        }
        publish.run();
        storage.saveElection(election, () -> {
            if (election.hasQuorum()) {
                transitions.elected();
            }
            else {
                requestVotes();
            }
        });
    }

    private void requestVotes() {
        Vote vote = election.request(storage.log().lastIndex(), storage.log().lastTerm());
        for (var peer : peers.peers()) {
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
        } else if (vote.term() > election.currentTerm()) {
            transitions.higherTerm(vote.term(), () -> grantFormalVote(request));
        } else {
            grantFormalVote(request);
        }
    }

    private void grantFormalVote(PeerRequest<Vote> request) {
        if (!evaluate(request.payload())) {
            reply(request, false);
            return;
        }
        if (election.grant(request.payload().candidateId())) {
            publish.run();
            storage.saveElection(election, () -> reply(request, true));
        } else {
            reply(request, true);
        }
    }

    private boolean evaluate(Vote vote) {
        return election.evaluate(vote, storage.log().lastIndex(), storage.log().lastTerm());
    }

    private void reply(PeerRequest<Vote> request, boolean granted) {
        peers.voteResult(request, new VoteResult(election.currentTerm(), granted));
    }

    void onResult(PeerRequest<VoteResult> reply) {
        if (reply.payload().term() > election.currentTerm()) {
            transitions.higherTerm(reply.payload().term(), () -> {
            });
        } else if (election.record(reply.source(), reply.id(), reply.payload())) {
            if (election.phase() == VotePhase.PRE_VOTE) {
                beginFormalElection();
            }
            else {
                transitions.elected();
            }
        }
    }
}
