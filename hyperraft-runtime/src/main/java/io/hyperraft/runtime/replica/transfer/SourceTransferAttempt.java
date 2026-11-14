package io.hyperraft.runtime.replica.transfer;

import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferObservation;
import io.hyperraft.core.leadership.TransferObservation.Phase;

/**
 * Owns the monotonic lifecycle of one source ticket on the Replica serial owner.
 *
 * <p>State objects encode which transitions can still send a trigger. Closing
 * a dispatched attempt releases work while retaining governance exclusion.
 */
final class SourceTransferAttempt {
    private final TransferTicket ticket;
    private State state;
    private TransferReceipt retirement;

    SourceTransferAttempt(TransferTicket ticket, long deadline) {
        this.ticket = ticket;
        state = new Prepared(deadline);
    }

    TransferTicket ticket() {
        return ticket;
    }

    boolean blocked() {
        return state.blocked();
    }

    boolean triggerPossible() {
        return state.receipt() == TransferReceipt.Kind.SOURCE_CLOSED_TRIGGER_POSSIBLE;
    }

    boolean closedWithoutTrigger() {
        return !state.blocked() && (state.receipt() == TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER
                || retirement != null
                && retirement.kind() == TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER);
    }

    Long barrier() {
        return state.barrier();
    }

    long nextDeadlineNanos() {
        Long deadline = state.deadline();
        return deadline == null ? Long.MAX_VALUE : deadline;
    }

    void expire(long now) {
        if (state.deadline() != null && now - state.deadline() >= 0) {
            state = state.retire();
        }
    }

    void start(long now, long barrier, long remainingNanos) {
        boolean expired = state.deadline() != null && now - state.deadline() >= 0;
        expire(now);
        if (expired || remainingNanos <= 0) {
            throw new TransferFailure(TransferFailure.Reason.TICKET_EXPIRED);
        }
        long budget = state.deadline() == null ? remainingNanos
                : Math.min(remainingNanos, state.deadline() - now);
        state = state.start(barrier, now + budget);
    }

    boolean claimTrigger(long now) {
        expire(now);
        State next = state.dispatch();
        boolean claimed = next != state;
        state = next;
        return claimed;
    }

    TransferReceipt.Kind retire() {
        state = state.retire();
        return state.receipt();
    }

    void proveRetired() {
        state = new Fenced(state.barrier());
    }

    void recordRetirement(TransferReceipt receipt) {
        retirement = receipt;
    }

    TransferObservation observation() {
        return new TransferObservation(ticket, state.phase(),
                TransferObservation.Reason.OBSERVED, state.barrier(), retirement);
    }

    private sealed interface State permits Prepared, CatchingUp, Dispatched, Retired, Closed, Fenced {
        Phase phase();

        default boolean blocked() {
            return true;
        }

        default Long deadline() {
            return null;
        }

        default Long barrier() {
            return null;
        }

        default State start(long barrier, long deadline) {
            throw new TransferFailure(TransferFailure.Reason.TICKET_RETIRED);
        }

        default State dispatch() {
            return this;
        }

        State retire();

        TransferReceipt.Kind receipt();
    }

    private record Prepared(Long deadline) implements State {
        @Override
        public Phase phase() {
            return Phase.PREPARED;
        }

        @Override
        public State start(long barrier, long startDeadline) {
            if (barrier < 0) {
                throw new IllegalArgumentException("negative transfer barrier");
            }
            return new CatchingUp(startDeadline, barrier);
        }

        @Override
        public State retire() {
            return new Closed(null);
        }

        @Override
        public TransferReceipt.Kind receipt() {
            return TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER;
        }
    }

    private record CatchingUp(Long deadline, Long barrier) implements State {
        @Override
        public Phase phase() {
            return Phase.CATCHING_UP;
        }

        @Override
        public State start(long ignored, long ignoredDeadline) {
            // A duplicate Start cannot reset the deadline or the fixed barrier.
            return this;
        }

        @Override
        public State dispatch() {
            return new Dispatched(deadline, barrier);
        }

        @Override
        public State retire() {
            return new Closed(barrier);
        }

        @Override
        public TransferReceipt.Kind receipt() {
            return TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER;
        }
    }

    private record Dispatched(Long deadline, Long barrier) implements State {
        @Override
        public Phase phase() {
            return Phase.TRIGGER_DISPATCHED;
        }

        @Override
        public State start(long ignored, long ignoredDeadline) {
            return this;
        }

        @Override
        public State retire() {
            // No more work is retained, but the single trigger may be in transit.
            return new Retired(barrier);
        }

        @Override
        public TransferReceipt.Kind receipt() {
            return TransferReceipt.Kind.SOURCE_CLOSED_TRIGGER_POSSIBLE;
        }
    }

    private record Retired(Long barrier) implements State {
        @Override
        public Phase phase() {
            return Phase.RETIRED_AWAITING_PROOF;
        }

        @Override
        public State retire() {
            return this;
        }

        @Override
        public TransferReceipt.Kind receipt() {
            return TransferReceipt.Kind.SOURCE_CLOSED_TRIGGER_POSSIBLE;
        }
    }

    private record Closed(Long barrier) implements State {
        @Override
        public Phase phase() {
            return Phase.CLOSED;
        }

        @Override
        public boolean blocked() {
            return false;
        }

        @Override
        public State retire() {
            return this;
        }

        @Override
        public TransferReceipt.Kind receipt() {
            return TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER;
        }
    }

    private record Fenced(Long barrier) implements State {
        @Override
        public Phase phase() {
            return Phase.CLOSED;
        }

        @Override
        public boolean blocked() {
            return false;
        }

        @Override
        public State retire() {
            return this;
        }

        @Override
        public TransferReceipt.Kind receipt() {
            return TransferReceipt.Kind.RETIRED_UNKNOWN_HISTORY;
        }
    }
}
