package io.hyperraft.benchmark.account;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import static io.hyperraft.benchmark.account.AccountModel.*;

/**
 * Selects the shared business history representation for both benchmark engines.
 *
 * <p>COPY preserves the previous full-copy baseline. SHARED changes allocation,
 * not commands, results, retention, snapshots or ordinary-write semantics.
 */
public enum AccountHistoryPolicy {
    COPY {
        @Override
        State install(State before, Batch batch, Map<Integer, Account> accounts) {
            var receipts = new HashMap<>(before.receipts());
            for (Fact fact : batch.facts()) {
                if (receipts.putIfAbsent(fact.request().id(), fact) != null) {
                    throw new IllegalStateException("duplicate fact in result batch");
                }
            }
            var events = new ArrayList<>(before.outbox());
            events.addAll(batch.events());
            return new State(batch.resultRevision(), accounts, receipts, events);
        }
    },
    SHARED {
        @Override
        State install(State before, Batch batch, Map<Integer, Account> accounts) {
            ReceiptHistory receipts = ReceiptHistory.copyOf(before.receipts());
            for (Fact fact : batch.facts()) {
                receipts = receipts.add(fact);
            }
            OutboxHistory events = OutboxHistory.copyOf(before.outbox());
            for (Event event : batch.events()) {
                events = events.addEvent(event);
            }
            return new State(batch.resultRevision(), accounts, receipts, events);
        }
    };

    abstract State install(State before, Batch batch, Map<Integer, Account> accounts);

    /**
     * Uses one explicit process-wide experiment setting for both adapters.
     */
    public static AccountHistoryPolicy configured() {
        return valueOf(System.getProperty("hyperraft.benchmark.accountHistory", "SHARED"));
    }
}
