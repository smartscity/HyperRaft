package io.hyperraft.benchmark.account;

import static io.hyperraft.benchmark.account.AccountModel.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Computes an ordered batch over a COW overlay and emits merged changes plus facts.
 *
 * <p>Only changed entities are copied. Reads consult the overlay first, so a
 * second debit observes the first debit. The immutable base is never changed.
 */
public final class AccountComputation {
    private AccountComputation() {}

    /**
     * Initializes the account application's computation types without computing a
     * request or changing account state. Application construction owns this work.
     */
    static void initialize() {
        var lookup = java.lang.invoke.MethodHandles.lookup();
        try {
            for (Class<?> type : List.of(Request.class, Result.class, Status.class,
                    Change.class, Fact.class, Event.class, Batch.class)) {
                lookup.ensureInitialized(type);
            }
        } catch (IllegalAccessException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    public static Batch prepare(State base, List<Request> requests) {
        var overlay = new LinkedHashMap<Integer, Account>();
        var facts = new LinkedHashMap<Long, Fact>();
        var events = new ArrayList<Event>();
        var results = new ArrayList<Result>();
        for (Request request : requests) {
            Fact previous = facts.getOrDefault(request.id(), base.receipts().get(request.id()));
            if (previous != null) {
                results.add(previous.request().equals(request) ? previous.result()
                        : result(request, Status.CONFLICT, base, overlay));
                continue;
            }
            if (base.receipts().size() + facts.size() >= MAX_RECEIPTS) {
                results.add(result(request, Status.CAPACITY, base, overlay));
                continue;
            }
            Account source = overlay.getOrDefault(request.source(), base.accounts().get(request.source()));
            Account destination = request.destination() < 0 ? null
                    : overlay.getOrDefault(request.destination(), base.accounts().get(request.destination()));
            if (source == null || (request.destination() >= 0 && destination == null)) {
                throw new IllegalArgumentException("account outside this Group");
            }
            Status status = Status.INSUFFICIENT_FUNDS;
            if (source.balance() >= request.amount()) {
                overlay.put(request.source(), new Account(source.balance() - request.amount(),
                        Math.addExact(source.version(), 1)));
                if (destination != null) {
                    overlay.put(request.destination(), new Account(
                            Math.addExact(destination.balance(), request.amount()),
                            Math.addExact(destination.version(), 1)));
                }
                events.add(new Event(request.id(), request.source(), request.destination(), request.amount()));
                status = Status.SUCCESS;
            }
            Result result = result(request, status, base, overlay);
            results.add(result);
            facts.put(request.id(), new Fact(request, result));
        }
        List<Change> changes = overlay.entrySet().stream()
                .map(entry -> new Change(entry.getKey(), base.accounts().get(entry.getKey()), entry.getValue()))
                .toList();
        return new Batch(base.revision(), base.revision() + (facts.isEmpty() ? 0 : 1),
                changes, results, List.copyOf(facts.values()), events);
    }

    private static Result result(Request request, Status status, State base,
                                 java.util.Map<Integer, Account> overlay) {
        Account source = overlay.getOrDefault(request.source(), base.accounts().get(request.source()));
        Account destination = request.destination() < 0 ? null
                : overlay.getOrDefault(request.destination(), base.accounts().get(request.destination()));
        return new Result(request.id(), status, source.balance(),
                destination == null ? -1 : destination.balance(), source.version());
    }
}
