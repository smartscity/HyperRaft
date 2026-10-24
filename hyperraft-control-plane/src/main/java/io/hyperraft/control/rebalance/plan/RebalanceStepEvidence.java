package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.AdminStepAction;
import io.hyperraft.core.governance.AdminStepEffect;
import io.hyperraft.core.governance.AdminStepObservation;
import io.hyperraft.core.governance.AdminStepVersions;
import io.hyperraft.core.governance.GovernanceObservation;
import io.hyperraft.core.membership.model.MembershipDigest;
import io.hyperraft.core.membership.model.StableMembership;
import java.util.Objects;

/**
 * Separates a step's historical attribution from fresh evidence allowing release.
 *
 * <p>The read adapter validates caller-issued nonces before constructing this
 * value. A closed local slot alone is insufficient: the current Leader must
 * also prove a stable committed configuration. Node disk effects additionally
 * require actual facts from the same Node, never a remote Raft term substitute.
 */
public record RebalanceStepEvidence(AdminStepObservation owner,
                                    GovernanceObservation actualOwner,
                                    GovernanceObservation leader, long observedAt) {
    public RebalanceStepEvidence {
        Objects.requireNonNull(owner);
        Objects.requireNonNull(actualOwner);
        Objects.requireNonNull(leader);
        var ticket = owner.ticket();
        if (observedAt < 0 || leader.confirmation() == null
                || !(leader.membership().configuration() instanceof StableMembership)
                || !leader.authorityId().equals(ticket.authorityId())
                || !leader.clusterId().equals(ticket.clusterId())
                || !leader.groupId().equals(ticket.groupId())
                || !actualOwner.authorityId().equals(ticket.authorityId())
                || !actualOwner.clusterId().equals(ticket.clusterId())
                || !actualOwner.groupId().equals(ticket.groupId())) {
            throw new IllegalArgumentException("invalid step settlement scope or quorum");
        }
        if (ticket.action() != AdminStepAction.MEMBERSHIP
                && (!actualOwner.nodeId().equals(ticket.issuerNodeId())
                || !actualOwner.nodeIncarnation().equals(owner.ownerIncarnation())
                || !actualOwner.hosting().equals(owner.currentVersions()))) {
            throw new IllegalArgumentException("Node settlement must come from its actual catalog owner");
        }
    }

    public boolean safeToClose() {
        if (!owner.safeToClose()) {
            return false;
        }
        if (owner.ticket().action() == AdminStepAction.MEMBERSHIP) {
            var before = (AdminStepVersions.Membership) owner.ticket().expectedVersions();
            // A different owner can fence only by proving a strictly higher term.
            return leader.confirmation().term() >= before.term()
                    && (owner.ownerIncarnation().equals(owner.ticket().issuerIncarnation())
                    || leader.confirmation().term() > before.term());
        }
        return !actualOwner.cleanupPending() && !actualOwner.hostingBlocked();
    }

    public boolean attributedEffectMatchesActual() {
        if (!safeToClose()) {
            return false;
        }
        if (owner.outcome() instanceof AdminStepEffect.Membership effect) {
            return effect.configurationLogIndex() == leader.membership().configurationLogIndex()
                    && effect.membershipDigest().equals(MembershipDigest.of(leader.membership()));
        }
        if (owner.outcome() instanceof AdminStepEffect.Hosting effect) {
            return effect.version().equals(actualOwner.hosting().version())
                    && effect.state() == actualOwner.hosting().state()
                    && effect.mutation().equals(actualOwner.lastMutation());
        }
        return false;
    }
}
