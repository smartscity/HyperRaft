package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountLoadTarget;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.core.identity.GroupId;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Owns a single native voter. Only the elected process opens a caller-owned lane.
 *
 * <p>The child main thread drives all phases. ReadIndex is used at startup.
 * Each local state machine must catch up and pass the same history checks.
 */
abstract class ProcessVoter implements AccountLoadTarget {
    static final GroupId GROUP = new GroupId("group-1");

    abstract long leaderTerm();

    abstract long committed();

    abstract long applied();

    abstract AccountStateMachine machine();

    abstract Map<String, Object> settings();

    abstract CompletableFuture<Long> barrier();

    abstract void openLane();

    @Override
    public List<GroupId> groups() {
        return List.of(GROUP);
    }

    @Override
    public void verify(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        var read = barrier();
        ProcessPhase.await(read::isDone, deadline);
        long index = read.join();
        ProcessPhase.await(() -> applied() >= index, deadline);
    }

    /**
     * Waits for both native application and business installation on this voter.
     */
    void confirm(int voter, long expected, long index, long deadline) {
        ProcessPhase.await(() -> committed() >= index && applied() >= index
                && machine().snapshot().revision() >= expected, deadline);
        if (committed() != index || applied() != index) {
            throw new IllegalStateException("unexpected committed or applied boundary");
        }
        MatrixAccountFleet.verifyReplica(GROUP, voter, machine(), expected);
    }
}
