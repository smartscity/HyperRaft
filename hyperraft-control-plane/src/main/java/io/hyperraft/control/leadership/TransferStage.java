package io.hyperraft.control.leadership;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.hyperraft.control.operation.OperationStatus;
import io.hyperraft.core.leadership.TransferTicket;
import java.util.Objects;

/**
 * Owns which transfer lifecycle transitions still have authority to send Start.
 *
 * <p>Only Prepared can become Executing. Finished is immutable historical
 * outcome; subsequent recovery changes evidence, never reopens this state.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
@JsonSubTypes({
        @JsonSubTypes.Type(value = TransferStage.Preparing.class, name = "PREPARING"),
        @JsonSubTypes.Type(value = TransferStage.Prepared.class, name = "PREPARED"),
        @JsonSubTypes.Type(value = TransferStage.Executing.class, name = "EXECUTING"),
        @JsonSubTypes.Type(value = TransferStage.Finished.class, name = "FINISHED")
})
public sealed interface TransferStage {
    enum Phase { PREPARING, PREPARED, CATCHING_UP, ELECTION_REQUESTED, OBSERVING, RETIRING, FINISHED }
    enum SendState { NOT_SENT, SEND_INTENT, SENT_OR_UNKNOWN }
    enum Result { ALREADY_LEADER, TARGET_CONFIRMED, REJECTED, CANCELLED_BEFORE_TRIGGER, UNKNOWN_OUTCOME }

    Phase phase();
    OperationStatus status();

    default TransferTicket ticket() {
        return null;
    }

    default String executeKeyHash() {
        return null;
    }

    default SendState sendState() {
        return SendState.NOT_SENT;
    }

    default Executing execute(String keyHash) {
        throw new IllegalStateException("transfer is not prepared");
    }

    default Finished finish(Result result, TransferReason reason) {
        return new Finished(ticket(), executeKeyHash(), sendState(), result, reason);
    }

    record Preparing() implements TransferStage {
        @Override
        public Phase phase() {
            return Phase.PREPARING;
        }

        @Override
        public OperationStatus status() {
            return OperationStatus.PENDING;
        }
    }

    record Prepared(TransferTicket ticket) implements TransferStage {
        public Prepared {
            Objects.requireNonNull(ticket);
        }

        @Override
        public Phase phase() {
            return Phase.PREPARED;
        }

        @Override
        public OperationStatus status() {
            return OperationStatus.PENDING;
        }

        @Override
        public Executing execute(String keyHash) {
            return new Executing(ticket, keyHash, SendState.SEND_INTENT, Phase.CATCHING_UP);
        }
    }

    record Executing(TransferTicket ticket, String executeKeyHash, SendState sendState,
                     Phase phase) implements TransferStage {
        public Executing {
            Objects.requireNonNull(ticket);
            hash(executeKeyHash);
            Objects.requireNonNull(sendState);
            if (sendState == SendState.NOT_SENT
                    || phase != Phase.CATCHING_UP && phase != Phase.ELECTION_REQUESTED
                    && phase != Phase.OBSERVING && phase != Phase.RETIRING) {
                throw new IllegalArgumentException("invalid executing transfer state");
            }
        }

        @Override
        public OperationStatus status() {
            return OperationStatus.RUNNING;
        }

        public Executing observed(Phase next) {
            return new Executing(ticket, executeKeyHash, SendState.SENT_OR_UNKNOWN, next);
        }
    }

    record Finished(TransferTicket ticket, String executeKeyHash, SendState sendState,
                    Result result, TransferReason reason) implements TransferStage {
        public Finished {
            Objects.requireNonNull(sendState);
            Objects.requireNonNull(result);
            Objects.requireNonNull(reason);
            if (executeKeyHash != null) {
                hash(executeKeyHash);
            }
            if (sendState != SendState.NOT_SENT && (ticket == null || executeKeyHash == null)
                    || result == Result.ALREADY_LEADER && sendState != SendState.NOT_SENT) {
                throw new IllegalArgumentException("invalid finished transfer state");
            }
        }

        @Override
        public Phase phase() {
            return Phase.FINISHED;
        }

        @Override
        public OperationStatus status() {
            return switch (result) {
                case ALREADY_LEADER, TARGET_CONFIRMED -> OperationStatus.SUCCEEDED;
                case REJECTED -> OperationStatus.FAILED;
                case CANCELLED_BEFORE_TRIGGER -> OperationStatus.CANCELLED;
                case UNKNOWN_OUTCOME -> OperationStatus.INDETERMINATE;
            };
        }

        @Override
        public Finished finish(Result ignored, TransferReason ignoredReason) {
            return this;
        }
    }

    private static void hash(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("invalid idempotency hash");
        }
    }
}
