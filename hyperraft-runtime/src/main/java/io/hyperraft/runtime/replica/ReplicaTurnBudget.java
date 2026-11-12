package io.hyperraft.runtime.replica;

/**
 * Owns bounded work opportunities for one reusable protocol-owner turn.
 *
 * <p>Only the protocol owner accesses this object. A round reserves at most eight
 * completion receipts, eight head acknowledgements and one append batch. Unused
 * reservations are not recycled, bounding a whole turn to 32/32/4. The first
 * round survives an earlier scheduling pause; subsequent rounds require time.
 */
final class ReplicaTurnBudget {
    private static final int ROUNDS = 4;
    private static final int SMALL_BATCH = 8;
    private static final long TURN_NANOS = 250_000L;

    private long deadline;
    private int round;
    private int completions;
    private int acknowledgements;
    private int appends;

    /**
     * Starts a fresh turn without allocating another budget object.
     */
    void begin(long now) {
        deadline = now + TURN_NANOS;
        round = 0;
        completions = 0;
        acknowledgements = 0;
        appends = 0;
    }

    long deadline() {
        return deadline;
    }

    /**
     * Reserves this round's completion allowance, at most once per round.
     */
    int completionLimit() {
        int limit = Math.min(SMALL_BATCH, (round + 1) * SMALL_BATCH - completions);
        completions = (round + 1) * SMALL_BATCH;
        return limit;
    }

    /**
     * Reserves this round's head acknowledgement allowance.
     */
    int acknowledgementLimit() {
        int limit = Math.min(SMALL_BATCH, (round + 1) * SMALL_BATCH - acknowledgements);
        acknowledgements = (round + 1) * SMALL_BATCH;
        return limit;
    }

    /**
     * Reserves one possible append, including an ordinary mixed inbox drain.
     */
    boolean appendOpportunity() {
        if (appends > round) {
            return false;
        }
        appends = round + 1;
        return true;
    }

    /**
     * Starts the next alternating round only within both the count and time bound.
     */
    boolean nextRound(long now) {
        if (round + 1 >= ROUNDS || now - deadline >= 0) {
            return false;
        }
        round++;
        return true;
    }
}
