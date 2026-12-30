package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.runtime.state.ApplyView;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * Dispatcher-owned arbitration between a durable prefix and a successor.
 *
 * <p>Only one successful data publication can arm a turn. The recorded
 * prefix describes already forced work. No request, vote, pending callback
 * or credit is stored here. The owner must requalify from live replication
 * state on exit. An empty inbox alone never justifies a scheduling delay.
 */
final class PriorApplyTurn {
    /**
     * An observation carries no payload or right to commit. Only measured
     * progress has a forecast, and only the dispatcher can use it.
     */
    sealed interface Sample permits Demand, ArrivalSpan {
        Demand kind();
    }

    enum Demand implements Sample {
        EMPTY, PARTIAL, DISPATCH;

        @Override
        public Demand kind() {
            return this;
        }
    }

    /**
     * Use the partial builder's original timestamps. AppendSettings bounds
     * the projection to 31 intervals and long spans are discarded first.
     */
    record ArrivalSpan(long first, long projected) implements Sample {
        static Sample measure(long first, long last, int entries, int limit) {
            long elapsed = last - first;
            if (entries < 2 || entries >= limit || elapsed <= 0 || elapsed >= LIMIT) {
                return Demand.PARTIAL;
            }
            long duration = Math.ceilDiv(elapsed * (limit - 1), entries - 1);
            return new ArrivalSpan(first, first + duration);
        }

        @Override
        public Demand kind() {
            return Demand.PARTIAL;
        }
    }

    private static final long LIMIT = Duration.ofMillis(2).toNanos();
    private final long maximum;
    private final Supplier<ApplyView> state;
    private Release available;
    private Release active;

    PriorApplyTurn(boolean enabled, Duration heartbeat, Supplier<ApplyView> state) {
        maximum = enabled ? Math.min(LIMIT, heartbeat.toNanos() / 8) : 0;
        this.state = state;
    }

    boolean enabled() {
        return maximum > 0;
    }

    /**
     * Replace any earlier opportunity. A paired or partial publication
     * cannot supply evidence that one prior full batch can run independently.
     */
    void published(long term, long committed, long tail, long releasedEntries,
                   long submitted, long collected, boolean fullBatch) {
        available = null;
        long budget = Math.min(maximum, collected - submitted);
        if (fullBatch && budget > 0 && committed > 0 && tail > committed
                && releasedEntries >= tail - committed) {
            available = new Release(term, committed, tail, collected, collected + budget);
        }
    }

    /**
     * Consume the opportunity once. A duplicate decision never renews it.
     */
    boolean begin(long term, long candidate, long now, Sample demand) {
        var release = available;
        available = null;
        if (release == null || candidate != release.tail() || active != null) {
            return false;
        }
        active = remaining(release, term, now, demand);
        return pending();
    }

    boolean pending() {
        return active != null;
    }

    /**
     * Recheck the original publication and absolute deadline on each pass.
     * After Apply, only a fresh, still achievable seal can shorten the turn.
     * Expiry never authorizes a write.
     */
    boolean keepWaiting(long term, long now, Sample demand) {
        if (active != null) {
            active = remaining(active, term, now, demand);
        }
        return pending();
    }

    private Release remaining(Release release, long term, long now, Sample demand) {
        if (demand == Demand.DISPATCH || release.term() != term || now - release.deadline() >= 0) {
            return null;
        }
        var view = state.get();
        if (view.status() != ApplyStatus.RUNNING || view.commitIndex() != release.committed()
                || view.lastLogIndex() != release.tail()) {
            return null;
        }
        if (view.appliedIndex() < release.committed()) {
            return view.pendingApply() ? release : null;
        }
        if (view.appliedIndex() != release.committed() || !(demand instanceof ArrivalSpan arrivals)) {
            return null;
        }
        return release.untilSeal(arrivals, now);
    }

    void reset() {
        available = null;
        active = null;
    }

    private record Release(long term, long committed, long tail, long collected, long deadline) {
        /**
         * Once shortened, even slower subsequent arrivals cannot move the
         * cut-off out. A missed estimate immediately frees the WAL lane.
         */
        Release untilSeal(ArrivalSpan arrivals, long now) {
            long seal = arrivals.projected();
            if (arrivals.first() - collected < 0 || seal - now <= 0 || seal - deadline > 0) {
                return null;
            }
            return seal == deadline ? this : new Release(term, committed, tail, collected, seal);
        }
    }
}
