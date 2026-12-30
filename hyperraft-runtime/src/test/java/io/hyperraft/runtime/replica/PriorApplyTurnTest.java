package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.replica.PriorApplyTurn.Demand;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.runtime.state.ApplyView;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * CW09 and CW10. Explicit dispatcher times avoid relying on OS scheduling.
 */
final class PriorApplyTurnTest {
    private ApplyView state = view(65, 33, 1, true, ApplyStatus.RUNNING);
    private final PriorApplyTurn turn = new PriorApplyTurn(true, Duration.ofMillis(80), () -> state);

    private static ApplyView view(long tail, long commit, long applied, boolean pending, ApplyStatus status) {
        return new ApplyView(new GroupId("group"), tail, commit, applied, status, 0, null, pending, 1);
    }

    private void publish() {
        turn.published(3, 33, 65, 32, 1_000, 2_000, true);
    }

    @Test
    void noTurnWithoutAFullIndependentCommittedPrefix() {
        assertFalse(turn.begin(3, 65, 2001, Demand.EMPTY));
        turn.published(3, 33, 65, 31, 1000, 2000, true);
        assertFalse(turn.begin(3, 65, 2001, Demand.EMPTY));
        turn.published(3, 33, 65, 32, 1000, 2000, false);
        assertFalse(turn.begin(3, 65, 2001, Demand.EMPTY));
        publish();
        assertFalse(turn.begin(3, 64, 2001, Demand.EMPTY));
        assertFalse(turn.begin(3, 65, 2002, Demand.EMPTY));
        publish();
        state = view(65, 33, 1, false, ApplyStatus.RUNNING);
        assertFalse(turn.begin(3, 65, 2001, Demand.EMPTY));
    }

    @Test
    void duplicateDecisionsCannotExtendTheOriginalDeadline() {
        publish();
        assertTrue(turn.begin(3, 65, 2900, Demand.EMPTY));
        assertFalse(turn.begin(3, 65, 2901, Demand.EMPTY));
        assertTrue(turn.keepWaiting(3, 2999, Demand.EMPTY));
        assertFalse(turn.keepWaiting(3, 3000, Demand.EMPTY));
        assertFalse(turn.pending());
        assertFalse(turn.begin(3, 65, 3001, Demand.EMPTY));
    }

    @Test
    void watchdogIsLimitedByHeartbeatAndTwoMillisecondsEvenAcrossClockWrap() {
        var shortHeartbeat = new PriorApplyTurn(true, Duration.ofMillis(8), () -> state);
        long start = Long.MAX_VALUE - 100;
        for (var policy : new PriorApplyTurn[] {turn, shortHeartbeat}) {
            long limit = policy == turn ? 2_000_000 : 1_000_000;
            policy.published(3, 33, 65, 32, start - 9_000_000, start, true);
            assertTrue(policy.begin(3, 65, start + 1, Demand.EMPTY));
            assertTrue(policy.keepWaiting(3, start + limit - 1, Demand.EMPTY));
            assertFalse(policy.keepWaiting(3, start + limit, Demand.EMPTY));
        }
    }

    @Test
    void competitorsAndNewEpochsEndTheTurnAndStopForgetsBothStates() {
        publish();
        assertTrue(turn.begin(3, 65, 2100, Demand.EMPTY));
        assertFalse(turn.keepWaiting(3, 2101, Demand.DISPATCH));
        publish();
        assertTrue(turn.begin(3, 65, 2100, Demand.EMPTY));
        assertFalse(turn.keepWaiting(4, 2101, Demand.EMPTY));
        publish();
        assertFalse(turn.begin(4, 65, 2100, Demand.EMPTY));
        publish();
        turn.reset();
        assertFalse(turn.begin(3, 65, 2100, Demand.EMPTY));
        publish();
        assertTrue(turn.begin(3, 65, 2100, Demand.EMPTY));
        turn.reset();
        assertFalse(turn.pending());
    }

    @ParameterizedTest
    @EnumSource(ApplyStatus.class)
    void finishedOrInterruptedStateWorkNeverRetainsTheTurn(ApplyStatus status) {
        publish();
        assertTrue(turn.begin(3, 65, 2100, Demand.EMPTY));
        state = view(65, 33, status == ApplyStatus.RUNNING ? 33 : 1, true, status);
        assertFalse(turn.keepWaiting(3, 2101, Demand.EMPTY));
        assertFalse(turn.pending());
    }

    @Test
    void changedTailOrPrefixDiscardsTheHint() {
        publish();
        assertTrue(turn.begin(3, 65, 2100, Demand.EMPTY));
        state = view(66, 33, 1, true, ApplyStatus.RUNNING);
        assertFalse(turn.keepWaiting(3, 2101, Demand.EMPTY));
        publish();
        state = view(65, 34, 1, true, ApplyStatus.RUNNING);
        assertFalse(turn.begin(3, 65, 2100, Demand.EMPTY));
    }

    @Test
    void partialDemandCannotExtendTheIndependentApplyOrTheOriginalDeadline() {
        publish();
        assertTrue(turn.begin(3, 65, 2100, Demand.EMPTY));
        assertTrue(turn.keepWaiting(3, 2200, Demand.PARTIAL));
        state = view(65, 33, 33, false, ApplyStatus.RUNNING);
        assertFalse(turn.keepWaiting(3, 2201, Demand.PARTIAL));
        assertFalse(turn.pending());
        state = view(65, 33, 1, true, ApplyStatus.RUNNING);
        publish();
        assertTrue(turn.begin(3, 65, 2100, Demand.PARTIAL));
        assertTrue(turn.keepWaiting(3, 2999, Demand.PARTIAL));
        assertFalse(turn.keepWaiting(3, 3000, Demand.PARTIAL));
        assertFalse(turn.begin(3, 65, 3001, Demand.PARTIAL));
    }

    @Test
    void completedApplyNeverRetainsTheTurnAndPriorityEndsAnActiveTurn() {
        publish();
        assertTrue(turn.begin(3, 65, 2100, Demand.PARTIAL));
        assertFalse(turn.keepWaiting(3, 2101, Demand.DISPATCH));
        assertFalse(turn.begin(3, 65, 2102, Demand.PARTIAL));
        state = view(65, 33, 33, false, ApplyStatus.RUNNING);
        for (var demand : Demand.values()) {
            publish();
            assertFalse(turn.begin(3, 65, 2100, demand));
            assertFalse(turn.pending());
        }
    }

    @Test
    void partialNeverOverridesStaleEvidenceOrAnUnhealthyState() {
        for (var invalid : new ApplyView[] {
                view(65, 34, 33, true, ApplyStatus.RUNNING),
                view(66, 33, 33, false, ApplyStatus.RUNNING),
                view(65, 33, 1, false, ApplyStatus.RUNNING),
                view(65, 33, 33, false, ApplyStatus.APPLY_FAILED)}) {
            publish();
            state = invalid;
            assertFalse(turn.begin(3, 65, 2100, Demand.PARTIAL));
        }
        state = view(65, 33, 33, false, ApplyStatus.RUNNING);
        publish();
        assertFalse(turn.begin(4, 65, 2100, Demand.PARTIAL));
        publish();
        assertFalse(turn.begin(3, 64, 2100, Demand.PARTIAL));
    }

    @Test
    void completedIndependentPrefixCanYieldOnlyToFreshMeasuredArrivals() {
        state = view(65, 33, 33, false, ApplyStatus.RUNNING);
        for (var sample : java.util.List.of(
                PriorApplyTurn.ArrivalSpan.measure(1999, 2010, 2, 32),
                PriorApplyTurn.ArrivalSpan.measure(2010, 2010, 2, 32),
                PriorApplyTurn.ArrivalSpan.measure(2010, 2011, 2, 32),
                PriorApplyTurn.ArrivalSpan.measure(2010, 2060, 2, 32))) {
            publish();
            assertFalse(turn.begin(3, 65, 2100, sample));
        }
        publish();
        var fast = PriorApplyTurn.ArrivalSpan.measure(2010, 2020, 2, 32);
        assertTrue(turn.begin(3, 65, 2100, fast));
        assertTrue(turn.keepWaiting(3, 2319, fast));
        assertFalse(turn.keepWaiting(3, 2320, fast));
        assertFalse(turn.begin(3, 65, 2321, fast));
    }

    @Test
    void slowerArrivalsControlAndTermChangesCannotExtendAReleasedBatch() {
        var initial = PriorApplyTurn.ArrivalSpan.measure(2010, 2020, 2, 32);
        for (var next : java.util.List.of(Demand.DISPATCH, Demand.EMPTY,
                PriorApplyTurn.ArrivalSpan.measure(2010, 2050, 3, 32))) {
            publish();
            state = view(65, 33, 1, true, ApplyStatus.RUNNING);
            assertTrue(turn.begin(3, 65, 2100, Demand.EMPTY));
            state = view(65, 33, 33, false, ApplyStatus.RUNNING);
            assertTrue(turn.keepWaiting(3, 2110, initial));
            assertFalse(turn.keepWaiting(3, 2120, next));
        }
        publish();
        assertTrue(turn.begin(3, 65, 2100, initial));
        assertFalse(turn.keepWaiting(4, 2110, initial));
        publish();
        state = view(65, 33, 33, false, ApplyStatus.APPLY_FAILED);
        assertFalse(turn.begin(3, 65, 2100, initial));
    }

    @Test
    void projectionAndReleaseMayBothCrossMonotonicClockWrap() {
        long start = Long.MAX_VALUE - 17;
        turn.published(3, 33, 65, 32, start - 1000, start, true);
        state = view(65, 33, 33, false, ApplyStatus.RUNNING);
        var sample = PriorApplyTurn.ArrivalSpan.measure(start + 10, start + 20, 2, 32);
        assertTrue(turn.begin(3, 65, start + 30, sample));
        assertFalse(turn.keepWaiting(3, start + 320, sample));
    }
}
