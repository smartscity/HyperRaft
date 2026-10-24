package io.hyperraft.control.leadership;

import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferTicket;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Keeps the sole possible recovery election independently of bounded attempt history.
 *
 * <p>Replacing the last CHECK/RETIRE detail never drops an unresolved election
 * ticket. A new recovery HTTP request does not allocate another election ticket.
 */
public record TransferRecovery(Election election, Attempt latest, long attemptCount) {
    public enum Mode { CHECK, RETIRE, REVALIDATE_TERM }
    public enum State { RUNNING, FINISHED }

    public TransferRecovery {
        if (attemptCount < 0 || (attemptCount == 0) != (latest == null)) {
            throw new IllegalArgumentException("invalid recovery history");
        }
    }

    public static TransferRecovery empty() {
        return new TransferRecovery(null, null, 0);
    }

    public boolean active() {
        return latest != null && latest.state() == State.RUNNING;
    }

    public boolean fenced() {
        return fenced(null);
    }

    public boolean fenced(io.hyperraft.core.leadership.LeadershipConfirmation shared) {
        return election == null || election.sendState() == TransferStage.SendState.NOT_SENT
                || election.fence().proof(election.ticket(), shared) != null;
    }

    public record Election(TransferTicket ticket, TransferStage.SendState sendState,
                           TransferFence fence) {
        public Election {
            Objects.requireNonNull(ticket);
            Objects.requireNonNull(sendState);
            Objects.requireNonNull(fence);
            if (ticket.purpose() != TransferPurpose.REVALIDATE_TERM) {
                throw new IllegalArgumentException("revalidation ticket required");
            }
        }

        public Election sendIntent() {
            if (sendState != TransferStage.SendState.NOT_SENT) {
                throw new IllegalStateException("recovery election cannot be resent");
            }
            return new Election(ticket, TransferStage.SendState.SEND_INTENT, fence);
        }
    }

    public record Attempt(UUID id, String keyHash, Mode mode, State state,
                          String startedAt, long elapsedMillis, TransferReason outcome) {
        public Attempt {
            Objects.requireNonNull(id);
            Objects.requireNonNull(mode);
            Objects.requireNonNull(state);
            Objects.requireNonNull(outcome);
            Instant.parse(startedAt);
            if (keyHash == null || !keyHash.matches("[0-9a-f]{64}") || elapsedMillis < 0) {
                throw new IllegalArgumentException("invalid recovery attempt");
            }
        }
    }
}
