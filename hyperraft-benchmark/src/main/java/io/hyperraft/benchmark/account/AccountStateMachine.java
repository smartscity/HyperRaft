package io.hyperraft.benchmark.account;

import static io.hyperraft.benchmark.account.AccountModel.*;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.precompute.Precomputation;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Applies account results atomically; normal commands remain a separate strategy.
 *
 * <p>Only the State owner replaces the immutable state reference. Preparation
 * reads a captured value and never changes it. Capture includes receipts and
 * outbox with the same accounts; Runtime pairs that image with appliedIndex.
 */
public final class AccountStateMachine implements SnapshotStateMachine,
        Precomputation<Request, State, Result> {
    private final String diagnosticNode;
    private volatile State state;
    private final AtomicLong preparedRequests = new AtomicLong();
    private long commandCalculations;

    public AccountStateMachine(long balance) {
        this(balance, "");
    }

    public AccountStateMachine(long balance, String diagnosticNode) {
        this.diagnosticNode = diagnosticNode;
        state = State.initial(balance);
    }

    @Override
    public State snapshot() {
        return state;
    }

    @Override
    public Command<List<Result>> prepare(State snapshot, List<Request> requests) {
        preparedRequests.addAndGet(requests.size());
        return AccountComputation.prepare(snapshot, requests);
    }

    @Override
    public int requestBytes(Request request) {
        return 24;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> R apply(Command<R> command) {
        if (command instanceof Request request) {
            commandCalculations++;
            return (R) applyRequest(request);
        }
        if (command instanceof Batch batch) {
            return (R) install(batch);
        }
        if (command instanceof Commands commands) {
            commandCalculations += commands.requests().size();
            return (R) install(AccountComputation.prepare(state, commands.requests()));
        }
        throw new IllegalArgumentException("account command");
    }

    /**
     * Measures calculation and immutable-state installation at contiguous boundaries.
     */
    private Result applyRequest(Request request) {
        if (!io.hyperraft.benchmark.diagnostics.AccountStageTrace.enabled()) {
            return install(AccountComputation.prepare(state, List.of(request))).getFirst();
        }
        long start = System.nanoTime();
        Batch batch = AccountComputation.prepare(state, List.of(request));
        long prepared = System.nanoTime();
        Result result = install(batch).getFirst();
        long installed = System.nanoTime();
        io.hyperraft.benchmark.diagnostics.AccountStageTrace.emit("COMPUTE", diagnosticNode,
                request.id(), 0, 0, start, prepared);
        io.hyperraft.benchmark.diagnostics.AccountStageTrace.emit("INSTALL", diagnosticNode,
                request.id(), 0, 0, prepared, installed);
        return result;
    }

    private List<Result> install(Batch batch) {
        State before = state;
        if (batch.baseRevision() != before.revision()) {
            return batch.results().stream().map(result -> {
                Fact known = before.receipts().get(result.id());
                Fact proposed = batch.facts().stream().filter(fact -> fact.request().id() == result.id())
                        .findFirst().orElse(null);
                if (known == null || result.status() == Status.CONFLICT
                        || proposed != null && !known.request().equals(proposed.request())) {
                    return new Result(result.id(), Status.CONFLICT, -1, -1, -1);
                }
                return known.result();
            }).toList();
        }
        if (batch.resultRevision() != before.revision() + (batch.facts().isEmpty() ? 0 : 1)) {
            throw new IllegalStateException("result revision mismatch");
        }
        var accounts = new HashMap<>(before.accounts());
        for (Change change : batch.changes()) {
            if (!change.before().equals(accounts.get(change.account()))
                    || change.after().version() <= change.before().version()) {
                throw new IllegalStateException("entity version mismatch");
            }
            accounts.put(change.account(), change.after());
        }
        var receipts = new HashMap<>(before.receipts());
        for (Fact fact : batch.facts()) {
            if (receipts.putIfAbsent(fact.request().id(), fact) != null) {
                throw new IllegalStateException("duplicate fact in result batch");
            }
        }
        var events = new ArrayList<>(before.outbox());
        events.addAll(batch.events());
        State after = new State(batch.resultRevision(), accounts, receipts, events);
        state = after;
        return batch.results();
    }

    public record Receipt(long requestId) implements Query<Result> {}

    @Override
    @SuppressWarnings("unchecked")
    public <R> R query(Query<R> query) {
        if (query instanceof Receipt receipt) {
            Fact fact = state.receipts().get(receipt.requestId());
            return (R) (fact == null ? null : fact.result());
        }
        throw new IllegalArgumentException("account query");
    }

    public long preparedRequests() {
        return preparedRequests.get();
    }

    public long commandCalculations() {
        return commandCalculations;
    }

    private record Image(State state) implements SnapshotImage {
        @Override
        public void writeTo(java.io.OutputStream output) throws IOException {
            AccountCodec.writeState(output, state);
        }
    }

    @Override
    public SnapshotImage capture() {
        return new Image(state);
    }

    @Override
    public SnapshotImage readSnapshot(InputStream source) throws IOException {
        return new Image(AccountCodec.readState(source));
    }

    @Override
    public void restore(SnapshotImage image) {
        state = ((Image) image).state();
    }
}
