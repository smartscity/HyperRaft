package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.log.LogEntry;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Exercises split publication decisions with explicit dispatcher timestamps.
 */
final class PublicationScheduleTest {
    private static final Duration HEARTBEAT = Duration.ofMillis(80);
    private final PublicationCredit credit = new PublicationCredit(HEARTBEAT);
    private final PriorApplyTurn prior = new PriorApplyTurn(true, HEARTBEAT, () -> null);
    private final PublicationSchedule schedule = new PublicationSchedule(credit, prior, HEARTBEAT);

    private LeaderAppendBatch batch(long start) {
        var entries = java.util.stream.LongStream.range(start, start + 32)
                .mapToObj(index -> new LogEntry(index, 3, new byte[]{1})).toList();
        return new LeaderAppendBatch(List.of(), entries, () -> {});
    }

    private LeaderPublication pair() {
        return LeaderPublication.pair(batch(2), batch(34));
    }

    @Test
    void onlyExactTermSplitAndTailAreEligible() {
        schedule.collected(pair(), 700, 1000);
        assertTrue(schedule.split(3, 33, 65, 1001));
        assertFalse(schedule.split(2, 33, 65, 1001));
        assertFalse(schedule.split(3, 33, 66, 1001));
        assertFalse(schedule.split(3, 32, 65, 1001));
        assertFalse(schedule.split(3, 34, 65, 1001));
        assertFalse(schedule.split(3, 65, 65, 1001));
        assertFalse(schedule.split(3, 33, 65, 1300));
        assertFalse(schedule.release());
    }

    @Test
    void duplicatesCannotExtendOrRestartTheDeadline() {
        schedule.collected(pair(), 700, 1000);
        schedule.acquire(1000);
        assertFalse(schedule.mayOfferSingle(1010));
        schedule.qualified(33, 1020);
        schedule.defer();
        schedule.acquire(1050);
        assertTrue(schedule.waiting(3, 1060));
        assertFalse(schedule.waiting(4, 1060));
        schedule.qualified(33, 1090);
        schedule.defer();
        assertTrue(schedule.waiting(3, 1299));
        assertFalse(schedule.waiting(3, 1300));
        assertTrue(schedule.release());
        assertFalse(schedule.waiting(3, 1301));
        assertFalse(schedule.release());
        assertFalse(schedule.split(3, 33, 65, 1100));
    }

    @Test
    void boundedByHeartbeatAndAbsoluteLimitAcrossClockWrap() {
        long now = Long.MAX_VALUE - 500;
        for (int ms : List.of(8, 80)) {
            long limit = Math.min(8_000_000, ms * 125_000);
            var policy = new PublicationSchedule(credit, prior, Duration.ofMillis(ms));
            policy.collected(pair(), now - 90_000_000, now);
            assertTrue(policy.split(3, 33, 65, now));
            policy.defer();
            assertTrue(policy.waiting(3, now + limit - 1));
            assertFalse(policy.waiting(3, now + limit));
            assertTrue(policy.release());
        }
    }

    @Test
    void disabledSingleAndZeroDurationKeepOriginalPacing() {
        var disabled = new PublicationSchedule(credit, prior, Duration.ZERO);
        disabled.collected(pair(), 10, 20);
        assertFalse(disabled.tracksPair());
        schedule.collected(pair(), 20, 20);
        assertFalse(schedule.tracksPair());
        schedule.collected(LeaderPublication.single(batch(2)), 20, 30);
        assertFalse(schedule.tracksPair());
        schedule.acquire(30);
        assertTrue(schedule.mayOfferSingle(31));
        assertFalse(schedule.release());
        assertEquals(prior, schedule.priorApply());
    }
}
