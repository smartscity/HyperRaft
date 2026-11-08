package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountLoadTarget;
import io.hyperraft.benchmark.account.AccountModel;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.core.identity.GroupId;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Owns one three-node lifetime with finite shared-listener account Groups.
 *
 * <p>Native adapters preserve committed-Apply success. Verification examines every
 * replica and every intent, independent of measured latency or driver counters.
 */
interface MatrixAccountFleet extends AccountLoadTarget {
    long BALANCE = 1_000_000_000L;

    static MatrixAccountFleet open(BenchmarkEngine engine, Path root, int groups, int payload) {
        if (engine == null || groups < 1 || groups > 4 || payload < 29 || payload > 32768) {
            throw new IllegalArgumentException("matrix fleet bounds");
        }
        return engine == BenchmarkEngine.HYPERRAFT
                ? new HyperRaftMatrixFleet(root, groups, payload)
                : new JraftMatrixFleet(root, groups, payload);
    }

    List<AccountStateMachine> machines(GroupId group);

    Map<String, Long> committed();

    Map<String, Object> nativeSettings();

    default Map<String, String> physicalMetrics() {
        return Map.of("status", "N/A: native internal metrics unavailable");
    }

    default void verifyHistory(Map<String, Long> counts) {
        for (var group : groups()) {
            long count = counts.get(group.value());
            for (var machine : machines(group)) {
                var state = machine.snapshot();
                if (state.revision() != count || state.receipts().size() != count
                        || state.outbox().size() != count || machine.preparedRequests() != 0
                        || machine.commandCalculations() != count
                        || state.accounts().get(0).balance() != BALANCE + count % 2
                        || state.accounts().get(1).balance() != BALANCE - count % 2
                        || state.accounts().get(0).version() != count
                        || state.accounts().get(1).version() != count) {
                    throw new IllegalStateException("matrix history mismatch: " + group
                            + "; expected=" + count + "; revision=" + state.revision()
                            + "; receipts=" + state.receipts().size() + "; outbox=" + state.outbox().size()
                            + "; prepared=" + machine.preparedRequests()
                            + "; calculations=" + machine.commandCalculations()
                            + "; accounts=" + state.accounts());
                }
                for (int id = 1; id <= count; id++) {
                    int source = id % 2;
                    var fact = state.receipts().get((long) id);
                    var expectedResult = new AccountModel.Result(id, AccountModel.Status.SUCCESS,
                            BALANCE - id % 2, BALANCE + id % 2, id);
                    if (fact == null || !fact.request().equals(new AccountModel.Request(id, source, 1 - source, 1))
                            || !fact.result().equals(expectedResult)
                            || !state.outbox().get(id - 1).equals(new AccountModel.Event(id, source, 1 - source, 1))) {
                        throw new IllegalStateException("matrix receipt/outbox mismatch: " + group + "/" + id);
                    }
                }
            }
        }
    }
}
