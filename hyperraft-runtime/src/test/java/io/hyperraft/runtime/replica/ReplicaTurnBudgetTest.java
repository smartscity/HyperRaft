package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/**
 * Verifies fair first opportunities and finite work after long owner pauses.
 */
class ReplicaTurnBudgetTest {
    @Test
    void expiredDeadlineStillAllowsEveryFirstRoundCategory() {
        var budget = new ReplicaTurnBudget();
        budget.begin(100);
        assertEquals(8, budget.completionLimit());
        assertFalse(budget.nextRound(250_101), "a pause must not start another round");
        assertEquals(0, budget.completionLimit(), "initial drain already reserved this round");
        assertEquals(8, budget.acknowledgementLimit(), "ACK must not starve behind the pause");
        assertTrue(budget.appendOpportunity(), "append must not starve behind ACK work");
        assertFalse(budget.appendOpportunity());
        assertEquals(0, budget.acknowledgementLimit());
    }

    @Test
    void aTurnCannotExceedExistingCategoryLimits() {
        var budget = new ReplicaTurnBudget();
        budget.begin(100);
        int completions = 0;
        int acknowledgements = 0;
        int appends = 0;
        do {
            completions += budget.completionLimit();
            acknowledgements += budget.acknowledgementLimit();
            if (budget.appendOpportunity()) {
                appends++;
            }
            assertEquals(0, budget.completionLimit());
            assertEquals(0, budget.acknowledgementLimit());
            assertFalse(budget.appendOpportunity());
        } while (budget.nextRound(101));
        assertEquals(32, completions);
        assertEquals(32, acknowledgements);
        assertEquals(4, appends);
        assertFalse(budget.nextRound(102));
    }

    @Test
    void skippedOpportunitiesDoNotAccumulateIntoLargerBatches() {
        var budget = new ReplicaTurnBudget();
        budget.begin(100);
        assertTrue(budget.nextRound(101));
        assertTrue(budget.nextRound(102));
        assertEquals(8, budget.completionLimit());
        assertEquals(8, budget.acknowledgementLimit());
        assertTrue(budget.appendOpportunity());
        assertFalse(budget.appendOpportunity());
    }

    @Test
    void reusedBudgetResetsCountsAndHandlesNanoTimeWrap() {
        var budget = new ReplicaTurnBudget();
        budget.begin(10);
        assertTrue(budget.appendOpportunity());
        budget.begin(Long.MAX_VALUE - 100_000);
        assertTrue(budget.appendOpportunity());
        assertTrue(budget.nextRound(Long.MAX_VALUE - 1));
        assertFalse(budget.nextRound(Long.MIN_VALUE + 150_000));
    }
}
