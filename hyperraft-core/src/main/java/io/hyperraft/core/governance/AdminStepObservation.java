package io.hyperraft.core.governance;

import io.hyperraft.core.leadership.LeadershipConfirmation;
import java.util.Objects;
import java.util.UUID;

/**
 * Correlated owner evidence about history, future admission and accepted effects.
 *
 * <p>Closing future admission does not imply that an accepted configuration or
 * disk operation has settled. Control verifies the responding endpoint, nonce
 * and current actual state before it can advance a persisted plan.
 */
public record AdminStepObservation(
        AdminStepTicket ticket, UUID nonce, UUID ownerIncarnation, long retiredThrough,
        EffectState effectState, boolean futureAdmissionClosed, boolean settled,
        AdminStepEffect outcome, AdminStepVersions currentVersions, LeadershipConfirmation confirmation) {
    public enum EffectState { NOT_STARTED, ACCEPTED_PENDING, COMPLETED, UNKNOWN }

    public AdminStepObservation {
        Objects.requireNonNull(ticket, "ticket");
        Objects.requireNonNull(nonce, "nonce");
        Objects.requireNonNull(ownerIncarnation, "ownerIncarnation");
        Objects.requireNonNull(effectState, "effectState");
        Objects.requireNonNull(currentVersions, "currentVersions");
        if (retiredThrough < 0 || (outcome != null) != (effectState == EffectState.COMPLETED)
                || effectState == EffectState.ACCEPTED_PENDING && settled
                || effectState == EffectState.COMPLETED && (!settled || !futureAdmissionClosed)
                || effectState == EffectState.NOT_STARTED && !settled
                || (ticket.action() == AdminStepAction.MEMBERSHIP)
                != (currentVersions instanceof AdminStepVersions.Membership)) {
            throw new IllegalArgumentException("inconsistent governed-step observation");
        }
        if (outcome != null) {
            if ((ticket.action() == AdminStepAction.MEMBERSHIP)
                    != (outcome instanceof AdminStepEffect.Membership)
                    || outcome instanceof AdminStepEffect.Hosting hosting && !hosting.mutation().matches(ticket)) {
                throw new IllegalArgumentException("governed-step effect association mismatch");
            }
        }
        if (confirmation != null && (ticket.action() != AdminStepAction.MEMBERSHIP
                || !confirmation.clusterId().equals(ticket.clusterId())
                || !confirmation.groupId().equals(ticket.groupId())
                || !confirmation.nonce().equals(nonce)
                || !(currentVersions instanceof AdminStepVersions.Membership membership)
                || confirmation.term() != membership.term()
                || confirmation.configurationLogIndex() != membership.configurationLogIndex()
                || !confirmation.configurationDigest().equals(membership.membershipDigest()))) {
            throw new IllegalArgumentException("governed-step quorum evidence mismatch");
        }
    }

    public boolean safeToClose() {
        return futureAdmissionClosed && settled;
    }
}
