package io.hyperraft.integration;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Checks bounded client histories against an independent sequential counter.
 *
 * <p>No Raft index, replica state or implementation result is used as an oracle.
 * Successful operations must respect invocation/response order. An unknown
 * write may be absent or take effect once after invocation, including after its
 * timeout response. Histories over 24 operations are explicitly rejected.
 */
final class CounterHistory {
    record Operation(long invoked, long completed, boolean write, long amount, Long result) {
        boolean unknown() {
            return result == null;
        }
    }

    private record SearchState(long placed, long value) { }

    private final AtomicLong clock = new AtomicLong();
    private final List<Operation> operations = new ArrayList<>();

    long invoke() {
        return clock.incrementAndGet();
    }

    synchronized void complete(long invoked, boolean write, long amount, Long result) {
        operations.add(new Operation(invoked, clock.incrementAndGet(), write, amount, result));
    }

    synchronized List<Operation> operations() {
        return List.copyOf(operations);
    }

    boolean linearizable() {
        return linearizable(operations());
    }

    static boolean linearizable(List<Operation> history) {
        if (history.size() > 24) {
            throw new IllegalArgumentException("history exceeds exhaustive checker bound");
        }
        long[] predecessors = new long[history.size()];
        for (int i = 0; i < history.size(); i++) {
            Operation operation = history.get(i);
            if (operation.completed() <= operation.invoked()
                    || (operation.unknown() && !operation.write())) {
                throw new IllegalArgumentException("invalid operation interval or outcome");
            }
            for (int j = 0; j < history.size(); j++) {
                Operation before = history.get(j);
                if (!before.unknown() && before.completed() < operation.invoked()) {
                    predecessors[i] |= 1L << j;
                }
            }
        }
        return search(history, predecessors, 0, 0, new HashSet<>());
    }

    private static boolean search(List<Operation> history, long[] predecessors,
                                  long placed, long value, Set<SearchState> rejected) {
        if (placed == (1L << history.size()) - 1) {
            return true;
        }
        SearchState state = new SearchState(placed, value);
        if (rejected.contains(state)) {
            return false;
        }
        for (int i = 0; i < history.size(); i++) {
            long bit = 1L << i;
            if ((placed & bit) != 0 || (predecessors[i] & ~placed) != 0) {
                continue;
            }
            Operation operation = history.get(i);
            long after = operation.write() ? value + operation.amount() : value;
            if ((operation.unknown() || operation.result() == after)
                    && search(history, predecessors, placed | bit, after, rejected)) {
                return true;
            }
            if (operation.unknown()
                    && search(history, predecessors, placed | bit, value, rejected)) {
                return true;
            }
        }
        rejected.add(state);
        return false;
    }
}
