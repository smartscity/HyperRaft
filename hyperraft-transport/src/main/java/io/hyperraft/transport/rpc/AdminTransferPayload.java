package io.hyperraft.transport.rpc;

import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.TransferObservation;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferTicket;
import java.util.Objects;

/**
 * Identifies exactly one typed transfer result, separate from an RPC status.
 */
public sealed interface AdminTransferPayload extends AdminPayload {
    record Prepared(TransferTicket ticket) implements AdminTransferPayload {
        public Prepared {
            Objects.requireNonNull(ticket);
        }
    }

    record Observed(TransferObservation observation) implements AdminTransferPayload {
        public Observed {
            Objects.requireNonNull(observation);
        }
    }

    record Retired(TransferReceipt receipt) implements AdminTransferPayload {
        public Retired {
            Objects.requireNonNull(receipt);
        }
    }

    record Confirmed(LeadershipConfirmation confirmation) implements AdminTransferPayload {
        public Confirmed {
            Objects.requireNonNull(confirmation);
        }
    }
}
