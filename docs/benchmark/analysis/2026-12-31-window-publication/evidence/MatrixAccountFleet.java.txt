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

    /**
     * Checks the complete result of one fixed-work transfer without allocating.
     *
     * <p>Each Group starts with equal balances. An odd ID transfers one unit
     * from account 1 to 0 and the next even ID reverses it. Both versions advance
     * on each issued transfer, including preloaded history. Driver drops have no ID.
     */
    static boolean matchesTransfer(long id, AccountModel.Result result) {
        return result != null && result.id() == id && result.status() == AccountModel.Status.SUCCESS
                && result.sourceBalance() == BALANCE - id % 2
                && result.destinationBalance() == BALANCE + id % 2
                && result.entityVersion() == id;
    }

    default void verifyHistory(Map<String, Long> counts) {
        for (var group : groups()) {
            long count = counts.get(group.value());
            var replicas = machines(group);
            for (int replica = 0; replica < replicas.size(); replica++) {
                verifyReplica(group, replica, replicas.get(replica), count);
            }
        }
    }

    /**
     * Checks one local replica against the deterministic transfer history.
     *
     * <p>Used unchanged for embedded replicas and isolated voter processes.
     */
    static void verifyReplica(GroupId group, int replica, AccountStateMachine machine, long count) {
        var state = machine.snapshot();
        long prepared = machine.preparedRequests();
        long calculations = machine.commandCalculations();
        if (state.revision() != count || state.receipts().size() != count
                || state.outbox().size() != count || prepared != 0
                || calculations != count
                || state.accounts().get(0).balance() != BALANCE + count % 2
                || state.accounts().get(1).balance() != BALANCE - count % 2
                || state.accounts().get(0).version() != count
                || state.accounts().get(1).version() != count) {
            throw new IllegalStateException("matrix history mismatch: " + group
                    + ", replicaIndex=" + replica + ", expected=" + count
                    + ", revision=" + state.revision() + ", receipts=" + state.receipts().size()
                    + ", outbox=" + state.outbox().size() + ", prepared=" + prepared
                    + ", calculations=" + calculations + ", account0=" + state.accounts().get(0)
                    + ", account1=" + state.accounts().get(1));
        }
        for (int id = 1; id <= count; id++) {
            int source = id % 2;
            var fact = state.receipts().get((long) id);
            if (fact == null || !fact.request().equals(new AccountModel.Request(id, source, 1 - source, 1))
                    || !matchesTransfer(id, fact.result())
                    || !state.outbox().get(id - 1).equals(new AccountModel.Event(id, source, 1 - source, 1))) {
                throw new IllegalStateException("matrix receipt/outbox mismatch: " + group + "/" + id
                        + ", replicaIndex=" + replica);
            }
        }
    }
}
