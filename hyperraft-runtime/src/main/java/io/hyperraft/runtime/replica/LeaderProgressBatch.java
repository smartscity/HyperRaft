package io.hyperraft.runtime.replica;

/**
 * Coalesces commit and replication requests during one bounded protocol-owner turn.
 *
 * <p>Outside a turn callers retain immediate behavior. Aborting a turn discards
 * scheduling intentions only; original receipts remain owned by storage/session.
 */
final class LeaderProgressBatch {
    private boolean collecting;
    private boolean commit;
    private boolean replication;

    void begin() {
        if (collecting) {
            throw new IllegalStateException("nested Leader progress collection");
        }
        collecting = true;
    }

    boolean deferCommit() {
        if (collecting) {
            commit = true;
        }
        return collecting;
    }

    boolean deferReplication() {
        if (collecting) {
            replication = true;
        }
        return collecting;
    }

    void flush(Runnable advanceCommit, Runnable scheduleReplication) {
        boolean wasCollecting = collecting;
        boolean advance = commit;
        boolean send = replication;
        cancel();
        try {
            if (advance) {
                advanceCommit.run();
            }
            if (send) {
                scheduleReplication.run();
            }
        } finally {
            collecting = wasCollecting;
        }
    }

    void finish(Runnable advanceCommit, Runnable scheduleReplication) {
        try {
            flush(advanceCommit, scheduleReplication);
        } finally {
            cancel();
        }
    }

    void cancel() {
        collecting = false;
        commit = false;
        replication = false;
    }
}
