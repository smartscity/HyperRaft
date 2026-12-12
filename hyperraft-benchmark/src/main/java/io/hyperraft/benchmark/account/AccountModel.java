package io.hyperraft.benchmark.account;

import io.hyperraft.core.command.Command;
import java.util.List;
import java.util.Map;

/**
 * Immutable account-example values; none of these types enter the Raft core.
 */
public final class AccountModel {
    public static final int MAX_RECEIPTS = 65536;

    private AccountModel() {}

    public enum Status { SUCCESS, INSUFFICIENT_FUNDS, CONFLICT, CAPACITY }

    public record Account(long balance, long version) {
        public Account {
            if (balance < 0 || version < 0) {
                throw new IllegalArgumentException("account");
            }
        }
    }

    /**
     * A debit uses destination -1; a transfer stays within this owning Group.
     */
    public record Request(long id, int source, int destination, long amount) implements Command<Result> {
        public Request {
            if (id < 1 || source < 0 || destination < -1 || source == destination || amount < 1) {
                throw new IllegalArgumentException("request");
            }
        }
    }

    public record Result(long id, Status status, long sourceBalance,
                         long destinationBalance, long entityVersion) {
        /**
         * Rejects an intent whose account state cannot be established for this Group.
         */
        static Result conflict(long id) {
            return new Result(id, Status.CONFLICT, -1, -1, -1);
        }
    }

    public record Change(int account, Account before, Account after) {}

    /**
     * Preserves the original intent and stable result, including business failures.
     */
    public record Fact(Request request, Result result) {
        public Fact {
            if (request.id() != result.id()) {
                throw new IllegalArgumentException("receipt identity mismatch");
            }
        }

        /**
         * Resolves a stale proposal against this committed receipt.
         *
         * <p>A newly proposed operation must match the full intent. An exact retry
         * already present in the immutable preparation base carries just its
         * original result. A capacity rejection has no fact and cannot inherit a
         * different operation's success merely because the IDs match.
         */
        Result reconcile(Result candidate, Fact proposed) {
            boolean matches = proposed == null
                    ? result.equals(candidate)
                    : request.equals(proposed.request());
            if (!matches || candidate.status() == Status.CONFLICT || candidate.status() == Status.CAPACITY) {
                return Result.conflict(candidate.id());
            }
            return result;
        }
    }

    /**
     * Matched command-replication workload: every replica computes this batch at apply.
     */
    public record Commands(List<Request> requests) implements Command<List<Result>> {
        public Commands {
            requests = List.copyOf(requests);
            if (requests.isEmpty() || requests.size() > 32) {
                throw new IllegalArgumentException("command batch bound");
            }
        }
    }

    /**
     * Durable outbox intent, queryable only after committed apply.
     */
    public record Event(long requestId, int source, int destination, long amount) {}

    public record Batch(long baseRevision, long resultRevision, List<Change> changes,
                        List<Result> results, List<Fact> facts, List<Event> events)
            implements Command<List<Result>> {
        public Batch {
            changes = List.copyOf(changes);
            results = List.copyOf(results);
            facts = List.copyOf(facts);
            events = List.copyOf(events);
            if (results.isEmpty() || results.size() > 32 || changes.size() > 64
                    || facts.size() > 32 || events.size() > 32) {
                throw new IllegalArgumentException("batch bounds");
            }
        }
    }

    /**
     * One atomic visibility boundary for accounts, idempotency and outbox facts.
     */
    public record State(long revision, Map<Integer, Account> accounts,
                        Map<Long, Fact> receipts, List<Event> outbox) {
        public State {
            accounts = Map.copyOf(accounts);
            receipts = receipts instanceof ReceiptHistory ? receipts : Map.copyOf(receipts);
            outbox = outbox instanceof OutboxHistory ? outbox : List.copyOf(outbox);
            if (revision < 0 || accounts.size() > 1024 || receipts.size() > MAX_RECEIPTS
                    || outbox.size() > MAX_RECEIPTS) {
                throw new IllegalArgumentException("state bounds");
            }
        }

        public static State initial(long balance) {
            return new State(0, Map.of(0, new Account(balance, 0), 1, new Account(balance, 0)),
                    Map.of(), List.of());
        }
    }
}
