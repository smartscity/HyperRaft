package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.ReplicaIdentity;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.core.log.LogDurability;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.MembershipDigest;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.runtime.replica.transfer.TransferFailure;
import io.hyperraft.storage.log.LogStorage;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

/**
 * Checks transfer eligibility against actual serial-owner facts at each boundary.
 *
 * <p>ReadIndex proves quorum separately. A sampled UI role, caller-supplied term,
 * or a log match without the exact committed configuration is insufficient.
 */
@RequiredArgsConstructor
final class TransferPreconditions {
    private final ReplicaIdentity identity;
    private final ReplicaElection election;
    private final MembershipLog membership;
    private final LogStorage log;
    private final MembershipChangeFlow changes;
    private final ReplicaLifecycle lifecycle;

    GroupMembership stable() {
        GroupMembership actual = membership.current();
        if (!lifecycle.running() || log.durability() != LogDurability.SYNC_CONFIRMED
                || !(actual.configuration() instanceof StableMembership)
                || actual.configurationLogIndex() > log.commitIndex()
                || !actual.isVoter(identity.nodeId()) || !changes.canTransferLeadership()) {
            throw changed();
        }
        return actual;
    }

    GroupMembership leader() {
        GroupMembership actual = stable();
        if (election.role() != ReplicaRole.LEADER || !identity.nodeId().equals(election.leaderId())) {
            throw changed();
        }
        return actual;
    }

    LeadershipConfirmation confirmation(long term, GroupMembership configuration,
                                        long index, UUID nonce) {
        if (term != election.currentTerm() || !configuration.equals(leader())
                || index < configuration.configurationLogIndex()
                || log.term(log.commitIndex()) != term) {
            throw changed();
        }
        return new LeadershipConfirmation(identity.clusterId(), identity.groupId(), identity.nodeId(),
                identity.incarnation(), term, configuration.configurationLogIndex(),
                MembershipDigest.of(configuration), index, nonce);
    }

    void source(TransferTicket ticket) {
        GroupMembership actual = leader();
        if (!identity.contains(ticket) || !identity.nodeId().equals(ticket.sourceNodeId())
                || !identity.incarnation().equals(ticket.sourceIncarnation())
                || !actual.isVoter(ticket.targetNodeId())) {
            throw changed();
        }
        exact(ticket, actual);
    }

    void target(TransferTicket ticket) {
        GroupMembership actual = stable();
        if (!identity.contains(ticket) || !identity.nodeId().equals(ticket.targetNodeId())
                || !identity.incarnation().equals(ticket.targetIncarnation())
                || !actual.isVoter(ticket.sourceNodeId())) {
            throw changed();
        }
        exact(ticket, actual);
    }

    void exact(TransferTicket ticket, GroupMembership actual) {
        if (ticket.sourceTerm() != election.currentTerm()
                || ticket.configurationLogIndex() != actual.configurationLogIndex()
                || !ticket.configurationDigest().equals(MembershipDigest.of(actual))) {
            throw changed();
        }
    }

    long term() {
        return election.currentTerm();
    }

    ReplicaIdentity identity() {
        return identity;
    }

    static TransferFailure changed() {
        return new TransferFailure(TransferFailure.Reason.PRECONDITION_CHANGED);
    }
}
