package io.hyperraft.runtime.replica;

import java.time.Duration;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Dispatcher-owned scheduling of the next publication. A completed pair may
 * retain one partial quorum opportunity until the second flight resolves.
 *
 * <p>Only the election and replication owners decide eligibility. This policy
 * never supplies an index to storage or retains requests. The ordinary ACK
 * budget applies before a quorum. The shorter pair deadline applies once the
 * first half qualifies. The two waits cannot renew one another.
 */
final class PublicationSchedule {
    private static final long LIMIT = Duration.ofMillis(8).toNanos();

    @Getter(AccessLevel.PACKAGE)
    @Accessors(fluent = true)
    private final PriorApplyTurn priorApply;
    private final PublicationCredit credit;
    private final long maximum;
    private Pair pair;

    PublicationSchedule(PublicationCredit credit, PriorApplyTurn priorApply, Duration heartbeat) {
        this.credit = credit;
        this.priorApply = priorApply;
        maximum = Math.min(LIMIT, heartbeat.toNanos() / 8);
    }

    /**
     * The deadline is measured from successful local collection. A slow or
     * duplicated response cannot buy an additional interval.
     */
    void collected(LeaderPublication batch, long submitted, long now) {
        priorApply.reset();
        pair = null;
        if (maximum > 0 && batch.second() != null && batch.third() == null) {
            var first = batch.first().entries().getLast();
            var last = batch.entries().getLast();
            long budget = Math.min(maximum, now - submitted);
            if (budget > 0 && first.term() == last.term()) {
                pair = new Pair(last.term(), first.index(), last.index(), now + budget, Phase.OFFERED);
            }
        }
    }

    /**
     * Only the exact split of a durable pair is interesting. Any different
     * candidate retires the opportunity, including an earlier partial prefix.
     */
    boolean split(long term, long candidate, long tail, long now) {
        return pair != null && pair.term() == term && pair.split() == candidate
                && pair.tail() == tail && now - pair.deadline() < 0;
    }

    void defer() {
        pair = pair.deferred();
        credit.release();
    }

    boolean tracksPair() {
        return pair != null;
    }

    boolean deferred() {
        return pair != null && pair.phase() == Phase.DEFERRED;
    }

    boolean waiting(long term, long now) {
        return deferred() ? pair.term() == term && now - pair.deadline() < 0 : credit.occupied(now);
    }

    /**
     * Preserve the two peer slots for a contiguous successor while a pair
     * is outstanding. Singles keep their normal early offer.
     */
    boolean mayOfferSingle(long now) {
        return pair == null && credit.occupied(now);
    }

    void acquire(long now) {
        if (!deferred()) {
            credit.acquire(now);
        }
    }

    void qualified(long candidate, long now) {
        credit.qualified(candidate, now);
    }

    /**
     * Return only whether quorum must be recomputed, never a saved decision.
     */
    boolean release() {
        boolean recheck = deferred();
        pair = null;
        credit.release();
        return recheck;
    }

    private enum Phase {
        OFFERED,
        DEFERRED
    }

    private record Pair(long term, long split, long tail, long deadline, Phase phase) {
        Pair deferred() {
            return phase == Phase.DEFERRED ? this : new Pair(term, split, tail, deadline, Phase.DEFERRED);
        }
    }
}
