package io.hyperraft.runtime.governance;

import io.hyperraft.core.governance.AdminStepEffect;
import io.hyperraft.core.governance.AdminStepFailure;
import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepObservation;
import io.hyperraft.core.governance.AdminStepTicket;
import io.hyperraft.core.governance.AdminStepVersions;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

/**
 * Owns one prepared step's single consumption and accepted-effect lifecycle.
 *
 * <p>Every method belongs to the existing serial Replica or Node lifecycle owner.
 * The caller checks actual versions immediately before claim, delegates only when
 * claim returns true, and polls accepted completion on that same owner. This slot
 * owns no I/O, thread, cancellation Future or retry mechanism.
 */
public final class GovernedStepSlot {
    private static final long MAX_PREPARATION_NANOS = Duration.ofSeconds(30).toNanos();
    private final AdminStepIntent intent;
    private final AdminStepTicket ticket;
    private Stage stage;

    public GovernedStepSlot(AdminStepIntent intent, AdminStepTicket ticket,
                            long now, long remainingNanos) {
        this.intent = Objects.requireNonNull(intent);
        this.ticket = Objects.requireNonNull(ticket);
        if (!ticket.matches(intent)) {
            throw new AdminStepFailure(AdminStepFailure.Reason.INVALID_TICKET);
        }
        if (remainingNanos <= 0) {
            throw new AdminStepFailure(AdminStepFailure.Reason.DEADLINE_EXCEEDED);
        }
        stage = new Prepared(now + Math.min(remainingNanos, MAX_PREPARATION_NANOS));
    }

    public AdminStepIntent intent() {
        return intent;
    }

    public AdminStepTicket ticket() {
        return ticket;
    }

    /**
     * Consumes before delegation. Duplicate consumed requests return false.
     */
    public boolean claim(long now) {
        expire(now);
        Stage previous = stage;
        stage = stage.consume();
        return stage != previous;
    }

    /**
     * Returns the next eligible prepared-step expiry without changing effect state.
     */
    public long nextDeadlineNanos() {
        return stage.nextDeadlineNanos();
    }

    public void expire(long now) {
        stage = stage.expire(now);
    }

    /**
     * Closes future Start while leaving every accepted effect with its original owner.
     */
    public void retire() {
        stage = stage.retire();
    }

    /**
     * Records a rejection only when the owner knows no action reached log or disk admission.
     */
    public void rejectBeforeEffect() {
        stage = stage.reject();
    }

    public void complete(AdminStepEffect effect) {
        Objects.requireNonNull(effect);
        if ((ticket.expectedVersions() instanceof AdminStepVersions.Membership)
                != (effect instanceof AdminStepEffect.Membership)
                || effect instanceof AdminStepEffect.Hosting hosting && !hosting.mutation().matches(ticket)) {
            throw new IllegalArgumentException("step completion does not match its ticket");
        }
        stage = stage.complete(effect);
    }

    /**
     * Retains an uncertain accepted effect; failure is not proof that nothing happened.
     */
    public void failedAfterAcceptance() {
        stage = stage.failed();
    }

    /**
     * Settles unknown membership history only after a higher-term Stable quorum proof.
     *
     * <p>The requesting owner must also have no outstanding local storage or
     * membership work. Hosting actions cannot use this Raft proof.
     */
    public void fenceMembership(LeadershipConfirmation proof) {
        if (!(ticket.expectedVersions() instanceof AdminStepVersions.Membership original)
                || !proof.clusterId().equals(ticket.clusterId()) || !proof.groupId().equals(ticket.groupId())
                || proof.term() <= original.term()) {
            throw new AdminStepFailure(AdminStepFailure.Reason.PRECONDITION_CHANGED);
        }
        stage = stage.fence();
    }

    /**
     * Settles this owner's old work after observing a higher term and committed Stable state.
     *
     * <p>The caller must have drained local I/O and membership work. This proves
     * local closure only; Control still needs a fresh current-Leader quorum
     * confirmation before releasing an unknown Group operation.
     */
    public void settleLocalMembership(long currentTerm) {
        if (!(ticket.expectedVersions() instanceof AdminStepVersions.Membership original)
                || currentTerm <= original.term()) {
            throw new AdminStepFailure(AdminStepFailure.Reason.PRECONDITION_CHANGED);
        }
        stage = stage.fence();
    }

    public boolean blocksNewStep() {
        return !stage.closed() || !stage.settled();
    }

    public boolean prepared() {
        return stage instanceof Prepared;
    }

    public boolean unknownUnsettled() {
        return stage == Unknown.INSTANCE;
    }

    public AdminStepObservation observe(UUID nonce, long retiredThrough,
                                         AdminStepVersions current, LeadershipConfirmation confirmation) {
        return new AdminStepObservation(ticket, nonce, ticket.issuerIncarnation(), retiredThrough,
                stage.effectState(), stage.closed(), stage.settled(), stage.outcome(), current, confirmation);
    }

    private sealed interface Stage {
        AdminStepObservation.EffectState effectState();

        default boolean closed() {
            return true;
        }

        default boolean settled() {
            return true;
        }

        default AdminStepEffect outcome() {
            return null;
        }

        default long nextDeadlineNanos() {
            return Long.MAX_VALUE;
        }

        default Stage expire(long now) {
            return this;
        }

        default Stage consume() {
            return this;
        }

        default Stage retire() {
            return this;
        }

        default Stage complete(AdminStepEffect effect) {
            throw new IllegalStateException("step has no accepted completion");
        }

        default Stage reject() {
            throw new IllegalStateException("step cannot be rejected before effect");
        }

        default Stage failed() {
            throw new IllegalStateException("step has no accepted failure");
        }

        default Stage fence() {
            return this;
        }
    }

    private record Prepared(long deadline) implements Stage {
        @Override
        public long nextDeadlineNanos() {
            return deadline;
        }

        @Override
        public AdminStepObservation.EffectState effectState() {
            return AdminStepObservation.EffectState.NOT_STARTED;
        }

        @Override
        public boolean closed() {
            return false;
        }

        @Override
        public Stage expire(long now) {
            return deadline - now <= 0 ? NotStarted.INSTANCE : this;
        }

        @Override
        public Stage consume() {
            return Accepted.INSTANCE;
        }

        @Override
        public Stage retire() {
            return NotStarted.INSTANCE;
        }
    }

    private enum Accepted implements Stage {
        INSTANCE;

        @Override
        public AdminStepObservation.EffectState effectState() {
            return AdminStepObservation.EffectState.ACCEPTED_PENDING;
        }

        @Override
        public boolean settled() {
            return false;
        }

        @Override
        public Stage complete(AdminStepEffect effect) {
            return new Completed(effect);
        }

        @Override
        public Stage reject() {
            return NotStarted.INSTANCE;
        }

        @Override
        public Stage failed() {
            return Unknown.INSTANCE;
        }

        @Override
        public Stage fence() {
            throw new AdminStepFailure(AdminStepFailure.Reason.ACCEPTED_PENDING);
        }
    }

    private enum NotStarted implements Stage {
        INSTANCE;

        @Override
        public AdminStepObservation.EffectState effectState() {
            return AdminStepObservation.EffectState.NOT_STARTED;
        }

        @Override
        public Stage consume() {
            throw new AdminStepFailure(AdminStepFailure.Reason.STEP_RETIRED);
        }
    }

    private record Completed(AdminStepEffect outcome) implements Stage {
        @Override
        public AdminStepObservation.EffectState effectState() {
            return AdminStepObservation.EffectState.COMPLETED;
        }

        @Override
        public Stage complete(AdminStepEffect effect) {
            if (!outcome.equals(effect)) {
                throw new IllegalStateException("step completion changed");
            }
            return this;
        }
    }

    private enum Unknown implements Stage {
        INSTANCE;

        @Override
        public AdminStepObservation.EffectState effectState() {
            return AdminStepObservation.EffectState.UNKNOWN;
        }

        @Override
        public boolean settled() {
            return false;
        }

        @Override
        public Stage fence() {
            return FencedUnknown.INSTANCE;
        }
    }

    private enum FencedUnknown implements Stage {
        INSTANCE;

        @Override
        public AdminStepObservation.EffectState effectState() {
            return AdminStepObservation.EffectState.UNKNOWN;
        }
    }
}
