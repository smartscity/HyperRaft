package io.hyperraft.benchmark;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

/**
 * Requires a stable empty-business replica baseline before the first write.
 *
 * <p>The benchmark lifecycle caller owns bounded polling. Facts come from native
 * read-only views; this gate neither mutates protocol state nor disables heartbeats.
 */
final class SingleWriteReadiness {
    record Replica(String node, String leader, boolean isLeader, long lastIndex,
                   long committedIndex, long appliedIndex, boolean healthy) {
    }

    record Snapshot(long leaderTerm, List<Replica> replicas) {
        Snapshot {
            replicas = List.copyOf(replicas);
        }

        boolean converged() {
            if (leaderTerm <= 0 || replicas.size() != 3
                    || replicas.stream().filter(Replica::isLeader).count() != 1) {
                return false;
            }
            Replica leader = replicas.stream().filter(Replica::isLeader).findFirst().orElseThrow();
            return replicas.stream().allMatch(replica -> replica.healthy()
                    && replica.leader().equals(leader.node())
                    && replica.lastIndex() >= 0
                    && replica.lastIndex() == leader.lastIndex()
                    && replica.committedIndex() == replica.lastIndex()
                    && replica.appliedIndex() == replica.lastIndex());
        }
    }

    record Baseline(long stableStartNanos, long readyNanos, int observations, Snapshot snapshot) {
    }

    private SingleWriteReadiness() {
    }

    /**
     * Fails instead of issuing if startup has not converged or business already ran.
     */
    static Baseline await(AccountComparisonTarget target, Duration timeout, Duration quiet) {
        if (timeout.isNegative() || timeout.isZero() || quiet.isNegative() || quiet.isZero()
                || quiet.compareTo(timeout) >= 0) {
            throw new IllegalArgumentException("single-write readiness bounds");
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        Snapshot previous = null;
        long stableStart = 0;
        int observations = 0;
        while (System.nanoTime() < deadline) {
            requireEmptyBusiness(target);
            Snapshot snapshot = target.readiness();
            long now = System.nanoTime();
            if (!snapshot.converged()) {
                previous = null;
                observations = 0;
            } else {
                if (!snapshot.equals(previous)) {
                    previous = snapshot;
                    stableStart = now;
                    observations = 0;
                }
                observations++;
                if (now - stableStart >= quiet.toNanos()) {
                    return new Baseline(stableStart, now, observations, snapshot);
                }
            }
            LockSupport.parkNanos(10_000_000);
        }
        throw new IllegalStateException("single-write startup did not become stable");
    }

    /**
     * Rejects any warmup, preloaded receipt or business computation on this fleet.
     */
    static void requireEmptyBusiness(AccountComparisonTarget target) {
        if (target.machines().size() != 3 || target.machines().stream().anyMatch(machine ->
                !machine.snapshot().receipts().isEmpty() || !machine.snapshot().outbox().isEmpty()
                        || machine.commandCalculations() != 0 || machine.preparedRequests() != 0)) {
            throw new IllegalStateException("single-write fleet already contains business work");
        }
    }

    /**
     * Waits outside the measured request for native Apply task finalization.
     *
     * <p>A business receipt can be visible before its task clears pendingApply.
     * Preserve the strict final convergence check rather than accepting that race.
     */
    static Snapshot awaitCompletion(Supplier<Snapshot> views, Snapshot before, Duration timeout) {
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("single-write completion timeout");
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            Snapshot after = views.get();
            if (after.leaderTerm() != before.leaderTerm()) {
                throw new IllegalStateException("single-write term changed during verification");
            }
            if (after.converged() && after.replicas().size() == before.replicas().size()
                    && after.replicas().stream().allMatch(current -> before.replicas().stream().anyMatch(
                            previous -> previous.node().equals(current.node())
                                    && previous.leader().equals(current.leader())
                                    && previous.isLeader() == current.isLeader()
                                    && previous.lastIndex() + 1 == current.lastIndex()))) {
                return after;
            }
            LockSupport.parkNanos(1_000_000);
        }
        throw new IllegalStateException("single-write native Apply finalization did not converge");
    }
}
