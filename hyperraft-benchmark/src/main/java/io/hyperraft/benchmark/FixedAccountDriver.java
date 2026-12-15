package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountLoadTarget;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.core.identity.GroupId;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongSupplier;

/**
 * Drives finite account intentions with bounded caller-owned admission.
 *
 * <p>Every intention survives in raw evidence, including driver drops and failed
 * issued work. Business IDs advance only on issue. Completion callbacks capture
 * terminal timestamps; the driver alone owns pending membership and raw rows.
 * No retries, executor or unbounded live queue are created.
 */
final class FixedAccountDriver {
    static final int MAX_INFLIGHT = 256;

    record Row(long intent, String group, long request, long scheduledNanos,
               long issuedNanos, long completedNanos, String outcome, String failure) {}
    record ResultSet(long elapsedNanos, int pendingHighWater, List<Row> rows,
                     Map<String, Long> issuedPerGroup) {
        Map<String, Object> evidence() {
            // The legacy record serializer maps -1 to UNKNOWN. Here -1 is an
            // intentional unissued timestamp and must remain a numeric sentinel.
            var raw = rows.stream().map(row -> Map.of(
                    "intent", (Object) row.intent(), "group", row.group(), "request", row.request(),
                    "scheduledNanos", row.scheduledNanos(), "issuedNanos", row.issuedNanos(),
                    "completedNanos", row.completedNanos(), "outcome", row.outcome(), "failure", row.failure())).toList();
            return Map.of("elapsedNanos", elapsedNanos, "pendingHighWater", pendingHighWater,
                    "rows", raw, "issuedPerGroup", issuedPerGroup);
        }

        boolean valid() {
            return rows.stream().allMatch(row -> row.outcome().equals("SUCCESS")
                    || row.outcome().equals("DRIVER_DROP"));
        }
    }
    private record Terminal(long completed, Result result, Throwable failure) {
        /**
         * Checks the same issued transfer contract as every committed receipt.
         * The completion timestamp is captured before examining any result.
         */
        boolean succeeded(long requestId) {
            return failure == null && MatrixAccountFleet.matchesTransfer(requestId, result);
        }

        String failureDescription() {
            return failure == null ? "unexpected transfer result " + result : failure.toString();
        }
    }
    private record Pending(long intent, GroupId group, Request request, long scheduled,
                           long issued, CompletableFuture<Terminal> terminal) {}

    private final LongSupplier clock;
    private final Runnable idle;

    FixedAccountDriver() {
        this(System::nanoTime, () -> LockSupport.parkNanos(50_000));
    }

    FixedAccountDriver(LongSupplier clock, Runnable idle) {
        this.clock = clock;
        this.idle = idle;
    }

    ResultSet drive(AccountLoadTarget target, int perGroup, long firstId, int limit, int rate) {
        if (target.groups().isEmpty() || target.groups().size() > 4 || perGroup < 1
                || perGroup > 8192 || firstId < 1 || firstId + perGroup > 65536
                || limit < 1 || limit > MAX_INFLIGHT || rate < 0 || rate > 5000) {
            throw new IllegalArgumentException("fixed driver bounds");
        }
        var groups = List.copyOf(target.groups());
        int total = Math.multiplyExact(perGroup, groups.size());
        var issued = new LinkedHashMap<String, Long>();
        groups.forEach(group -> issued.put(group.value(), 0L));
        var rows = new ArrayList<Row>(total);
        var pending = new ArrayList<Pending>(limit);
        long start = clock.getAsLong();
        long deadline = start + Duration.ofSeconds(90).toNanos();
        int next = 0;
        int highWater = 0;
        while (next < total || !pending.isEmpty()) {
            if (!poll(target, pending)) {
                deadline = Math.min(deadline, clock.getAsLong());
            }
            int before = pending.size();
            var iterator = pending.iterator();
            while (iterator.hasNext()) {
                var write = iterator.next();
                if (write.terminal().isDone()) {
                    var terminal = write.terminal().join();
                    boolean success = terminal.succeeded(write.request().id());
                    if (success && io.hyperraft.benchmark.diagnostics.AccountStageTrace.enabled()) {
                        io.hyperraft.benchmark.diagnostics.AccountStageTrace.emit("REQUEST", "",
                                write.request().id(), 0, 0, write.issued(), terminal.completed());
                    }
                    rows.add(new Row(write.intent(), write.group().value(), write.request().id(),
                            write.scheduled() - start, write.issued() - start, terminal.completed() - start,
                            success ? "SUCCESS" : "FAILED", success ? "" : terminal.failureDescription()));
                    iterator.remove();
                }
            }
            // Callbacks can complete after the target poll. Reclaim those
            // credits on both engines before a refill can exceed lane capacity.
            if (next < total && pending.size() < before && before + limit - pending.size() > MAX_INFLIGHT
                    && !poll(target, pending)) {
                deadline = Math.min(deadline, clock.getAsLong());
                continue;
            }
            long now = clock.getAsLong();
            if (now >= deadline) {
                for (var write : pending) {
                    rows.add(new Row(write.intent(), write.group().value(), write.request().id(),
                            write.scheduled() - start, write.issued() - start, now - start,
                            "TIMEOUT", "driver deadline; outcome unknown"));
                }
                pending.clear();
                while (next < total) {
                    var group = groups.get(next % groups.size());
                    long scheduled = rate == 0 ? now : start + next * 1_000_000_000L / rate;
                    rows.add(new Row(next++, group.value(), 0, scheduled - start, -1, now - start,
                            "NOT_ISSUED", "driver deadline"));
                }
                break;
            }
            while (next < total) {
                now = clock.getAsLong();
                long scheduled = rate == 0 ? now : start + next * 1_000_000_000L / rate;
                if (now < scheduled || (rate == 0 && pending.size() >= limit)) {
                    break;
                }
                var group = groups.get(next % groups.size());
                long intent = next++;
                if (pending.size() >= limit) {
                    rows.add(new Row(intent, group.value(), 0, scheduled - start, -1, now - start,
                            "DRIVER_DROP", "bounded driver pending full"));
                    continue;
                }
                long id = firstId + issued.get(group.value());
                issued.compute(group.value(), (key, value) -> value + 1);
                int source = (int) (id % 2);
                var request = new Request(id, source, 1 - source, 1);
                var terminal = new CompletableFuture<Terminal>();
                pending.add(new Pending(intent, group, request, scheduled, now, terminal));
                highWater = Math.max(highWater, pending.size());
                try {
                    target.submit(group, request, Duration.ofSeconds(30)).whenComplete((value, failure) ->
                            terminal.complete(new Terminal(clock.getAsLong(), value, failure)));
                } catch (RuntimeException failure) {
                    terminal.complete(new Terminal(clock.getAsLong(), null, failure));
                }
            }
            if (!pending.isEmpty() || next < total) {
                idle.run();
            }
        }
        rows.sort(java.util.Comparator.comparingLong(Row::intent));
        return new ResultSet(clock.getAsLong() - start, highWater, List.copyOf(rows), Map.copyOf(issued));
    }

    /**
     * A broken target settles all outstanding driver rows explicitly.
     */
    private boolean poll(AccountLoadTarget target, List<Pending> pending) {
        try {
            target.poll();
            return true;
        } catch (RuntimeException failure) {
            for (var write : pending) {
                write.terminal().complete(new Terminal(clock.getAsLong(), null, failure));
            }
            return false;
        }
    }
}
